package io.github.m51hero.covenant

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionScheduleTest {
    private val utc = ZoneId.of("UTC")
    private val noon = Instant.parse("2026-12-31T12:00:00Z")

    @Test fun parsesArabicAndLatinTimesAndRejectsOutOfRangeInputs() {
        assertEquals(510, ProtectionHours.parse(" ٠٨:٣٠ "))
        assertEquals(510, ProtectionHours.parse("8:30"))
        assertEquals("08:30", ProtectionHours.format(510))
        for (value in listOf("24:00", "10:60", "-1:20", "", "1:2", "123:45", "00:00:01")) {
            assertTrue(value, runCatching { ProtectionHours.parse(value) }.isFailure)
        }
    }

    @Test fun dayAndOvernightWindowsIncludeStartAndExcludeEnd() {
        val day = ProtectionHours(480, 1200)
        val night = ProtectionHours(1200, 480)
        assertFalse(day.contains(479))
        assertTrue(day.contains(480))
        assertTrue(day.contains(1199))
        assertFalse(day.contains(1200))
        assertTrue((0..1439).all { day.contains(it) != night.contains(it) })
        assertTrue((0..1439).all { ProtectionHours(480, 480).contains(it) })
    }

    @Test fun extendingEitherSideIsImmediateButShiftingOrShorteningIsDelayed() {
        val night = ProtectionHours(1200, 480)
        assertFalse(ProtectionHours(1199, 481).removesCoverage(night))
        assertFalse(ProtectionHours(0, 0).removesCoverage(night))
        assertTrue(ProtectionHours(1201, 600).removesCoverage(night))
        assertTrue(ProtectionHours(1200, 479).removesCoverage(night))
        assertTrue(night.removesCoverage(ProtectionHours(0, 0)))
    }

    @Test fun usesSelectedLocalDateForHoursAndExceptions() {
        val schedule = ProtectionSchedule(ProtectionHours(1380, 120), exceptions = setOf(LocalDate.parse("2027-01-01")))
        val time = Instant.parse("2026-12-31T23:00:00Z")
        assertTrue(schedule.protects(time, utc))
        assertFalse(schedule.protects(time, ZoneId.of("Europe/Paris")))
        assertFalse(schedule.protects(time.plusSeconds(3600), utc))
        assertTrue(schedule.protects(time.plusSeconds(90000), utc))
        assertFalse(ProtectionSchedule().protects(time, utc))
    }

    @Test fun cutoffIsInclusiveAndQuotaUsesTheMonthOfTomorrow() {
        val december = LocalDate.parse("2026-12-31")
        val schedule = ProtectionSchedule(quota = 1, exceptions = setOf(december))
        assertTrue(schedule.canBookTomorrow(noon, utc))
        assertFalse(schedule.canBookTomorrow(noon.plusMillis(1), utc))
        assertFalse(schedule.canBookTomorrow(noon.minusSeconds(86400), utc))
        assertFalse(schedule.canBookTomorrow(noon.minusSeconds(172800), utc))
        assertFalse(schedule.copy(quota = 0).canBookTomorrow(noon, utc))
        assertFalse(schedule.copy(quota = 6).canBookTomorrow(noon, utc))
        assertFalse(schedule.copy(quota = 2, exceptions = setOf(december.plusDays(1))).canBookTomorrow(noon, utc))
    }

    @Test fun cutoffUsesElapsedDurationAcrossDaylightSavingAndSkippedDates() {
        val schedule = ProtectionSchedule(quota = 1)
        val paris = ZoneId.of("Europe/Paris")
        assertTrue(schedule.canBookTomorrow(Instant.parse("2026-03-29T10:00:00Z"), paris))
        assertFalse(schedule.canBookTomorrow(Instant.parse("2026-03-29T10:00:01Z"), paris))
        assertFalse(schedule.canBookTomorrow(Instant.parse("2011-12-29T11:00:00Z"), ZoneId.of("Pacific/Apia")))
    }
}
