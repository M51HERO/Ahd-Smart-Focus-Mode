package io.github.m51hero.covenant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.security.SecureRandom
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class PhoneBridgeStatus(
    val paired: Boolean = false,
    val endpoint: String? = null,
    val guard: BridgeGuardStatus = BridgeGuardStatus(null, null, null),
    val code: BridgeSyncCode = BridgeSyncCode.UNPAIRED,
    val events: List<String> = emptyList(),
)

/** Coordinates foreground service and setup UI work in one application process. */
internal class PhoneBridgeRuntime private constructor(context: Context) {
    private val app = context.applicationContext
    private val credentials = PairingCredentialStore(app)
    private val store = PhoneBridgeStore(app)
    private val operations = Mutex()
    private val random = SecureRandom()
    private val mutableStatus = MutableStateFlow(PhoneBridgeStatus())
    val status = mutableStatus.asStateFlow()

    @Volatile var lastUnlockMs: Long? = null
        private set

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_USER_PRESENT) lastUnlockMs = SystemClock.elapsedRealtime()
            }
        }
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(receiver, filter)
    }

    suspend fun refresh() = run { publish(connectedCode()) }

    suspend fun changeHours(hours: ProtectionHours?) = run {
        store.changeHours(hours, now())
        publish(connectedCode())
    }

    suspend fun changeQuota(quota: Int) = run {
        store.changeQuota(quota, now())
        publish(connectedCode())
    }

    suspend fun changeTimer(timer: GuardianTimer, seconds: Int) = run {
        store.changeTimer(timer, seconds, now())
        publish(connectedCode())
    }

    suspend fun cancelTimer(timer: GuardianTimer) = run {
        store.cancelTimer(timer, now())
        publish(connectedCode())
    }

    suspend fun cancelSetting(hours: Boolean) = run {
        store.cancelSetting(hours, now())
        publish(connectedCode())
    }

    suspend fun bookTomorrow() = run {
        store.bookTomorrow(now())
        publish(connectedCode())
    }

    suspend fun selectZone(zone: ZoneId) = run {
        store.requestZone(zone, now())
        publish(connectedCode())
    }

    suspend fun cancelZoneChange() = run {
        store.cancelZoneChange(now())
        publish(connectedCode())
    }

    suspend fun clockChanged(systemZoneChanged: Boolean) = run {
        store.clockChanged(now(), systemZoneChanged)
        publish(connectedCode())
    }

    suspend fun pair(raw: String): BridgeSyncCode = run {
        val invitation = BridgeInvitation.parse(raw)
        val current = credentials.load().getOrNull()
        require(current?.pairId?.contentEquals(invitation.credentials.pairId) != true) {
            "Pairing invitation is already active."
        }
        PairedBridgeTransport(invitation.credentials).pair(invitation)
        credentials.save(invitation.credentials).getOrThrow()
        publish(BridgeSyncCode.CONNECTED)
    }

    suspend fun poll(): BridgeSyncCode = run {
        val pair = credentials.load().getOrThrow() ?: return@run publish(BridgeSyncCode.UNPAIRED)
        val request = store.request(now()) ?: return@run publish(BridgeSyncCode.SELECT_ZONE)
        val transport = PairedBridgeTransport(pair)
        val response = transport.exchange(sign(pair, "poll_request", request.payload))
        if (response.messageType == "error") return@run publish(BridgeSyncCode.PEER_REJECTED)
        val decision = store.apply(request, response, now())
        val pending = store.pendingAck(pair.pairId)
        if (pending != null) {
            publish(BridgeSyncCode.ACK_PENDING)
            val ack = sign(pair, "ack", buildJsonObject {
                put("manifestHash", pending.hash)
                put("ackSequence", JsonPrimitive(pending.responseSequence))
            })
            try {
                transport.acknowledge(ack)
            } catch (_: java.io.IOException) {
                return@run publish(BridgeSyncCode.ACK_PENDING)
            }
            store.clearAck(pair.pairId, pending)
        }
        publish(decision.code)
    }

    private fun sign(pair: PairingCredentials, type: String, payload: kotlinx.serialization.json.JsonObject): ProtocolV1SignedMessage {
        val id = pair.pairId
        val sequence = store.reserveSequence(id)
        val secret = pair.pairSecret
        return try {
            ProtocolV1Codec.buildMessage(secret, type, "phone_to_pc", id, sequence,
                ByteArray(ProtocolV1Codec.NONCE_BYTES).also(random::nextBytes), payload)
        } finally {
            secret.fill(0)
        }
    }

    private fun publish(code: BridgeSyncCode): BridgeSyncCode {
        val current = credentials.load().getOrNull()
        val guard = store.status(now())
        val resolved = when {
            (code == BridgeSyncCode.CONNECTED || code == BridgeSyncCode.EXEMPT) && current == null -> BridgeSyncCode.UNPAIRED
            code == BridgeSyncCode.CONNECTED && guard.zoneId == null -> BridgeSyncCode.SELECT_ZONE
            code == BridgeSyncCode.EXEMPT && guard.expiry == null -> BridgeSyncCode.CONNECTED
            else -> code
        }
        mutableStatus.value = PhoneBridgeStatus(current != null, current?.endpoint, guard, resolved, store.recentEvents())
        return resolved
    }

    private fun connectedCode(): BridgeSyncCode = when (val code = status.value.code) {
        BridgeSyncCode.CONNECTION_FAILED, BridgeSyncCode.PEER_REJECTED, BridgeSyncCode.ACK_PENDING,
        BridgeSyncCode.MANIFEST_MISMATCH, BridgeSyncCode.CLOCK_INCONSISTENT, BridgeSyncCode.MANIFEST_MISSING,
        BridgeSyncCode.MANIFEST_RECEIVED, BridgeSyncCode.EXEMPT -> code
        else -> BridgeSyncCode.CONNECTED
    }

    private suspend fun run(block: () -> BridgeSyncCode): BridgeSyncCode = withContext(Dispatchers.IO) {
        operations.withLock {
            try {
                block()
            } catch (error: android.database.SQLException) {
                mutableStatus.value = mutableStatus.value.copy(
                    code = BridgeSyncCode.STORAGE_FAILED, guard = BridgeGuardStatus(null, null, null),
                )
                BridgeSyncCode.STORAGE_FAILED
            } catch (_: java.io.IOException) {
                publish(BridgeSyncCode.CONNECTION_FAILED)
            } catch (_: java.security.GeneralSecurityException) {
                publish(BridgeSyncCode.PEER_REJECTED)
            } catch (_: IllegalArgumentException) {
                publish(BridgeSyncCode.PEER_REJECTED)
            } catch (_: IllegalStateException) {
                mutableStatus.value = mutableStatus.value.copy(
                    code = BridgeSyncCode.STORAGE_FAILED, guard = BridgeGuardStatus(null, null, null),
                )
                BridgeSyncCode.STORAGE_FAILED
            }
        }
    }

    private fun now(): BridgeClock = BridgeClock(
        System.currentTimeMillis(), SystemClock.elapsedRealtime(),
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1),
    )

    companion object {
        @Volatile private var instance: PhoneBridgeRuntime? = null
        fun get(context: Context): PhoneBridgeRuntime = instance ?: synchronized(this) {
            instance ?: PhoneBridgeRuntime(context).also { instance = it }
        }
    }
}
