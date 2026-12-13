package dev.musealert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class UsageAlertTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val date = LocalDate.of(2026, 11, 12)
    private fun ms(h: Int, m: Int, s: Int = 0) = ZonedDateTime.of(date.atTime(h, m, s), zone).toInstant().toEpochMilli()

    private val alert = UsageAlert(
        packageName = "com.google.android.youtube",
        label = "YouTube",
        sessionStartMillis = ms(21, 0),
        alertedAtMillis = ms(21, 35, 30),
        todayMillis = (95 * 60 + 30) * 1000L,
        thresholdMinutes = 30,
        alertNumber = 2,
    )

    @Test
    fun `subject says what and how long`() {
        assertEquals("[usage-alert] YouTube 35分", alert.subject())
        assertEquals(35, alert.sessionMinutes)
        assertEquals(95, alert.todayMinutes)
    }

    @Test
    fun `formats for people and machines`() {
        val body = alert.body(zone)
        assertTrue(body, body.startsWith("YouTubeを35分間続けて使っています（21:35 時点）。\n"))
        assertTrue(body, body.contains("- 今回: 21:00から 35分（目標 30分）\n"))
        assertTrue(body, body.contains("- 今日のYouTubeの合計: 95分\n"))
        assertTrue(body, body.contains("- この連続使用での警告: 2回目\n"))
        assertTrue(body, body.contains("format: muse-alert-alert/v1\n"))
        assertTrue(body, body.contains("alerted_at: 2026-11-12T21:35:30+09:00\n"))
        assertTrue(
            body,
            body.contains(
                "alert: package=com.google.android.youtube session_start=2026-11-12T21:00:00+09:00 " +
                    "session_seconds=2130 today_seconds=5730 threshold_minutes=30 alert_number=2 label=\"YouTube\"\n",
            ),
        )
    }

    @Test
    fun `quotes in labels do not break the machine readable part`() {
        val body = alert.copy(label = "My \"App\"").body(zone)
        assertTrue(body, body.contains("label=\"My 'App'\""))
    }
}
