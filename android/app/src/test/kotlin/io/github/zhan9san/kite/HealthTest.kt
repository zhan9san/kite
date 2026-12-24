package io.github.zhan9san.kite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTest {
    /** Steps once a second through [seconds], and returns when it pinged and when it gave up. */
    private fun Pulse.run(seconds: IntRange, busy: Boolean, answers: Boolean): Pair<List<Int>, Int?> {
        val pings = mutableListOf<Int>()
        for (second in seconds) {
            val now = second * 1000L
            when (step(now, busy)) {
                Pulse.Step.Ping -> {
                    pings += second
                    if (answers) heard(now + 100)
                }
                Pulse.Step.Dead -> return pings to second
                Pulse.Step.Wait -> Unit
            }
        }
        return pings to null
    }

    @Test
    fun pingsEveryTwentySecondsWhenIdle() {
        assertEquals(listOf(0, 20, 40, 60) to null, Pulse(0).run(0..60, busy = false, answers = true))
    }

    @Test
    fun pingsAboutEveryFiveSecondsWhenBusy() {
        // The answer comes 100 ms after the ping, and the steps are a second apart.
        assertEquals(listOf(0, 6, 12, 18) to null, Pulse(0).run(0..20, busy = true, answers = true))
    }

    @Test
    fun pingsAgainWhenLateThenGivesUp() {
        assertEquals(listOf(0, 5) to 10, Pulse(0).run(0..60, busy = false, answers = false))
    }

    @Test
    fun aBusyConnectionThatDiesIsNoticedWithinSixteenSeconds() {
        val pulse = Pulse(0)
        pulse.run(0..0, busy = true, answers = true)
        assertEquals(listOf(6, 11) to 16, pulse.run(1..60, busy = true, answers = false))
    }

    @Test
    fun anythingFromTheMacCountsAsAnAnswer() {
        val pulse = Pulse(0)
        val pings = mutableListOf<Int>()
        for (second in 0..60) {
            val step = pulse.step(second * 1000L, busy = true)
            assertFalse(step == Pulse.Step.Dead)
            if (step == Pulse.Step.Ping) pings += second
            pulse.heard(second * 1000L + 500)
        }
        // A steady reply needs no fast pings, but the Mac must still hear from the phone.
        assertEquals(listOf(0, 20, 40, 60), pings)
    }

    @Test
    fun checkPingsAtOnce() {
        val pulse = Pulse(0)
        pulse.run(0..3, busy = false, answers = true)
        pulse.check()
        assertEquals(Pulse.Step.Ping, pulse.step(4000, busy = false))
    }

    @Test
    fun aSuspendedAppGivesTheMacItsFullTimeAgain() {
        val pulse = Pulse(0)
        assertEquals(Pulse.Step.Ping, pulse.step(0, busy = false))
        assertEquals(listOf(300, 305) to 310, pulse.run(300..400, busy = false, answers = false))
    }

    @Test
    fun lateCountsFromTheUnansweredPing() {
        val pulse = Pulse(0)
        pulse.step(0, busy = false)
        assertNull(pulse.lateSeconds(4_999))
        assertEquals(8L, pulse.lateSeconds(8_200))
        pulse.heard(8_300)
        assertNull(pulse.lateSeconds(9_000))
    }

    @Test
    fun onlyARelayedOrSlowConnectionIsNotable() {
        assertFalse(Health().notable)
        assertFalse(Health(Path.Direct, 300).notable)
        assertTrue(Health(Path.Direct, 301).notable)
        assertTrue(Health(Path.Relay, 20).notable)
    }
}
