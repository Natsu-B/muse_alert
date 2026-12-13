package dev.musealert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

private const val MIN = 60_000L

class AlertPolicyTest {
    private val policy = AlertPolicy(thresholdMillis = 5 * MIN, repeatMillis = 5 * MIN)
    private val noon = LocalTime.NOON

    @Test
    fun `does not alert at 4 minutes 59 seconds`() {
        assertFalse(policy.shouldAlert(5 * MIN - 1_000, 0, noon))
    }

    @Test
    fun `alerts at 5 minutes`() {
        assertTrue(policy.shouldAlert(5 * MIN, 0, noon))
    }

    @Test
    fun `alerts again every repeat interval`() {
        assertFalse(policy.shouldAlert(9 * MIN, 1, noon))
        assertTrue(policy.shouldAlert(10 * MIN, 1, noon))
        assertEquals(3, policy.alertsDue(15 * MIN))
    }

    @Test
    fun `no repeat when interval is zero`() {
        val once = policy.copy(repeatMillis = 0)
        assertEquals(1, once.alertsDue(60 * MIN))
    }

    @Test
    fun `does not alert outside the window`() {
        val night = policy.copy(window = TimeWindow(LocalTime.of(23, 0), LocalTime.of(7, 0)))
        assertFalse(night.shouldAlert(10 * MIN, 0, LocalTime.of(22, 59)))
        assertTrue(night.shouldAlert(10 * MIN, 0, LocalTime.of(23, 0)))
        assertTrue(night.shouldAlert(10 * MIN, 0, LocalTime.of(3, 0)))
        assertFalse(night.shouldAlert(10 * MIN, 0, LocalTime.of(7, 0)))
    }

    @Test
    fun `next alert time`() {
        assertEquals(5 * MIN, policy.nextAlertAtMillis(0, 0))
        assertEquals(10 * MIN, policy.nextAlertAtMillis(0, 1))
        assertEquals(null, policy.copy(repeatMillis = 0).nextAlertAtMillis(0, 1))
    }

    @Test
    fun `daytime window`() {
        val day = TimeWindow(LocalTime.of(9, 0), LocalTime.of(18, 0))
        assertTrue(LocalTime.of(9, 0) in day)
        assertFalse(LocalTime.of(18, 0) in day)
        assertTrue(LocalTime.of(3, 0) in TimeWindow.ALL_DAY)
    }

    @Test
    fun `wakes at the next alert when it is sooner than the idle interval`() {
        assertEquals(5 * MIN, policy.nextWakeAtMillis(nowMillis = 4 * MIN + 30_000, startMillis = 0, alertsConsumed = 0, idleMillis = MIN))
        assertEquals(3 * MIN, policy.nextWakeAtMillis(nowMillis = 2 * MIN, startMillis = 0, alertsConsumed = 0, idleMillis = MIN))
        assertEquals(31 * MIN, policy.copy(repeatMillis = 0).nextWakeAtMillis(30 * MIN, 0, 1, MIN))
    }

    @Test
    fun `waits the idle interval when an alert is overdue outside the window`() {
        // 時間帯の外では警告を消化しないので、警告時刻は過ぎたままになる。過ぎた時刻で起き続けてはいけない。
        val night = policy.copy(window = TimeWindow(LocalTime.of(23, 0), LocalTime.of(7, 0)))
        assertFalse(night.shouldAlert(30 * MIN, 0, noon))
        assertEquals(31 * MIN, night.nextWakeAtMillis(nowMillis = 30 * MIN, startMillis = 0, alertsConsumed = 0, idleMillis = MIN))
        assertEquals(6 * MIN, night.nextWakeAtMillis(nowMillis = 5 * MIN, startMillis = 0, alertsConsumed = 0, idleMillis = MIN))
    }
}
