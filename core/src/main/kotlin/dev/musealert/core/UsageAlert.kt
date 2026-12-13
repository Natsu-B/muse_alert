package dev.musealert.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 警告 1 回分の内容。全画面の警告と、警告メールに使う。
 * 経過時間と今日の合計は警告した時点の値で、どちらも継続中のセッションを含む。
 */
data class UsageAlert(
    val packageName: String,
    val label: String,
    val sessionStartMillis: Long,
    val alertedAtMillis: Long,
    val todayMillis: Long,
    val thresholdMinutes: Int,
    /** この連続使用で何回目の警告か。 */
    val alertNumber: Int,
) {
    val sessionMinutes: Long
        get() = (alertedAtMillis - sessionStartMillis) / 60_000

    val todayMinutes: Long
        get() = todayMillis / 60_000

    fun subject(): String = "$SUBJECT_TAG $label ${sessionMinutes}分"

    fun body(zone: ZoneId): String = buildString {
        val start = Instant.ofEpochMilli(sessionStartMillis)
        val alertedAt = Instant.ofEpochMilli(alertedAtMillis)
        appendLine("${label}を${sessionMinutes}分間続けて使っています（${clock(alertedAt, zone)} 時点）。")
        appendLine()
        appendLine("- 今回: ${clock(start, zone)}から ${sessionMinutes}分（目標 ${thresholdMinutes}分）")
        appendLine("- 今日の${label}の合計: ${todayMinutes}分")
        appendLine("- この連続使用での警告: ${alertNumber}回目")
        appendLine()
        appendLine("---")
        appendLine("format: $FORMAT")
        appendLine("alerted_at: ${iso(alertedAt, zone)}")
        append("alert: package=$packageName")
        append(" session_start=${iso(start, zone)}")
        append(" session_seconds=${(alertedAtMillis - sessionStartMillis) / 1000}")
        append(" today_seconds=${todayMillis / 1000}")
        append(" threshold_minutes=$thresholdMinutes")
        append(" alert_number=$alertNumber")
        appendLine(" label=\"${label.replace("\"", "'")}\"")
    }

    private fun clock(instant: Instant, zone: ZoneId) = instant.atZone(zone).format(CLOCK)

    private fun iso(instant: Instant, zone: ZoneId) =
        ZonedDateTime.ofInstant(instant.truncatedTo(ChronoUnit.SECONDS), zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    companion object {
        const val SUBJECT_TAG = "[usage-alert]"
        const val FORMAT = "muse-alert-alert/v1"
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
    }
}
