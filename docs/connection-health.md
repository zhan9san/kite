# Connection health

How the app shows the state of its connection to the Mac, and how it notices
and replaces a dead one.

## Problem

Requests could time out in the middle of a chat, and nothing said why:

- While connected, the app showed nothing about the connection. After a
  failure, the banner's **Details** showed only the raw error.
- The app pinged every 20 seconds and waited 15 seconds for the answer, so a
  dead connection could go unnoticed for about 35 seconds. A request gives up
  after 30, so a message could time out first.
- The app did not react when the phone changed networks, and did not check a
  connection that was still open when it returned to the screen.

The Mac's log cannot fill the gap. It has no latency, often gives the path as
`via=unknown`, and "went quiet" can mean a lost network or an app that Android
suspended.

## What the app shows

The line under the chat's title, which has the project's name, says more only
when something is worth knowing:

| Connection | Under the title |
| --- | --- |
| Direct and fast | `kite` |
| Relayed or slow | `kite · Relay · 320 ms` |
| A ping is late | `kite · No reply for 8 s`, in amber |
| Lost | `kite`, with the "Can't reach" banner below |

- **Slow** means a round trip over 300 ms.
- **Late** means a ping has waited 5 seconds. The time shown counts from that
  ping.
- The session list shows the same text under the Mac's name.
- Every connection starts on a relay, so "Relay" can show briefly before a
  direct path takes over.

**⋮ → Details** in a chat always shows the connection, healthy or not:

- **Connection:** direct or relay
- **Latency:** the last ping's round trip
- **Phone network:** Wi-Fi, cellular, other or none
- **Last reply from computer:** how long ago

**Details** in the "Can't reach" banner keeps the raw error, and adds the last
path and latency, the phone's network, the time since the last reply, and the
step that failed: connecting, a ping, or an open connection that broke.

The path comes from Tailcat's `TailcatClient.getPath()` and the latency from
timing the ping, so neither sends anything extra. None of this leaves the
phone.

## Noticing a dead connection

| App | Ping |
| --- | --- |
| Expecting a reply, or Claude is working | after 5 seconds of silence |
| Idle | every 20 seconds |

A ping unanswered for 5 seconds is late, and the app sends another. After 10
seconds the connection is dead: the app closes it and reconnects a second
later. Further failures back off, up to 30 seconds. So while Claude works, a
dead connection is noticed in about 15 seconds.

- Anything the Mac sends counts as an answer, so a long reply that delays the
  ping's own answer does not end a working connection.
- However busy the Mac is, the app pings at least every 20 seconds, because
  the Mac drops a phone it has not heard from in 70.
- If Android suspended the app, the wait starts over when it resumes, since no
  answer could be read meanwhile.
- Off screen, the connection still closes after 30 seconds.

The limits are constants in `Health.kt`.

### Battery

Pings are small, but on cellular frequent ones can keep the radio awake. That
is why the app pings fast only while something is expected from the Mac.
Nothing runs once the app has been off screen for 30 seconds.

## Reconnecting sooner

- **The phone changes networks:** Android's network callback tells the app,
  which calls Tailcat's `notifyNetworkChanged()` and pings at once. If the
  app was connecting or waiting to retry, it starts again now.
- **The app returns to the screen:** it pings at once if the connection is
  still open, rather than trusting it.

In both cases, no answer within 10 seconds means a new connection.

## Not included

Sending a timed-out message again. The Mac may have received it and only the
answer was lost, so a retry could run it twice. That needs a message ID the
daemon can recognize, and is a separate change.

## Open questions

- Are 300 ms for slow and 10 seconds for dead right on a relay? They are first
  guesses, to adjust now that the app shows real numbers.
- How often do chats run over a relay rather than directly?
- How much battery do the fast pings use on cellular?
