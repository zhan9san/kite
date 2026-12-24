# Connection health

**Status:** proposed, not built yet.

How the app shows the state of its connection to the Mac, and how it notices
and replaces a dead one sooner.

## Problem

Requests can time out in the middle of a chat, and nothing says why:

- While connected, the app shows nothing about the connection. After a
  failure, the banner's **Details** shows only the raw error.
- The app pings every 20 seconds and waits 15 seconds for the answer, so a
  dead connection can go unnoticed for about 35 seconds. A request gives up
  after 30, so a message can time out first.
- The app does not react when the phone changes networks, and does not check
  a connection that is still open when it returns to the screen.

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
- **Late** means a ping has waited over 2 seconds. The time shown counts from
  the last data the Mac sent.
- The session list shows the same text under the Mac's name.

**⋮ → Details** in a chat always shows the connection, healthy or not:

- **Connection:** direct or relay
- **Latency:** the last ping's round trip
- **Phone network:** Wi-Fi, cellular, VPN or none
- **Last reply from Mac:** how long ago

**Details** in the "Can't reach" banner keeps the raw error, and adds the last
path and latency, the phone's network, the time since the last reply, and the
step that failed: connecting, a ping or a request.

The path comes from Tailcat's `TailcatClient.getPath()` and the latency from
timing the ping, so neither sends anything extra. None of this leaves the
phone.

## Noticing a dead connection

| App | Ping | Gives up after |
| --- | --- | --- |
| Waiting for a reply, or Claude is working | every 5 seconds | 5 seconds |
| Open but idle | every 20 seconds, as today | 5 seconds |
| Off screen | as when idle, until it closes after 30 seconds | 5 seconds |

- Anything the Mac sends counts as an answer, so a long reply that delays the
  ping's own answer does not end a working connection.
- A fast ping is skipped when data has just arrived. The app still pings at
  least every 20 seconds, because the Mac drops a phone it has not heard from
  in 70.
- With no answer in time, the app closes the connection and reconnects at
  once. Further failures back off as they do today.

While Claude works, a dead connection is then noticed in about 10 seconds
instead of 35.

### Battery

Pings are small, but on cellular frequent ones can keep the radio awake. That
is why the app pings fast only while something is expected from the Mac.
Nothing is added once the app has been off screen for 30 seconds.

## Reconnecting sooner

- **The phone changes networks:** Android's network callback tells the app,
  which calls Tailcat's `notifyNetworkChanged()` and pings at once. If the
  app was waiting to retry, it retries now.
- **The app returns to the screen:** it pings at once if the connection is
  still open, rather than trusting it.

In both cases, no answer within 5 seconds means a new connection.

## Not included

Sending a timed-out message again. The Mac may have received it and only the
answer was lost, so a retry could run it twice. That needs a message ID the
daemon can recognize, and is a separate change.

## Open questions

- Are 300 ms for slow and 5 seconds for dead right on a relay? They are first
  guesses, to adjust once the app shows real numbers.
- How often do chats run over a relay rather than directly?
- How much do VPN or proxy apps that capture all traffic, on the Mac or the
  phone, add to the timeouts? They can block direct paths and slow the relay.
- How much battery do the fast pings use on cellular?
