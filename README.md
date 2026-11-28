# Aubergine

An Ubuntu Touch–style home screen for Android. It is a **launcher**: once you set it as your
home app, it replaces the Android home screen with a dark left-edge launcher, a searchable app
drawer, an indicator panel and a "spread" of recent apps, all in aubergine and orange.

Built the same way as RustBrowser: **Rust core + thin Kotlin shell, no Android Studio, no PWA.**

## What you get
- **Home**: aubergine wallpaper with a ring "infographic": 60 dots for the minutes of the hour,
  an inner dotted ring for the battery, and the time and date in the middle. Tap it to flip the
  bottom line between battery and free storage.
- **Left launcher**: swipe in from the left edge (or tap the small handle). Orange home button on top,
  your pinned apps, and an Apps button at the bottom. Keep swiping to pull out the app drawer.
  Long-press an icon to pin, unpin, move up, open app info or uninstall.
- **App drawer**: search box plus an alphabetical grid. Search is fuzzy (prefix, word start,
  initials like `gm` for Google Maps, subsequence) and ranks by how often you launch an app. Enter launches the top hit.
- **Indicator panel**: tap or pull down the top bar. Pages for Time, Network, Sound (real volume
  sliders) and Battery, plus shortcuts into the matching system settings.
- **Spread**: swipe in from the right edge for cards of recently opened apps (tap to open, x to remove).
- Everything is drawn in code (no layout XML, no image assets, no third-party libraries).

## Layout
- `src/` Rust core: `search` (fuzzy scoring and ranking), `store` (pinned apps, recents, launch counts, saved to a text file), `lib.rs` (JNI)
- `android/` Kotlin shell: `HomeActivity`, `Shell` (gesture and panel engine), `Panels` (dock, drawer, spread, indicator bar and panel), `Views` (icons, glyphs, wallpaper, infographic), `Apps`, `Status`, `Native` (JNI), `Suru` (colours and helpers)

## Build without Android Studio
1. Create a GitHub repo and push this folder.
2. The **Build APK** workflow runs on every push (Actions tab): Rust tests, then cargo-ndk for arm64, armv7 and x86_64, then Gradle builds an APK and an AAB.
3. Download the `AubergineShell-apk` artifact and sideload it.
4. Open **Aubergine** once. Tap **Make Aubergine your home app**, or go to Settings > Apps > Default apps > Home app.

Signing: the repo contains `android/aubergine-release.jks` (password `aubergine`) so every CI build has the same signature and installs over the last one. For a real release, add the secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` and the workflow uses those instead.
Bump `appVersionCode` and `versionName` in `android/app/build.gradle.kts` on every update.

Run the Rust tests locally: `cargo test --lib`.

## Limits (v0.1)
- **No lock screen.** Android does not let an app replace it. Ubuntu's lock-screen ring is not reproduced.
- **Notifications and quick toggles stay Android's.** Swipe from the very top edge to get the system shade. Apps cannot toggle Wi-Fi, Bluetooth or airplane mode on modern Android, so those buttons open the system screen.
- **Spread shows launch history, not live windows.** Android hides other apps' windows from launchers, so cards show the app icon rather than a screenshot. The orange tab on dock icons means "opened recently", not "running".
- **Edge swipes vs the Back gesture.** The app asks Android to leave a 200dp band on each side edge alone. Outside that band, or if the system ignores the request, use the edge handles. With 3-button navigation there is no conflict.
- Not the Ubuntu font or logo (those are trademarked/licensed): it uses the system sans-serif and an original ring-and-dot mark.
