# AKL Live Departure Widget

Android home-screen widget showing live Auckland Transport departures in the
style of AT's new stop signs. The app is just the config. See PLAN.md (design), BACKEND.md (server
contract) and PROGRESS.md (status).

## Build
Open in Android Studio, let it sync, run `app`. Gradle needs JDK 17-21 (not 25) on the command line.

To bake in your server, set `atboard.serverUrl=https://...` in `gradle.properties`.

## Use
1. Open the app. The build needs a server (above).
2. In Stops, search a stop number/name, then "Add to my list" (permanent) or "Show temporarily". ▲▼ change the order.
3. "Add widget to home screen". Per stop, "Routes…" limits which routes are shown.

On the widget:
- **Tap the board or LIVE** to track for 15 minutes: countdowns, refreshed every 30 s, also in a
  notification. Tap again to extend, STOP to end. It pauses while the screen is off.
- Otherwise it shows clock times, refreshed about every 15 minutes while the screen is on.
- **Arrows** switch stops. After about 5 minutes unused it goes back to the closest one. **MAP** opens AT Mobile. **X** clears a temporary stop.

## Test
- `./gradlew test`: logic and parsing.
- `tools/run-device-tests.sh`: service, network and widget on a connected phone. Uses a separate
  debug app, so the signed one is untouched, and saves pictures of the widget in `app/build/shots`.
- `tools/mock-server.py`: fake server for trying the app by hand (instructions at the top of the file).
- `tools/run-core-tests.sh`: core tests with no Gradle downloads.

## Release
`store/`: checklist, listing text, graphics, privacy policy and Play Console answers. Start with `store/RELEASE.md`.

## Credits
Contains Auckland Transport data, licensed under CC BY 4.0.
Open Sans (Apache License 2.0, `app/src/main/assets/licenses`). Not affiliated with Auckland Transport.
