package io.github.m51hero.covenant

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WindowsBridgeExchangeTest {
    @get:Rule val temporary = TemporaryFolder.builder().assureDeletion().build()

    private val pairId = ByteArray(16) { it.toByte() }
    private val secret = ByteArray(32) { (32 + it).toByte() }
    private val random = SecureRandom()
    private val zone = ZoneId.of("Asia/Riyadh")
    private val planDay = LocalDate.of(2027, 1, 2)
    private val midnight = Instant.parse("2027-01-01T21:00:00Z")
    private val nextMidnight = Instant.parse("2027-01-02T21:00:00Z")
    private val schedule = ProtectionSchedule(ProtectionHours(0, 0))

    @Volatile private var step = 0

    @Test fun planReceiptAndExemptionAcrossLocalMidnight() {
        runPeer(scenario = ::runScenario)
    }

    @Test fun recoversAfterLostPollReceiptAndConfirmation() {
        runPeer("recovery", scenario = ::runRecoveryScenario)
    }

    private fun runPeer(vararg arguments: String, scenario: (BufferedReader, BufferedWriter) -> Unit) {
        val dll = File(requireNotNull(System.getenv("AHD_BRIDGE_PEER")) { "AHD_BRIDGE_PEER is required" })
        require(dll.isAbsolute && dll.isFile) { "AHD_BRIDGE_PEER must be an absolute path to the peer DLL" }
        val peer = ProcessBuilder("dotnet", dll.path, *arguments).apply {
            for (key in listOf("TEMP", "TMP", "TMPDIR")) environment()[key] = temporary.root.absolutePath
            redirectError(ProcessBuilder.Redirect.INHERIT)
        }.start()
        try {
            val exchange = FutureTask<Unit> {
                peer.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    peer.outputStream.bufferedWriter(Charsets.UTF_8).use { output ->
                        scenario(input, output)
                    }
                    assertTrue("Unexpected extra peer output", input.read() == -1)
                }
            }
            thread(name = "bridge-exchange", isDaemon = true) { exchange.run() }
            exchange.get(30, TimeUnit.SECONDS)
            assertTrue("BridgePeer did not exit", peer.waitFor(5, TimeUnit.SECONDS))
            assertEquals("BridgePeer exit code", 0, peer.exitValue())
        } catch (_: TimeoutException) {
            throw AssertionError("BridgePeer timed out at step $step")
        } catch (failure: ExecutionException) {
            val cause = failure.cause
            if (cause is AssertionError) throw cause
            throw AssertionError("Bridge exchange failed at step $step (${cause?.javaClass?.simpleName})")
        } finally {
            try {
                if (peer.isAlive) peer.waitFor(2, TimeUnit.SECONDS)
            } finally {
                if (peer.isAlive) {
                    assertTrue("BridgePeer did not terminate", peer.destroyForcibly().waitFor(5, TimeUnit.SECONDS))
                }
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun runScenario(input: BufferedReader, output: BufferedWriter) {
        var frozen: PhoneCommitment? = null
        var expiry: Long? = null
        var lastSequence = 0uL
        val nonces = mutableSetOf<List<Byte>>()
        for (pollStep in listOf(1, 2, 4, 6, 8, 10)) {
            step = pollStep
            val instant = if (pollStep == 10) nextMidnight else midnight.plusSeconds(pollStep - 2L)
            val clock = clockAt(instant)
            val day = clock.date(zone)
            val request = PhonePoll(day, zone, frozen?.takeIf { it.day == day })
            val line = exchange(input, output, "poll_request", request.payload)
            val response = verifyResponse(line)
            assertTrue("Unexpected peer sequence at step $step", response.sequence == lastSequence + 1uL)
            assertTrue("Repeated peer nonce at step $step", nonces.add(response.nonce.toList()))
            lastSequence = response.sequence
            assertTrue("Wrong peer time at step $step", response.payload["pcTimeUtc"] == JsonPrimitive(instant.toString()))
            val activeExpiry = expiry?.takeIf { clock.wallMs < it }
            val applied = PhoneBridgePolicy.decide(request, response, clock, activeExpiry)
            expiry = applied.expiresAtEpochMs
            when (pollStep) {
                1, 10 -> {
                    assertEquals(if (pollStep == 1) planDay.minusDays(1) else planDay.plusDays(1), day)
                    assertTrue(request.frozen == null && request.requiredIds.isEmpty())
                    assertEquals(BridgeSyncCode.MANIFEST_MISSING, applied.code)
                    assertTrue(applied.commitment == null && applied.acknowledgeHash == null)
                }
                2 -> {
                    assertEquals(planDay, day)
                    assertEquals(BridgeSyncCode.MANIFEST_RECEIVED, applied.code)
                    frozen = restorePlan(checkNotNull(applied.commitment))
                }
                4, 6, 8 -> {
                    assertTrue(applied.commitment == null)
                    checkStatuses(checkNotNull(request.frozen), response)
                    val expected = if (pollStep == 8) BridgeSyncCode.EXEMPT else BridgeSyncCode.MANIFEST_RECEIVED
                    assertEquals(expected, applied.code)
                }
            }
            if (pollStep == 8) {
                assertEquals(nextMidnight.toEpochMilli(), expiry)
                assertNull(window(clock, expiry))
                assertNull(window(clockAt(nextMidnight.minusMillis(1)), expiry))
                assertEquals(planDay.plusDays(1), window(clockAt(nextMidnight), expiry)?.day)
            } else {
                assertNull("Unexpected exemption at step $step", expiry)
                assertEquals(day, window(clock, expiry)?.day)
            }

            if (day == planDay) {
                assertTrue("Missing manifest at step $step", response.payload["manifest"] is JsonObject)
                val hash = checkNotNull(applied.acknowledgeHash)
                assertTrue("Wrong receipt hash at step $step", hash == checkNotNull(frozen).hash)
                assertTrue(response.payload["manifestHash"] == JsonPrimitive(hash))
                val payload = buildJsonObject {
                    put("manifestHash", hash)
                    put("ackSequence", JsonPrimitive(response.sequence))
                }
                step = pollStep + 1
                val receipt = exchange(input, output, "ack", payload)
                assertTrue("Expected receipt confirmation at step $step", receipt == "204")
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun runRecoveryScenario(input: BufferedReader, output: BufferedWriter) {
        var frozen: PhoneCommitment? = null
        var pending: PendingBridgeAck? = null
        var expiry: Long? = null
        var lostManifest: JsonObject? = null
        var nextPhoneSequence = 1uL
        var lastWireSequence = 0uL
        val phoneNonces = mutableSetOf<List<Byte>>()
        val peerNonces = mutableSetOf<List<Byte>>()
        val sent = mutableListOf<ULong>()
        val loss = IOException("Simulated bridge loss")

        fun expectLoss(pendingReply: ULong?, attempt: () -> Unit) {
            val previousPlan = frozen
            val expectedAck = pendingReply?.let { PendingBridgeAck(checkNotNull(previousPlan).hash, it) }
            if (pendingReply == null) assertTrue("Unexpected plan before bootstrap", previousPlan == null)
            assertTrue("Unexpected pending ACK before loss", pending == expectedAck)
            assertNull(expiry)
            try {
                attempt()
                throw AssertionError("Expected bridge loss at step $step")
            } catch (failure: IOException) {
                if (failure !== loss) throw failure
            }
            assertTrue("Plan changed on loss at step $step", frozen === previousPlan)
            assertTrue("Pending ACK changed on loss at step $step", pending == expectedAck)
            assertNull(expiry)
            assertEquals(planDay, window(clockAt(midnight.plusSeconds(step.toLong())), expiry)?.day)
        }

        fun transmit(type: String, payload: JsonObject): String {
            val signed = sign(type, payload, nextPhoneSequence++)
            val request = ProtocolV1Codec.verifyAndParse(secret, signed.body, signed.signature, pairId, "phone_to_pc")
            assertEquals(step.toULong(), request.sequence)
            assertTrue("Wrong signed request at step $step", request.messageType == type && request.payload == payload)
            assertTrue("Repeated phone nonce at step $step", phoneNonces.add(request.nonce.toList()))
            if (step == 3 || step == 4) throw loss
            sent.add(request.sequence)
            return exchange(input, output, signed)
        }

        fun poll(number: Int) {
            step = number
            val instant = midnight.plusSeconds(number.toLong())
            val clock = clockAt(instant)
            val request = PhonePoll(clock.date(zone), zone, frozen)
            val payload = request.payload
            val requestedIds = payload.getValue("requestedTaskIds").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(planDay, request.day)
            if (number <= 2) {
                assertTrue(request.frozen == null && pending == null)
                assertTrue(payload["manifestHash"] == JsonNull && requestedIds.isEmpty())
            } else {
                val plan = checkNotNull(request.frozen)
                assertTrue(payload["manifestHash"] == JsonPrimitive(plan.hash))
                assertTrue("Wrong pinned IDs at step $step", requestedIds == plan.requiredIds)
            }
            val response = verifyResponse(transmit("poll_request", payload))
            assertEquals(lastWireSequence + 1uL, response.sequence)
            lastWireSequence = response.sequence
            assertTrue("Repeated peer nonce at step $step", peerNonces.add(response.nonce.toList()))
            assertTrue(response.messageType == "poll_response")
            assertTrue("Wrong peer time at step $step", response.payload["pcTimeUtc"] == JsonPrimitive(instant.toString()))
            val manifest = response.payload.getValue("manifest").jsonObject
            assertTrue(response.payload["manifestHash"] == JsonPrimitive(ProtocolV1Codec.manifestHash(manifest)))
            if (number <= 2) {
                assertTrue(response.payload.getValue("tasks").jsonArray.isEmpty())
                if (number == 1) {
                    lostManifest = manifest
                    throw loss
                }
            } else {
                val expected = when (number) {
                    5 -> listOf("locked", "locked")
                    7 -> listOf("completed", "locked")
                    9 -> listOf("completed", "completed")
                    else -> error("Unexpected pinned poll")
                }
                checkStatuses(checkNotNull(request.frozen), response, expected)
            }
            assertTrue("Manifest changed at step $step", manifest == lostManifest)
            val applied = PhoneBridgePolicy.decide(request, response, clock, expiry)
            if (number == 2) {
                frozen = restorePlan(checkNotNull(applied.commitment))
            } else {
                assertTrue(applied.commitment == null)
            }
            val hash = checkNotNull(applied.acknowledgeHash)
            assertTrue("Wrong receipt hash at step $step", hash == checkNotNull(frozen).hash)
            pending = PendingBridgeAck(hash, response.sequence)
            expiry = applied.expiresAtEpochMs
            if (number == 9) {
                assertEquals(BridgeSyncCode.EXEMPT, applied.code)
                assertEquals(nextMidnight.toEpochMilli(), expiry)
                assertNull(window(clock, expiry))
                assertNull(window(clockAt(nextMidnight.minusMillis(1)), expiry))
                assertEquals(planDay.plusDays(1), window(clockAt(nextMidnight), expiry)?.day)
            } else {
                assertEquals(BridgeSyncCode.MANIFEST_RECEIVED, applied.code)
                assertNull(expiry)
                assertEquals(planDay, window(clock, expiry)?.day)
            }
        }

        fun acknowledge(number: Int, expectedReply: ULong) {
            step = number
            val receipt = checkNotNull(pending)
            assertEquals(expectedReply, receipt.responseSequence)
            assertTrue(receipt.hash == checkNotNull(frozen).hash)
            val confirmation = transmit("ack", buildJsonObject {
                put("manifestHash", receipt.hash)
                put("ackSequence", JsonPrimitive(receipt.responseSequence))
            })
            assertTrue("Expected receipt confirmation at step $step", confirmation == "204")
            if (number == 6) throw loss
            pending = null
        }

        expectLoss(null) { poll(1) }
        poll(2)
        expectLoss(2uL) { acknowledge(3, 2uL) }
        expectLoss(2uL) { poll(4) }
        poll(5)
        expectLoss(3uL) { acknowledge(6, 3uL) }
        poll(7)
        acknowledge(8, 4uL)
        assertTrue(pending == null)
        poll(9)
        acknowledge(10, 5uL)
        assertTrue(pending == null)
        assertEquals(nextMidnight.toEpochMilli(), expiry)
        assertEquals(listOf(1uL, 2uL, 5uL, 6uL, 7uL, 8uL, 9uL, 10uL), sent)
    }

    private fun restorePlan(plan: PhoneCommitment): PhoneCommitment {
        val stored = ProtocolV1Codec.canonicalJsonBytes(plan.manifest).decodeToString()
        val frozen = PhoneCommitment.fromStored(planDay, zone, plan.hash, stored)
        val tasks = frozen.manifest.getValue("tasks").jsonArray.map { it.jsonObject }
        assertEquals(3, tasks.size)
        tasks.forEachIndexed { index, task ->
            assertTrue(task["parentId"] == JsonNull && task["ordinal"] == JsonPrimitive(index))
            assertTrue(task["required"] == JsonPrimitive(index < 2))
        }
        assertTrue(frozen.requiredIds == tasks.take(2).map { it.getValue("id").jsonPrimitive.content })
        return frozen
    }

    private fun checkStatuses(pinned: PhoneCommitment, response: ProtocolV1Message) {
        val expected = when (step) {
            4 -> listOf("locked", "locked")
            6 -> listOf("completed", "locked")
            8 -> listOf("completed", "completed")
            else -> error("Unexpected pinned poll")
        }
        checkStatuses(pinned, response, expected)
    }

    private fun checkStatuses(pinned: PhoneCommitment, response: ProtocolV1Message, expected: List<String>) {
        val tasks = response.payload.getValue("tasks").jsonArray.map { it.jsonObject }
        assertTrue("Wrong required IDs at step $step", tasks.map { it["id"] } == pinned.requiredIds.map(::JsonPrimitive))
        assertTrue("Wrong task states at step $step", tasks.map { it["state"] } == expected.map(::JsonPrimitive))
    }

    private fun clockAt(instant: Instant): BridgeClock {
        val wall = instant.toEpochMilli()
        return BridgeClock(wall, 60_000L + wall - midnight.toEpochMilli(), 1)
    }

    private fun window(clock: BridgeClock, expiry: Long?) = GuardWindow.current(
        BridgeGuardStatus(zone.id, null, expiry, schedule), clock.wallMs, clock.elapsedMs, 0L,
        interactive = true, locked = false, healthy = true,
    )

    private fun sign(type: String, payload: JsonObject, sequence: ULong = step.toULong()) =
        ProtocolV1Codec.buildMessage(
            secret, type, "phone_to_pc", pairId, sequence,
            ByteArray(ProtocolV1Codec.NONCE_BYTES).also(random::nextBytes), payload,
        )

    private fun exchange(input: BufferedReader, output: BufferedWriter, type: String, payload: JsonObject): String =
        exchange(input, output, sign(type, payload))

    private fun exchange(input: BufferedReader, output: BufferedWriter, signed: ProtocolV1SignedMessage): String {
        output.write(signed.signature)
        output.write("\t")
        output.write(Base64.getEncoder().encodeToString(signed.body))
        output.write("\n")
        output.flush()
        val line = StringBuilder()
        val maxEncodedBody = (ProtocolV1Codec.MAX_BODY_BYTES + 2) / 3 * 4
        while (line.length <= SIGNATURE_LENGTH + 1 + maxEncodedBody) {
            val next = input.read()
            if (next == -1) throw AssertionError("Incomplete peer response at step $step")
            if (next == '\n'.code) return line.toString()
            if (next == '\r'.code) {
                assertTrue("Invalid line ending at step $step", input.read() == '\n'.code)
                return line.toString()
            }
            line.append(next.toChar())
        }
        throw AssertionError("Oversized peer response at step $step")
    }

    private fun verifyResponse(line: String): ProtocolV1Message {
        val separator = line.indexOf('\t')
        require(separator == SIGNATURE_LENGTH)
        val encoded = line.substring(separator + 1)
        val body = Base64.getDecoder().decode(encoded)
        require(Base64.getEncoder().encodeToString(body) == encoded)
        return ProtocolV1Codec.verifyAndParse(secret, body, line.substring(0, separator), pairId, "pc_to_phone")
    }

    private companion object {
        const val SIGNATURE_LENGTH = 43
    }
}
