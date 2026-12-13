package dev.musealert.core

import java.time.LocalTime

/**
 * 監視する時間帯。start == end なら終日。日付をまたぐ指定 (23:00〜07:00) も扱える。
 */
data class TimeWindow(val start: LocalTime, val end: LocalTime) {
    operator fun contains(time: LocalTime): Boolean = when {
        start == end -> true
        start < end -> time >= start && time < end
        else -> time >= start || time < end
    }

    companion object {
        val ALL_DAY = TimeWindow(LocalTime.MIDNIGHT, LocalTime.MIDNIGHT)
    }
}

/**
 * いつ警告するかを決める。最初の警告は thresholdMillis、その後は repeatMillis ごと。
 * repeatMillis が 0 以下なら再通知しない。
 */
data class AlertPolicy(
    val thresholdMillis: Long,
    val repeatMillis: Long,
    val window: TimeWindow = TimeWindow.ALL_DAY,
) {
    /** 経過時間に対して、これまでに出しているべき警告の回数。 */
    fun alertsDue(elapsedMillis: Long): Int = when {
        elapsedMillis < thresholdMillis -> 0
        repeatMillis <= 0 -> 1
        else -> 1 + ((elapsedMillis - thresholdMillis) / repeatMillis).toInt()
    }

    /** 次の警告を出す時刻。再通知しない設定で、もう警告済みなら null。 */
    fun nextAlertAtMillis(startMillis: Long, alertsConsumed: Int): Long? = when {
        alertsConsumed == 0 -> startMillis + thresholdMillis
        repeatMillis <= 0 -> null
        else -> startMillis + thresholdMillis + alertsConsumed * repeatMillis
    }

    /**
     * 次に使用状況を確かめる時刻。次の警告時刻が先ならその時刻、ただし idleMillis より先にはしない。
     * 警告時刻を過ぎているのに出せずにいる (時間帯の外) ときは、idleMillis 後にする。
     * 過ぎた時刻をそのまま返すと、待たずに確認を繰り返して電池を使う。
     */
    fun nextWakeAtMillis(nowMillis: Long, startMillis: Long, alertsConsumed: Int, idleMillis: Long): Long {
        val idle = nowMillis + idleMillis
        val next = nextAlertAtMillis(startMillis, alertsConsumed) ?: return idle
        return if (next > nowMillis) minOf(next, idle) else idle
    }

    /** 新しく警告を出すべきか。時間帯の外では出さない。 */
    fun shouldAlert(elapsedMillis: Long, alertsConsumed: Int, localTime: LocalTime): Boolean =
        localTime in window && alertsDue(elapsedMillis) > alertsConsumed
}
