# Play Console answers

Suggested answers, based on what the code does. You make these declarations, so check them.

| Section | Answer |
|---|---|
| Privacy policy | Public URL of `privacy-policy.html` (host it first) |
| Ads | No |
| App access | Everything available without a login |
| Target audience | 13 and over (not designed for children) |
| Government app | No. Not made by or for a government agency |
| Financial / health features | None |
| Content rating | Utility; "no" to violence, user content, etc. |

## Data safety
- Collects or shares user data? **Yes**, one item:
  - **Approximate location**: collected, not shared, **processed ephemerally**, optional, for app functionality.
  - Why: coordinates never leave the phone, but with closest-stop on, the stop number requested is derived from them.
    The cautious answer is to declare it.
- Encrypted in transit? **Yes** (release builds refuse http).
- Deletion: no accounts, nothing stored on the server.
- IP addresses are held only in server memory for rate limiting (`limit.rs`). If you ever log or store them, or add
  analytics, update this form and the privacy policy.

## Foreground service: data sync
**What it does:** "When the user taps LIVE on the widget or Track live in the app, the app downloads live departure times
for the chosen stop about every 30 seconds and shows them in the widget and an ongoing notification. It stops
after 15 minutes by default, or when the user taps Stop or dismisses the notification. It pauses while the screen is off."

**If interrupted or deferred:** "The countdown the user is relying on to catch a service would go stale and show wrong times."

**Video (you record it):** home screen, tap LIVE, countdown changes, pull down the notification, tap Stop. An unlisted YouTube link works.
