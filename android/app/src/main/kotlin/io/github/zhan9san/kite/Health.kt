package io.github.zhan9san.kite

/** A round trip longer than this is worth showing. */
const val SLOW_MILLIS = 300L

/** A ping unanswered this long is shown as late, and sent once more. */
const val LATE_MILLIS = 5_000L

/** A connection silent this long after a ping is dead. */
const val DEAD_MILLIS = 10_000L

/** How long the Mac may be silent before a ping, while something is expected from it. */
const val BUSY_PING_MILLIS = 5_000L

/** The longest time between pings: the Mac drops a phone it has not heard from in 70 seconds. */
const val IDLE_PING_MILLIS = 20_000L

/** How often the connection is looked at. */
const val STEP_MILLIS = 1_000L

/** A gap this long between looks means Android suspended the app. */
private const val SUSPENDED_MILLIS = 4_000L

enum class Path { Direct, Relay }

/** What the app knows about its connection to the Mac. After a failure it keeps the last values. */
data class Health(
    val path: Path? = null,
    val latencyMillis: Long? = null,
    /** When the Mac last sent anything, on the phone's clock since boot. */
    val heardAt: Long? = null,
    /** How long a late ping has waited, or null when none is late. */
    val lateSeconds: Long? = null,
) {
    /** Whether a healthy connection still deserves a word: it is relayed or slow. */
    val notable: Boolean get() = path == Path.Relay || (latencyMillis ?: 0) > SLOW_MILLIS
}

/** Decides when to ping the Mac and when to give up on it. Times are in milliseconds. */
class Pulse(now: Long) {
    enum class Step { Wait, Ping, Dead }

    @get:Synchronized
    var heardAt = now
        private set

    /** Null asks for a ping right away. */
    private var pingedAt: Long? = null

    /** When the first ping since the Mac was last heard went out. */
    private var waitingSince: Long? = null
    private var steppedAt = now

    /** Whether the Mac was given up on. */
    @get:Synchronized
    var dead = false
        private set

    /** Anything from the Mac counts as an answer, so a long reply ahead of the ping's does not end the connection. */
    @Synchronized
    fun heard(now: Long) {
        heardAt = now
        waitingSince = null
    }

    /** Pings at the next step, since the connection may have died unseen. */
    @Synchronized
    fun check() {
        pingedAt = null
    }

    /** What to do now. [busy] means something is expected from the Mac. */
    @Synchronized
    fun step(now: Long, busy: Boolean): Step {
        if (now - steppedAt > SUSPENDED_MILLIS) {
            // No answer could be read while suspended, so the Mac gets its full time again.
            waitingSince = null
            pingedAt = null
        }
        steppedAt = now
        val waiting = waitingSince
        if (waiting != null && now - waiting >= DEAD_MILLIS) {
            dead = true
            return Step.Dead
        }
        val pinged = pingedAt
        val due = when {
            pinged == null -> true
            waiting != null -> now - pinged >= LATE_MILLIS
            now - pinged >= IDLE_PING_MILLIS -> true
            else -> busy && now - maxOf(pinged, heardAt) >= BUSY_PING_MILLIS
        }
        if (!due) return Step.Wait
        pingedAt = now
        if (waiting == null) waitingSince = now
        return Step.Ping
    }

    @Synchronized
    fun lateSeconds(now: Long): Long? = waitingSince?.let { now - it }?.takeIf { it >= LATE_MILLIS }?.let { it / 1000 }
}
