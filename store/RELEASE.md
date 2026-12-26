# Release checklist

1. Create an upload key **outside this folder** and back it up with its password:
   `keytool -genkeypair -v -keystore ~/atboard-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000`
2. Copy `keystore.properties.example` to `keystore.properties` and fill it in. It is git-ignored; never share it.
3. `./gradlew :app:bundleRelease` (JDK 17-21) and upload `app/build/outputs/bundle/release/app-release.aab`.
   Raise `versionCode` in `app/build.gradle.kts` for every upload.
4. Host `privacy-policy.html` at a public URL.
5. Fill in the listing and declarations from `LISTING.md` and `PLAY_CONSOLE.md`.
6. Release to internal testing first, then whatever testing Play asks of your account.

The package name `nz.nextup.widget` can never change after the first upload.
(The code still lives in `nz.atboard`, which users never see.)

## Email to AT (atapidev@at.govt.nz)
> Hi, I've made a free, unofficial Android widget that shows departures from your GTFS and realtime APIs. My server polls
> the realtime feed about every 30 seconds with one key and passes cached results to app users, so users don't call your API.
> Your data sources page says released data is CC BY 4.0. Can you confirm that covers the realtime API and this use?
> The app credits AT and says it is unofficial. It's called "AKL Live Departure Widget", copies the general layout of your stop signs and uses your route
> colours, but not your logo. Is that OK, and is there attribution wording you'd prefer?
