package io.github.zhan9san.kite

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionListTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 21)

    private fun at(day: LocalDate, hour: Int) = LocalDateTime.of(day, java.time.LocalTime.of(hour, 0)).atZone(zone).toInstant().toEpochMilli()

    private fun session(id: String, folder: String, updated: Long, status: String = "idle") =
        SessionSummary(id = id, title = id, cwd = "/$folder", folder = folder, updated = updated, status = status)

    @Test
    fun periodsFollowThePhonesCalendar() {
        assertEquals(Period.Today, period(at(today, 0), today, zone))
        assertEquals(Period.Today, period(at(today, 23), today, zone))
        assertEquals(Period.Yesterday, period(at(today.minusDays(1), 23), today, zone))
        assertEquals(Period.Week, period(at(today.minusDays(2), 12), today, zone))
        assertEquals(Period.Week, period(at(today.minusDays(6), 0), today, zone))
        assertEquals(Period.Older, period(at(today.minusDays(7), 23), today, zone))
    }

    @Test
    fun waitingSessionsComeFirstAndTheRestByPeriod() {
        val list = sessionList(
            listOf(
                session("old", "kite", at(today.minusDays(30), 9)),
                session("asks", "web", at(today.minusDays(3), 9), status = "waiting"),
                session("now", "kite", at(today, 9), status = "running"),
                session("earlier", "web", at(today, 8)),
                session("last night", "kite", at(today.minusDays(1), 22)),
            ),
            folder = null,
            today = today,
            zone = zone,
        )
        assertEquals(listOf("asks"), list.needsYou.map { it.id })
        assertEquals(listOf(Period.Today, Period.Yesterday, Period.Older), list.periods.keys.toList())
        assertEquals(listOf("now", "earlier"), list.periods.getValue(Period.Today).map { it.id })
        assertEquals(listOf("kite", "web"), list.folders)
    }

    @Test
    fun aFolderFilterKeepsEveryFolderToChooseFrom() {
        val sessions = listOf(
            session("a", "kite", at(today, 9)),
            session("b", "web", at(today, 8), status = "waiting"),
            session("c", "", at(today.minusDays(2), 8)),
        )
        val list = sessionList(sessions, folder = "web", today = today, zone = zone)
        assertEquals(listOf("b"), list.needsYou.map { it.id })
        assertTrue(list.periods.isEmpty())
        assertEquals(listOf("kite", "web", ""), list.folders)
        assertEquals("web", list.folder)
        assertEquals(null, sessionList(sessions, folder = "gone", today = today, zone = zone).folder)
        assertTrue(sessionList(emptyList(), null, today, zone).isEmpty)
    }
}
