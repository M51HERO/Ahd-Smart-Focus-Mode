package io.github.m51hero.covenant

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64

/** Durable, app-private bridge state. Pairing secrets belong only in PairingCredentialStore. */
internal class PhoneBridgeStore(context: Context, databaseName: String = "phone_bridge.db") :
    SQLiteOpenHelper(context.applicationContext, databaseName, null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE direction_state (pair_id TEXT NOT NULL, direction TEXT NOT NULL, sequence TEXT NOT NULL, PRIMARY KEY(pair_id, direction))")
        db.execSQL("CREATE TABLE received_nonce (pair_id TEXT NOT NULL, nonce TEXT NOT NULL, expiry_wall INTEGER NOT NULL, expiry_elapsed INTEGER NOT NULL, boot_count INTEGER NOT NULL, PRIMARY KEY(pair_id, nonce))")
        db.execSQL("CREATE TABLE commitment (day TEXT PRIMARY KEY NOT NULL, zone TEXT NOT NULL, digest TEXT NOT NULL, manifest TEXT NOT NULL)")
        db.execSQL("CREATE TABLE pending_ack (pair_id TEXT PRIMARY KEY NOT NULL, digest TEXT NOT NULL, response_sequence TEXT NOT NULL)")
        db.execSQL("CREATE TABLE bridge_event (id INTEGER PRIMARY KEY, kind TEXT NOT NULL, wall INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE guard_state (id INTEGER PRIMARY KEY CHECK(id=1), zone TEXT, pending_zone TEXT, zone_after_wall INTEGER, zone_after_elapsed INTEGER, zone_boot INTEGER, wall INTEGER, elapsed INTEGER, boot INTEGER, exemption_expiry INTEGER)")
        db.execSQL("INSERT INTO guard_state (id) VALUES (1)")
        createSchedule(db)
        createTimers(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..2 && newVersion == 3)
        if (oldVersion == 1) createSchedule(db)
        createTimers(db)
    }

    private fun createTimers(db: SQLiteDatabase) {
        for (timer in GuardianTimer.entries) {
            db.execSQL("INSERT INTO protection(kind,active) VALUES (?,?)", arrayOf<Any>(timer.key, timer.defaultSeconds))
        }
    }

    private fun createSchedule(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE protection (kind TEXT PRIMARY KEY, active INTEGER, pending INTEGER, after_wall INTEGER, after_elapsed INTEGER, boot INTEGER)")
        db.execSQL("INSERT INTO protection(kind,active) VALUES ('hours',NULL),('quota',0)")
        db.execSQL("CREATE TABLE exception_day (day TEXT PRIMARY KEY NOT NULL)")
    }

    fun request(clock: BridgeClock): PhonePoll? = write { db ->
        val state = maintainClock(db, clock)
        state.zone?.let { zone ->
            val day = clock.date(zone)
            PhonePoll(day, zone, commitment(db, day, zone))
        }
    }

    fun requestZone(zone: ZoneId, clock: BridgeClock): Boolean = write { db ->
        require(zone.id in ZoneId.getAvailableZoneIds() || zone.id == "UTC")
        val state = maintainClock(db, clock)
        if (state.zone == null) {
            guardUpdate(db, values("zone" to zone.id))
            event(db, "bridge_zone_selected", clock)
            true
        } else if (state.zone == zone) {
            false
        } else {
            check(clock.bootCount >= 0) { "Cannot safely schedule the zone change." }
            guardUpdate(db, values(
                "pending_zone" to zone.id,
                "zone_after_wall" to clock.wallMs + ZONE_DELAY_MS,
                "zone_after_elapsed" to clock.elapsedMs + ZONE_DELAY_MS,
                "zone_boot" to clock.bootCount,
            ))
            event(db, "bridge_zone_change_scheduled", clock)
            true
        }
    }

    fun cancelZoneChange(clock: BridgeClock) = write { db ->
        val state = maintainClock(db, clock)
        if (state.pendingZone != null) {
            clearPendingZone(db)
            event(db, "bridge_zone_change_cancelled", clock)
        }
    }

    fun status(clock: BridgeClock): BridgeGuardStatus = write { db ->
        val state = maintainClock(db, clock)
        val planDay = state.zone?.let { zone ->
            clock.date(zone).takeIf { day -> commitmentZone(db, day) == zone.id }
        }
        // Both deadlines must pass. Reflect small wall-clock adjustments in the displayed time.
        val due = state.pendingZone?.takeIf { clock.bootCount >= 0 }?.let {
            maxOf(state.pendingWall, clock.wallMs + (state.pendingElapsed - clock.elapsedMs))
        }
        // maintainClock already applies a due change unless a frozen commitment prevents it.
        BridgeGuardStatus(state.zone?.id, state.pendingZone?.id, state.expiry, schedule(db, clock), planDay,
            pendingZoneDue = due, zoneWaitingForPlan = due != null && due <= clock.wallMs)
    }

    fun changeHours(hours: ProtectionHours?, clock: BridgeClock) = write { db ->
        maintainClock(db, clock)
        val old = schedule(db).hours
        val value = hours?.let { it.start * 1440 + it.end } ?: DISABLED
        changeSetting(db, "hours", value, old != null && (hours == null || hours.removesCoverage(old)), clock)
    }

    fun changeQuota(quota: Int, clock: BridgeClock) = write { db ->
        maintainClock(db, clock)
        if (quota !in 0..ProtectionSchedule.MAX_QUOTA) event(db, "quota_rejected", clock)
        else changeSetting(db, "quota", quota, quota > schedule(db).quota, clock)
    }

    fun changeTimer(timer: GuardianTimer, seconds: Int, clock: BridgeClock) = write { db ->
        maintainClock(db, clock)
        if (!timer.accepts(seconds)) event(db, timer.key + "_rejected", clock)
        else changeSetting(db, timer.key, seconds, seconds > schedule(db).timer(timer).active, clock)
    }

    fun cancelTimer(timer: GuardianTimer, clock: BridgeClock) = cancelSetting(timer.key, clock)

    fun cancelSetting(hours: Boolean, clock: BridgeClock) = cancelSetting(if (hours) "hours" else "quota", clock)

    private fun cancelSetting(kind: String, clock: BridgeClock) = write { db ->
        maintainClock(db, clock)
        db.execSQL("UPDATE protection SET pending=NULL,after_wall=NULL,after_elapsed=NULL,boot=NULL WHERE kind=?", arrayOf(kind))
        event(db, kind + "_cancelled", clock)
    }

    fun bookTomorrow(clock: BridgeClock) = write { db ->
        val zone = maintainClock(db, clock).zone
        val now = Instant.ofEpochMilli(clock.wallMs)
        if (zone != null && clock.bootCount >= 0 && schedule(db).canBookTomorrow(now, zone)) {
            db.insertOrThrow("exception_day", null, values("day" to clock.date(zone).plusDays(1).toString()))
            event(db, "exception_booked", clock)
        } else event(db, "exception_rejected", clock)
    }

    private fun changeSetting(db: SQLiteDatabase, kind: String, value: Int, delayed: Boolean, clock: BridgeClock) {
        if (delayed && clock.bootCount < 0) {
            event(db, kind + "_rejected", clock)
            return
        }
        val settings = if (delayed) values("pending" to value, "boot" to clock.bootCount,
            "after_wall" to clock.wallMs + ProtectionSchedule.DELAY_MS,
            "after_elapsed" to clock.elapsedMs + ProtectionSchedule.DELAY_MS)
        else values("active" to value, "pending" to null, "after_wall" to null, "after_elapsed" to null, "boot" to null)
        check(db.update("protection", settings, "kind=?", arrayOf(kind)) == 1)
        event(db, kind + if (delayed) "_scheduled" else "_applied", clock)
    }

    private fun schedule(db: SQLiteDatabase, clock: BridgeClock? = null): ProtectionSchedule {
        val values = db.rawQuery("SELECT kind,active,pending,after_wall,after_elapsed FROM protection", null).use { c ->
            fun number(index: Int) = if (c.isNull(index)) null else c.getInt(index)
            buildMap {
                while (c.moveToNext()) {
                    val due = when {
                        c.isNull(3) -> null
                        clock == null -> c.getLong(3)
                        else -> maxOf(c.getLong(3), clock.wallMs + (c.getLong(4) - clock.elapsedMs))
                    }
                    put(c.getString(0), Triple(number(1), number(2), due))
                }
            }
        }
        val days = db.rawQuery("SELECT day FROM exception_day", null).use { c ->
            buildSet { while (c.moveToNext()) add(LocalDate.parse(c.getString(0))) }
        }
        fun hours(v: Int?) = v?.takeUnless { it == DISABLED }?.let { ProtectionHours(it / 1440, it % 1440) }
        val h = values.getValue("hours")
        val q = values.getValue("quota")
        fun timer(kind: GuardianTimer): TimerSetting {
            val (active, pending, due) = values.getValue(kind.key)
            check(active != null && kind.accepts(active) && (pending == null || kind.accepts(pending)))
            return TimerSetting(active, pending, due)
        }
        return ProtectionSchedule(hours(h.first), hours(h.second), requireNotNull(q.first), q.second, days,
            disabling = h.second == DISABLED, hoursDue = h.third, quotaDue = q.third,
            cooldown = timer(GuardianTimer.COOLDOWN), presence = timer(GuardianTimer.PRESENCE))
    }

    private fun maintainSchedule(db: SQLiteDatabase, clock: BridgeClock, invalid: Boolean) {
        val delay = ProtectionSchedule.DELAY_MS
        db.execSQL("UPDATE protection SET after_wall=?, after_elapsed=?, boot=? WHERE pending IS NOT NULL AND (boot<>? OR ?=1)",
            arrayOf<Any>(clock.wallMs + delay, clock.elapsedMs + delay, clock.bootCount, clock.bootCount, if (invalid) 1 else 0))
        if (clock.bootCount < 0) return
        val due = db.rawQuery("SELECT kind,pending FROM protection WHERE pending IS NOT NULL AND boot=? AND after_wall<=? AND after_elapsed<=?",
            arrayOf(clock.bootCount.toString(), clock.wallMs.toString(), clock.elapsedMs.toString())).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) }
        }
        for ((kind, value) in due) changeSetting(db, kind, value, false, clock)
    }

    fun clockChanged(clock: BridgeClock, systemZoneChanged: Boolean) = write { db ->
        maintainClock(db, clock)
        if (systemZoneChanged) {
            guardUpdate(db, values("exemption_expiry" to null))
            event(db, "bridge_system_timezone_changed", clock)
        }
    }

    fun reserveSequence(pairId: ByteArray): ULong = write { db ->
        val pair = encode(pairId)
        val previous = sequence(db, pair, PHONE_TO_PC)
        check(previous < ULong.MAX_VALUE) { "Pairing sequence exhausted." }
        (previous + 1uL).also { setSequence(db, pair, PHONE_TO_PC, it) }
    }

    fun pendingAck(pairId: ByteArray): PendingBridgeAck? = readableDatabase.rawQuery(
        "SELECT digest,response_sequence FROM pending_ack WHERE pair_id=?", arrayOf(encode(pairId)),
    ).use { if (it.moveToFirst()) PendingBridgeAck(it.getString(0), it.getString(1).toULong()) else null }

    fun clearAck(pairId: ByteArray, ack: PendingBridgeAck) = write { db ->
        db.delete("pending_ack", "pair_id=? AND digest=? AND response_sequence=?",
            arrayOf(encode(pairId), ack.hash, ack.responseSequence.toString()))
    }

    fun apply(request: PhonePoll, response: ProtocolV1Message, clock: BridgeClock): AppliedBridgePoll = write { db ->
        val pair = encode(response.pairId)
        val nonce = encode(response.nonce)
        val state = maintainClock(db, clock)
        if (!accept(db, pair, nonce, response.sequence, clock)) {
            return@write AppliedBridgePoll(null, null, state.expiry, null, BridgeSyncCode.PEER_REJECTED)
        }
        if (state.zone != request.zone) {
            return@write AppliedBridgePoll(null, null, state.expiry, null, BridgeSyncCode.MANIFEST_MISMATCH)
        }
        val current = request.copy(frozen = commitment(db, request.day, request.zone))
        val decision = PhoneBridgePolicy.decide(current, response, clock, state.expiry)
        decision.commitment?.let { plan ->
            db.insertOrThrow("commitment", null, values(
                "day" to plan.day.toString(), "zone" to plan.zone.id, "digest" to plan.hash,
                "manifest" to ProtocolV1Codec.canonicalJsonBytes(plan.manifest).decodeToString(),
            ))
        }
        decision.acknowledgeHash?.let { hash ->
            check(db.insertWithOnConflict("pending_ack", null, values(
                "pair_id" to pair, "digest" to hash, "response_sequence" to response.sequence.toString(),
            ), SQLiteDatabase.CONFLICT_REPLACE) != -1L)
        }
        if (decision.expiresAtEpochMs != state.expiry) guardUpdate(db, values("exemption_expiry" to decision.expiresAtEpochMs))
        decision.event?.let { event(db, it, clock) }
        decision
    }

    fun recentEvents(limit: Int = 20): List<String> = readableDatabase.rawQuery(
        "SELECT kind FROM bridge_event ORDER BY id DESC LIMIT ?", arrayOf(limit.toString()),
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private fun commitment(db: SQLiteDatabase, day: LocalDate, zone: ZoneId): PhoneCommitment? = db.rawQuery(
        "SELECT zone, digest, manifest FROM commitment WHERE day=?", arrayOf(day.toString()),
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else {
            check(zone.id == cursor.getString(0)) { "The current day already has a frozen commitment in another zone." }
            PhoneCommitment.fromStored(day, zone, cursor.getString(1), cursor.getString(2))
        }
    }

    private fun accept(db: SQLiteDatabase, pair: String, nonce: String, sequence: ULong, clock: BridgeClock): Boolean {
        if (sequence <= sequence(db, pair, PC_TO_PHONE)) return false
        // Within this boot use monotonic time. After a reboot require a full 48 hours of uptime
        // as well, so a fast-forward of the wall clock cannot free old nonces early.
        db.delete("received_nonce", "expiry_wall<=? AND ((boot_count=? AND expiry_elapsed<=?) OR (boot_count<>? AND CAST(? AS INTEGER)>=CAST(? AS INTEGER)))", arrayOf(
            clock.wallMs.toString(), clock.bootCount.toString(), clock.elapsedMs.toString(),
            clock.bootCount.toString(), clock.elapsedMs.toString(), NONCE_RETENTION_MS.toString(),
        ))
        if (db.rawQuery("SELECT COUNT(*) FROM received_nonce", null).use { it.moveToFirst(); it.getInt(0) } >= MAX_NONCES) return false
        val row = db.insertWithOnConflict("received_nonce", null, values(
            "pair_id" to pair, "nonce" to nonce,
            "expiry_wall" to clock.wallMs + NONCE_RETENTION_MS,
            "expiry_elapsed" to clock.elapsedMs + NONCE_RETENTION_MS, "boot_count" to clock.bootCount.toLong(),
        ), SQLiteDatabase.CONFLICT_IGNORE)
        if (row == -1L) return false
        setSequence(db, pair, PC_TO_PHONE, sequence)
        return true
    }

    private fun sequence(db: SQLiteDatabase, pair: String, direction: String): ULong = db.rawQuery(
        "SELECT sequence FROM direction_state WHERE pair_id=? AND direction=?", arrayOf(pair, direction),
    ).use { if (it.moveToFirst()) it.getString(0).toULong() else 0uL }

    private fun setSequence(db: SQLiteDatabase, pair: String, direction: String, sequence: ULong) {
        check(db.insertWithOnConflict("direction_state", null, values(
            "pair_id" to pair, "direction" to direction, "sequence" to sequence.toString(),
        ), SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    private fun maintainClock(db: SQLiteDatabase, now: BridgeClock): GuardState {
        val previous = db.rawQuery("SELECT zone,pending_zone,zone_after_wall,zone_after_elapsed,zone_boot,wall,elapsed,boot,exemption_expiry FROM guard_state WHERE id=1", null).use { cursor ->
            check(cursor.moveToFirst())
            GuardState(
                cursor.getString(0)?.let(ZoneId::of), cursor.getString(1)?.let(ZoneId::of),
                cursor.getLong(2), cursor.getLong(3), cursor.getInt(4),
                if (cursor.isNull(5)) null else BridgeClock(cursor.getLong(5), cursor.getLong(6), cursor.getInt(7)),
                if (cursor.isNull(8)) null else cursor.getLong(8),
            )
        }
        val invalid = previous.clock?.let(now::invalidSince) ?: false
        maintainSchedule(db, now, invalid)
        val expired = previous.expiry?.let { now.wallMs >= it } ?: false
        var next = previous.copy(clock = now, expiry = previous.expiry.takeUnless { invalid || expired })
        if (invalid) {
            event(db, if (previous.clock.bootCount == now.bootCount) "bridge_clock_jump" else "bridge_reboot", now)
        } else if (expired) event(db, "bridge_exemption_expired", now)
        if (previous.pendingZone != null) {
            if (invalid || previous.pendingBoot != now.bootCount) {
                // Restart the delay after an untrusted wall/boot transition instead of shortening it.
                next = next.copy(pendingWall = now.wallMs + ZONE_DELAY_MS, pendingElapsed = now.elapsedMs + ZONE_DELAY_MS, pendingBoot = now.bootCount)
            } else if (now.bootCount >= 0 && now.wallMs >= previous.pendingWall && now.elapsedMs >= previous.pendingElapsed &&
                (previous.zone == null || commitmentZone(db, now.date(previous.zone)) == null) &&
                commitmentZone(db, now.date(previous.pendingZone)).let { it == null || it == previous.pendingZone.id }
            ) {
                next = next.copy(zone = next.pendingZone, pendingZone = null, expiry = null)
                event(db, "bridge_zone_change_applied", now)
            }
        }
        guardUpdate(db, values(
            "zone" to next.zone?.id, "pending_zone" to next.pendingZone?.id,
            "zone_after_wall" to next.pendingWall, "zone_after_elapsed" to next.pendingElapsed, "zone_boot" to next.pendingBoot.toLong(),
            "wall" to now.wallMs, "elapsed" to now.elapsedMs, "boot" to now.bootCount.toLong(), "exemption_expiry" to next.expiry,
        ))
        return next
    }

    private fun clearPendingZone(db: SQLiteDatabase) = guardUpdate(db, values(
        "pending_zone" to null, "zone_after_wall" to null, "zone_after_elapsed" to null, "zone_boot" to null,
    ))

    private fun commitmentZone(db: SQLiteDatabase, day: LocalDate): String? = db.rawQuery(
        "SELECT zone FROM commitment WHERE day=?", arrayOf(day.toString()),
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    private fun guardUpdate(db: SQLiteDatabase, values: ContentValues) {
        check(db.update("guard_state", values, "id=1", null) == 1)
    }

    private fun event(db: SQLiteDatabase, kind: String, clock: BridgeClock) {
        db.insertOrThrow("bridge_event", null, values("kind" to kind, "wall" to clock.wallMs))
    }

    private inline fun <T> write(action: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = action(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    private data class GuardState(
        val zone: ZoneId?, val pendingZone: ZoneId?, val pendingWall: Long,
        val pendingElapsed: Long, val pendingBoot: Int, val clock: BridgeClock?, val expiry: Long?,
    )

    private companion object {
        const val DISABLED = -1
        const val PHONE_TO_PC = "phone_to_pc"
        const val PC_TO_PHONE = "pc_to_phone"
        const val NONCE_RETENTION_MS = 48 * 60 * 60 * 1_000L
        const val ZONE_DELAY_MS = 12 * 60 * 60 * 1_000L
        const val MAX_NONCES = 8192

        fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        fun values(vararg pairs: Pair<String, Any?>): ContentValues = ContentValues(pairs.size).apply {
            for ((key, value) in pairs) when (value) {
                null -> putNull(key)
                is String -> put(key, value)
                is Int -> put(key, value)
                is Long -> put(key, value)
                else -> error("Unexpected bridge database value.")
            }
        }
    }
}

internal data class BridgeGuardStatus(
    val zoneId: String?, val pendingZoneId: String?, val expiry: Long?,
    val schedule: ProtectionSchedule = ProtectionSchedule(),
    val planDay: LocalDate? = null,
    val pendingZoneDue: Long? = null,
    val zoneWaitingForPlan: Boolean = false,
) {
    // A due change is applied transactionally by the store. Never guess the new policy from a cached deadline.
    fun needsScheduleRefresh(wallMs: Long): Boolean =
        (schedule.hoursDue?.let { it <= wallMs } == true) ||
            (schedule.cooldown.due?.let { it <= wallMs } == true) ||
            (schedule.presence.due?.let { it <= wallMs } == true) ||
            (!zoneWaitingForPlan && pendingZoneDue?.let { it <= wallMs } == true)

    fun protects(wallMs: Long): Boolean = zoneId?.let {
        schedule.protects(Instant.ofEpochMilli(wallMs), ZoneId.of(it))
    } == true
}
internal data class PendingBridgeAck(val hash: String, val responseSequence: ULong)
