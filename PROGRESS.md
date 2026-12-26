# Progress / handoff

Last updated: 2026-12-25. Read PLAN.md first, then BACKEND.md.

## Status
App side is complete against the contract in BACKEND.md. The server is built separately.

Verified:
- 18 core + 3 app unit tests.
- Lock screen: the notification was seen on a locked GrapheneOS Pixel 8a. It needs a muted DEFAULT-importance channel and
  `VISIBILITY_PUBLIC`; "silent" (LOW) ones are hidden there.
- 8 on-device tests (Pixel 8a, Android 17): polling, notification (eligible as a Live Update), moving
  stops, stopping, server errors with Retry-After, widget rendering.

- R8 release build (signed with the debug key) on an Android 16 emulator, against the real server: search, add, track, add the
  widget, LIVE/STOP on the home screen. The 5 on-device tests also pass there with targetSdk 36.

- 1.1.2: arrow taps no longer wait for earlier downloads, other stops are fetched ahead, and "No departures
  soon" is only shown on recent data (else "Loading…" or "None of your routes soon").
- 1.1.1: changing a stop's routes updates the widget and live notification at once.
- 1.1: tabs and stop reordering, tried on the Pixel 8a.
- 1.0.1: search by words and abbreviations ("mt" = "mount"), new stops fetched as soon as they are added, LIVE/STOP steady
  while switching stops (checked frame by frame on an emulator). On-device tests pass on the Pixel 8a too.
- Debug builds are a separate app (`nz.nextup.widget.debug`), so tests never touch the signed one.

NOT verified:
- **The widget on the lock screen** (declared with `keyguard`; the phone has a setting to allow lock screen widgets).
  Check: it can be added, fits its tile, arrows and LIVE work while locked, MAP asks to unlock first.
- At-rest refresh over hours of real use.
- The flip to the closest stop while actually moving between stops (only the 5 min expiry is tested).

## Next steps
1. ~~Point the app at the real server~~: `atboard.serverUrl=https://at-board-server.fly.dev` (Fly.io; server repo
   is `~/coding/at-widget`, see its README). Try it on the phone against real data.
2. Google Play: follow `store/RELEASE.md`. The code side is done (API 36, R8, signing setup, icon, credits, privacy policy).

## Known limits
- "Nearest stop" can only be worked out while the widget is on the visible home screen or the app is
  open (Android rule without "all the time" location). Otherwise the last nearest stop stands.
- No occupancy column: AT's trip updates don't carry it. The combined `/realtime/legacy` feed might,
  without extra calls; the server would have to pass it on.
- AT Mobile has no per-stop link, so MAP opens its general Live Departures screen.
- A session ends on time or on STOP, not when a particular bus leaves: we track a stop, not a bus.
- After a force-stop the widget stays frozen until the app is opened (Android rule).
