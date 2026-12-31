package io.github.m51hero.covenant

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Local wall-clock interval [start, end). Equal endpoints protect the whole day. */
internal data class ProtectionHours(val start: Int, val end: Int) {
    init { require(start in 0..1439 && end in 0..1439) }

    fun contains(minute: Int): Boolean = when {
        start < end -> minute in start until end
        else -> minute >= start || minute < end
    }

    fun removesCoverage(previous: ProtectionHours) = (0..1439).any { previous.contains(it) && !contains(it) }
    fun label(arabic: Boolean = true): String {
        if (start == end) return if (arabic) "طوال اليوم" else "All day"
        val from = format(start)
        val to = format(end)
        return if (arabic) "من $from إلى $to" + if (end < start) " من اليوم التالي" else ""
        else "$from to $to" + if (end < start) " the next day" else ""
    }

    companion object {
        fun format(minute: Int) = LocalTime.ofSecondOfDay(minute * 60L).toString()
        fun parse(text: String): Int {
            val value = text.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
            require(value.matches(Regex("[0-9]{1,2}:[0-9]{2}")))
            return LocalTime.of(value.substringBefore(':').toInt(), value.substringAfter(':').toInt()).toSecondOfDay() / 60
        }
    }
}

internal enum class GuardianTimer(val key: String, val defaultSeconds: Int, val maximum: Int) {
    COOLDOWN("cooldown", 30, 60),
    PRESENCE("presence", 20, 55);

    fun accepts(seconds: Int) = seconds in 5..maximum && seconds % 5 == 0
}

internal data class TimerSetting(val active: Int, val pending: Int? = null, val due: Long? = null)

internal data class GuardianTiming(
    val cooldownSeconds: Int = GuardianTimer.COOLDOWN.defaultSeconds,
    val presenceSeconds: Int = GuardianTimer.PRESENCE.defaultSeconds,
) {
    init {
        require(GuardianTimer.COOLDOWN.accepts(cooldownSeconds))
        require(GuardianTimer.PRESENCE.accepts(presenceSeconds))
    }

    val cooldownMs get() = cooldownSeconds * 1000L
    val presenceMs get() = presenceSeconds * 1000L

    fun remainingCooldown(lastUnlockMs: Long?, nowMs: Long): Long {
        if (lastUnlockMs == null) return 0L
        return (cooldownMs - (nowMs - lastUnlockMs)).coerceIn(0L, cooldownMs)
    }
}

internal data class ProtectionSchedule(
    val hours: ProtectionHours? = null,
    val pendingHours: ProtectionHours? = null,
    val quota: Int = 0,
    val pendingQuota: Int? = null,
    val exceptions: Set<LocalDate> = emptySet(),
    val disabling: Boolean = false,
    val hoursDue: Long? = null,
    val quotaDue: Long? = null,
    val cooldown: TimerSetting = TimerSetting(GuardianTimer.COOLDOWN.defaultSeconds),
    val presence: TimerSetting = TimerSetting(GuardianTimer.PRESENCE.defaultSeconds),
) {
    val timing = GuardianTiming(cooldown.active, presence.active)

    fun timer(kind: GuardianTimer) = when (kind) {
        GuardianTimer.COOLDOWN -> cooldown
        GuardianTimer.PRESENCE -> presence
    }

    fun protects(instant: Instant, zone: ZoneId): Boolean {
        val local = instant.atZone(zone)
        return local.toLocalDate() !in exceptions && hours?.contains(local.toLocalTime().toSecondOfDay() / 60) == true
    }

    fun canBookTomorrow(instant: Instant, zone: ZoneId): Boolean {
        val day = instant.atZone(zone).toLocalDate().plusDays(1)
        val used = exceptions.count { it.year == day.year && it.month == day.month }
        return day.atStartOfDay(zone).toLocalDate() == day &&
            quota in 1..MAX_QUOTA && used < quota && day !in exceptions &&
            day.atStartOfDay(zone).toInstant().toEpochMilli() - instant.toEpochMilli() >= DELAY_MS
    }

    companion object {
        const val MAX_QUOTA = 5
        const val DELAY_MS = 12 * 60 * 60 * 1000L
    }
}
