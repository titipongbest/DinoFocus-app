package com.titipong.dinofocus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RoundSplitTest {
    private val zone = ZoneId.systemDefault()
    private val day1 = LocalDate.of(2026, 11, 28)
    private val day2 = day1.plusDays(1)

    private fun at(day: LocalDate, h: Int, m: Int, s: Int = 0, ms: Int = 0): Long =
        day.atTime(h, m, s, ms * 1_000_000).atZone(zone).toInstant().toEpochMilli()

    @Test fun crossMidnight_2330To0030_recordsTwoDinosOf30MinEach() {
        val entries = buildRoundEntries(
            startMs = at(day1, 23, 30),
            endMs = at(day2, 0, 30),
            sp = "rex",
            targetMin = 60,
            tag = "อ่านหนังสือ",
            dead = false,
            zone = zone,
        )
        assertEquals(2, entries.size)
        assertNotEquals(entries[0].id, entries[1].id)

        assertEquals(day1.toString(), entries[0].day)
        assertEquals(30 * 60, entries[0].workSec)
        assertEquals("rex", entries[0].sp)
        assertEquals(60, entries[0].targetMin)
        assertEquals("อ่านหนังสือ", entries[0].tag)
        assertFalse(entries[0].dead)

        assertEquals(day2.toString(), entries[1].day)
        assertEquals(30 * 60, entries[1].workSec)
        assertEquals("rex", entries[1].sp)
        assertEquals(60, entries[1].targetMin)
        assertEquals("อ่านหนังสือ", entries[1].tag)
        assertFalse(entries[1].dead)

        assertTrue(entries[0].ts < entries[1].ts)
        assertEquals("23:59", hhmm(entries[0].ts))
        assertEquals("00:30", hhmm(entries[1].ts))
    }

    @Test fun sameDayRound_staysSingleDino() {
        val entries = buildRoundEntries(
            startMs = at(day1, 14, 0),
            endMs = at(day1, 14, 25),
            sp = "spino",
            targetMin = 25,
            tag = "Blender",
            dead = false,
            zone = zone,
        )
        assertEquals(1, entries.size)
        assertEquals(day1.toString(), entries[0].day)
        assertEquals(25 * 60, entries[0].workSec)
        assertEquals("14:25", hhmm(entries[0].ts))
    }

    @Test fun crossMidnight_withOddSecondsAndMillis_preservesTotalWholeMinutes() {
        // 23:30:30 → 00:30:30 = exact 60 min (29m30s on day1, 30m30s on day2 → 30 + 30)
        val e1 = buildRoundEntries(at(day1, 23, 30, 30), at(day2, 0, 30, 30), "rex", 60, null, false, zone)
        assertEquals(2, e1.size)
        assertEquals(30 * 60, e1[0].workSec)
        assertEquals(30 * 60, e1[1].workSec)

        // 23:30:00.123 → 00:30:00.123 = exact 60 min (29m59.877s + 30m0.123s → 30 + 30)
        val e2 = buildRoundEntries(at(day1, 23, 30, 0, 123), at(day2, 0, 30, 0, 123), "rex", 60, null, false, zone)
        assertEquals(2, e2.size)
        assertEquals(30 * 60, e2[0].workSec)
        assertEquals(30 * 60, e2[1].workSec)

        // 23:30:50 → 00:30:50 = exact 60 min (29m10s + 30m50s → 29 + 31 = 60)
        val e3 = buildRoundEntries(at(day1, 23, 30, 50), at(day2, 0, 30, 50), "rex", 60, null, false, zone)
        assertEquals(2, e3.size)
        assertEquals(29 * 60, e3[0].workSec)
        assertEquals(31 * 60, e3[1].workSec)
    }

    @Test fun endsAtExactMidnight_recordsOnlyFirstDay() {
        val entries = buildRoundEntries(at(day1, 23, 30), at(day2, 0, 0), "trike", 30, null, false, zone)
        assertEquals(1, entries.size)
        assertEquals(day1.toString(), entries[0].day)
        assertEquals(30 * 60, entries[0].workSec)
    }

    @Test fun tinySliverAcrossMidnight_doesNotCreateZeroMinuteDino() {
        // Started 15s before midnight: 15s on day1, 24m45s on day2 → 25m on day2 only
        val before = buildRoundEntries(at(day1, 23, 59, 45), at(day2, 0, 24, 45), "rex", 25, null, false, zone)
        assertEquals(1, before.size)
        assertEquals(day2.toString(), before[0].day)
        assertEquals(25 * 60, before[0].workSec)

        // Ended 20s after midnight: 30m on day1, 20s on day2 → 30m on day1 only
        val after = buildRoundEntries(at(day1, 23, 30, 0), at(day2, 0, 0, 20), "rex", 30, null, false, zone)
        assertEquals(1, after.size)
        assertEquals(day1.toString(), after[0].day)
        assertEquals(30 * 60, after[0].workSec)
    }

    @Test fun giveUpUnderOneMinuteAcrossMidnight_keepsSingleGrave() {
        val entries = buildRoundEntries(at(day1, 23, 59, 50), at(day2, 0, 0, 20), "rex", 25, null, dead = true, zone = zone)
        assertEquals(1, entries.size)
        assertEquals(day2.toString(), entries[0].day)
        assertEquals(0, entries[0].workSec)
        assertTrue(entries[0].dead)
    }

    @Test fun crossMidnight_updatesDailyTotalsStreakAndSyncsCleanly() {
        val dec31 = LocalDate.of(2026, 12, 31)
        val jan1 = LocalDate.of(2027, 1, 1)
        val bangkok = ZoneId.of("Asia/Bangkok")
        val start = dec31.atTime(23, 30).atZone(bangkok).toInstant().toEpochMilli()
        val end = jan1.atTime(0, 30).atZone(bangkok).toInstant().toEpochMilli()

        val entries = buildRoundEntries(start, end, "ptero", 60, "Blender", dead = false, zone = bangkok)
        assertEquals(2, entries.size)
        assertEquals(dec31, Instant.ofEpochMilli(entries[0].ts).atZone(bangkok).toLocalDate())
        assertEquals(jan1, Instant.ofEpochMilli(entries[1].ts).atZone(bangkok).toLocalDate())

        // Verify recomputed() and mergeData() using default zone
        val localEntries = buildRoundEntries(at(day1, 23, 30), at(day2, 0, 30), "ptero", 60, "Blender", dead = false, zone = zone)
        val saved = AppData(collection = localEntries).recomputed()
        assertEquals(30, saved.minutesOn(day1.toString()))
        assertEquals(30, saved.minutesOn(day2.toString()))
        assertEquals(1, saved.dailyPomos[day1.toString()])
        assertEquals(1, saved.dailyPomos[day2.toString()])
        assertEquals(2, saved.totalPomos)
        assertEquals(day2.toString(), saved.lastDay)
        assertEquals(2, saved.streak)

        // Syncing with another device keeps both split entries without double counting
        val merged = mergeData(AppData(), saved)
        assertEquals(2, merged.collection.size)
        assertEquals(30, merged.minutesOn(day1.toString()))
        assertEquals(30, merged.minutesOn(day2.toString()))
    }

    @Test fun ninetyMinuteCapAcrossMidnight_splitsCorrectly() {
        val start = at(day1, 23, 30)
        val end = start + MAX_FOCUS_MS // 01:00 on day2
        val entries = buildRoundEntries(start, end, "diplo", 25, null, dead = false, zone = zone)
        assertEquals(2, entries.size)
        assertEquals(day1.toString(), entries[0].day)
        assertEquals(30 * 60, entries[0].workSec)
        assertEquals(day2.toString(), entries[1].day)
        assertEquals(60 * 60, entries[1].workSec)
    }
}
