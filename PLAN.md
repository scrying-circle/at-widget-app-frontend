# AT Departure Board Widget (Android)

Home-screen widget showing live Auckland Transport departures, styled like
AT's current LCD stop signs. The app itself is only the configuration
UI for the widget.

## Requirements (from the user)
1. Config: list of stops; optionally a set of routes per stop to show.
2. Configurable polling rate.
3. Configurable widget size / text scale (accessibility).
4. Display mimics AT's new LCD signs (user's photo, Dec 2026): dark slate, cyan badge =
   frequent, thin white outline = not, Link buses in their own colours, "Now" when due.
5. Search a stop id/name and add it TEMPORARILY to the display until deselected.
6. Arrow buttons on the widget switch between stops; default = closest stop,
   and it returns there after 5 min unused (`RefreshPolicy.IDLE_SEC`).
7. Resumable across sessions: this file + PROGRESS.md are the source of truth.

## Decisions
- Platform: Android, Kotlin, minSdk 26, AppWidgetProvider + RemoteViews.
  Board is rendered to a Bitmap at the widget's real size and shown in an
  ImageView, so the look is identical on every launcher.
- The feed has colours only for Links, trains and ferries. "Frequent" is AT's published
  rule, two digits or a name (`RouteStyle.kt`); it matches their list.
- Arrows are RemoteViews buttons -> PendingIntent broadcasts to the provider.
- Two speeds (`RefreshPolicy`, `BoardWidgets.update`, `LiveTrackingService`):
  - Live: user taps, a foreground service polls every 30 s for 15 min, screen on only.
  - At rest: one inexact NON-wakeup alarm, for the next departure (redraw from cache)
    or when data is 15 min old (fetch). It never wakes the phone, and an overdue one
    fires on wake, which is how the board catches up on unlock. No WorkManager needed.
- At rest the board shows clock times, live it shows countdowns: a countdown on a
  board that isn't updating is wrong within a minute.
- Data comes from our caching server (BACKEND.md). The released app has no key or
  server setting (removed in 1.1). No AT key ever ships in the APK.
- Cancelled trips stay on the board, marked.
- No FCM: throttled at this rate, and pull-while-looking covers the need.
- Storage: SharedPreferences with JSON (org.json). Network: HttpURLConnection. The app
  has no third-party runtime dependencies.
- Pure logic (models, formatting, nearest-stop, board
  contents) lives in `core/` as a plain Kotlin JVM module so it is unit-testable
  without the Android SDK.

## AT API
Only the server talks to AT (see BACKEND.md). Limits: 600 calls/min, 35,000 calls/week per key; one server
polling every 30 s uses 20,160 a week.

## Architecture
```
at-board-widget/
  PLAN.md PROGRESS.md README.md
  settings.gradle.kts build.gradle.kts gradle.properties
  core/   (JVM Kotlin lib, unit tests)
    Models.kt        Stop, Departure, Config, StopConfig
    Departures.kt    filter by routes, "Now"/minutes/clock
    Refresh.kt       when to fetch, redraw and back off
    Nearest.kt       haversine closest stop
    Board.kt         what the board says
    RouteStyle.kt    route badge colours, frequent rule
  app/    (Android)
    Http.kt          GET with ETag, errors, which server
    ServerApi.kt     our server (BACKEND.md), also the disk cache format
    BoardRepository.kt cached departures and stop list
    BoardWidgets.kt  drawing, stop choice, at-rest refresh
    LiveTrackingService.kt  live session and notification
    AtMobile.kt      hand-off to the official app
    SettingsStore.kt prefs: stops, routes, poll secs, scale, selection
    BoardRenderer.kt Bitmap in the style of the signs
    BoardWidgetProvider.kt  widget events and button taps
    MainActivity.kt  config UI: tabs for stops, settings, about
    StopSearchActivity.kt   search & add temp stop
    res/xml/widget_info.xml, layout/widget_board.xml
```

## State model
- `SettingsStore.stops`: ordered list of {stopId, name, routes:Set<String> (empty = all)}.
- `SettingsStore.tempStop`: nullable StopConfig, shown first/selected until
  cleared (widget shows a "x" button or tapping the temp label clears it).
- `selectedIndex` per appWidgetId; default = nearest of configured stops by
  last known location (coarse permission) else index 0.

## Milestones (tick in PROGRESS.md)
M1 plan+scaffold  M2 core logic+tests  M3 API client  M4 renderer
M5 widget provider (arrows, polling)  M6 config UI  M7 temp stop search
M8 polish (scale, errors, offline), README
