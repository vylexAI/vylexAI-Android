package com.vylexai.app.domain.earnings

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyTallyTest {
    private val monday = LocalDate.of(2026, 12, 14).toEpochDay()
    private val tuesday = monday + 1

    private fun bsai(v: String) = BigDecimal(v)

    @Test fun `first total ever shows nothing for today`() {
        val t = DailyTally.next(null, "user-a", monday, tasks = 97, bsai = bsai("0.194"))
        assertEquals(0, t.todayTasks(monday))
        assertEquals(0, t.todayBsai(monday).signum())
    }

    @Test fun `counts only growth of the server's accepted totals`() {
        var t = DailyTally.next(null, "user-a", monday, 10, bsai("0.020"))
        t = DailyTally.next(t, "user-a", monday, 13, bsai("0.026"))
        assertEquals(3, t.todayTasks(monday))
        assertEquals(bsai("0.006"), t.todayBsai(monday))
    }

    @Test fun `resets at local midnight even before a new total arrives`() {
        var t = DailyTally.next(null, "user-a", monday, 10, bsai("0.020"))
        t = DailyTally.next(t, "user-a", monday, 15, bsai("0.030"))
        assertEquals(5, t.todayTasks(monday))
        // Tuesday, nothing fetched yet: the Monday tally reads as zero.
        assertEquals(0, t.todayTasks(tuesday))
        assertEquals(0, t.todayBsai(tuesday).signum())
    }

    @Test fun `new day uses the last total seen before midnight as the baseline`() {
        var t = DailyTally.next(null, "user-a", monday, 10, bsai("0.020"))
        t = DailyTally.next(t, "user-a", monday, 15, bsai("0.030"))
        t = DailyTally.next(t, "user-a", tuesday, 17, bsai("0.034"))
        assertEquals(tuesday, t.epochDay)
        assertEquals(2, t.todayTasks(tuesday))
        assertEquals(bsai("0.004"), t.todayBsai(tuesday))
    }

    @Test fun `switching accounts starts over`() {
        var t = DailyTally.next(null, "user-a", monday, 10, bsai("0.020"))
        t = DailyTally.next(t, "user-a", monday, 12, bsai("0.024"))
        t = DailyTally.next(t, "user-b", monday, 50, bsai("0.100"))
        assertEquals(0, t.todayTasks(monday))
        t = DailyTally.next(t, "user-b", monday, 51, bsai("0.102"))
        assertEquals(1, t.todayTasks(monday))
    }

    @Test fun `server totals going down never show negative`() {
        var t = DailyTally.next(null, "user-a", monday, 10, bsai("0.020"))
        t = DailyTally.next(t, "user-a", monday, 8, bsai("0.016"))
        assertEquals(0, t.todayTasks(monday))
        t = DailyTally.next(t, "user-a", monday, 9, bsai("0.018"))
        assertEquals(1, t.todayTasks(monday))
    }
}
