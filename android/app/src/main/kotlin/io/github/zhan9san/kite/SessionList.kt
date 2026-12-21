package io.github.zhan9san.kite

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** When a session last changed, as the session list groups them. */
enum class Period { Today, Yesterday, Week, Older }

/**
 * The session list, newest first: what waits for an answer, then the rest by
 * [Period]. [folders] are the folders that have sessions, most recently used
 * first, for the filter.
 */
data class SessionList(
    val folders: List<String>,
    /** The folder shown, or null for all: a folder left without sessions shows all again. */
    val folder: String?,
    val needsYou: List<SessionSummary>,
    val periods: Map<Period, List<SessionSummary>>,
) {
    val isEmpty get() = needsYou.isEmpty() && periods.isEmpty()
}

/** Sorts [sessions] into a [SessionList], keeping only [folder]'s when it is not null. */
fun sessionList(sessions: List<SessionSummary>, folder: String?, today: LocalDate, zone: ZoneId): SessionList {
    val newest = sessions.sortedByDescending { it.updated }
    val folders = newest.map { it.folder }.distinct()
    val filter = folder?.takeIf { it in folders }
    val shown = if (filter == null) newest else newest.filter { it.folder == filter }
    val (needsYou, rest) = shown.partition { it.status == "waiting" }
    return SessionList(
        folders = folders,
        folder = filter,
        needsYou = needsYou,
        periods = rest.groupBy { period(it.updated, today, zone) }.toSortedMap(),
    )
}

fun period(millis: Long, today: LocalDate, zone: ZoneId): Period {
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    return when {
        !day.isBefore(today) -> Period.Today
        day == today.minusDays(1) -> Period.Yesterday
        day.isAfter(today.minusDays(7)) -> Period.Week
        else -> Period.Older
    }
}
