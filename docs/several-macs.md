# Several computers

Part of the [design](design.md). See also
[Connection and security](security.md).

One phone can pair with several computers, Macs or Linux. "Mac" below means
either. The phone uses the same key for each, and each Mac's `--allow` list
holds that key, so pairing another Mac is the same `kite pair` and scan.

- The app connects to one Mac at a time, the current one. The Mac's name in
  the session list's title switches to another Mac; the Computers screen, from
  there or the menu, also adds, renames and removes them. Switching closes
  the connection to the old Mac and goes to the new one's sessions.
- Each Mac has a host ID, a random value made once and kept in `host-id`. A
  phone pairing again with a Mac it already has, for example after the Mac's
  address changed, replaces that entry instead of adding a second one. It
  matches an entry by host ID, or else by address, so older daemons that send
  no host ID still match while their address stays the same.
- A Mac can be given a name on the phone, which replaces the name the Mac
  reports. Two Macs with the same name, such as "MacBook-Pro", are easy to
  tell apart that way.
- Removing a Mac on the phone only forgets it there. The Mac still accepts the
  phone until `kite devices revoke` runs on it.
- A lost or stolen phone has to be revoked on every Mac it was paired with.
- From milestone 3, a push says which Mac sent it, so opening it switches to
  that Mac.
- The app's code calls a Mac a host, and the protocol is the same on Linux.
