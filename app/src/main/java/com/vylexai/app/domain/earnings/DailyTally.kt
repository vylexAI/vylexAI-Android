package com.vylexai.app.domain.earnings

import java.math.BigDecimal
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * "Today" figures derived only from the coordinator's own totals (VYLEX-24): `/user/stats`
 * reports all-time accepted tasks and credited BSAI for the account, so today's share is
 * the growth since the last total seen before local midnight. Nothing is counted locally,
 * so the dashboard and notification can never run ahead of the wallet.
 *
 * Days are local epoch days (`LocalDate.toEpochDay()`); a tally from an earlier day reads
 * as zero, which is the midnight reset even if no new total has arrived yet.
 */
data class DailyTally(
    /** Account the totals belong to (JWT `sub`), so switching accounts can't mix them. */
    val account: String?,
    val epochDay: Long,
    val baseTasks: Int,
    val baseBsai: BigDecimal,
    val lastTasks: Int,
    val lastBsai: BigDecimal
) {
    fun todayTasks(today: Long): Int =
        if (today == epochDay) (lastTasks - baseTasks).coerceAtLeast(0) else 0

    fun todayBsai(today: Long): BigDecimal =
        if (today == epochDay) (lastBsai - baseBsai).max(BigDecimal.ZERO) else BigDecimal.ZERO

    companion object {
        /** Folds a fresh server total ([tasks], [bsai]) seen on local day [today] into [prev]. */
        fun next(
            prev: DailyTally?,
            account: String?,
            today: Long,
            tasks: Int,
            bsai: BigDecimal
        ): DailyTally = when {
            // First total ever, or a different account: we can't tell what was earned today.
            prev == null || prev.account != account -> fresh(account, today, tasks, bsai)
            // First total of a new day: the last total seen before midnight is the baseline.
            prev.epochDay != today -> DailyTally(
                account = account,
                epochDay = today,
                baseTasks = minOf(prev.lastTasks, tasks),
                baseBsai = prev.lastBsai.min(bsai),
                lastTasks = tasks,
                lastBsai = bsai
            )
            // Totals went down (server-side correction): restart from here.
            tasks < prev.baseTasks || bsai < prev.baseBsai -> fresh(account, today, tasks, bsai)
            else -> prev.copy(lastTasks = tasks, lastBsai = bsai)
        }

        private fun fresh(account: String?, today: Long, tasks: Int, bsai: BigDecimal) =
            DailyTally(account, today, tasks, bsai, tasks, bsai)
    }
}

/** Emits today's local epoch day now and again right after every local midnight. */
fun localEpochDays(zone: () -> ZoneId = ZoneId::systemDefault): Flow<Long> = flow {
    while (true) {
        val now = ZonedDateTime.now(zone())
        emit(now.toLocalDate().toEpochDay())
        val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        delay(Duration.between(now, nextMidnight).toMillis() + MIDNIGHT_SLACK_MS)
    }
}

private const val MIDNIGHT_SLACK_MS = 1_000L
