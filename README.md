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
- **Spread**: swipe in from the right edge for cards of open apps (tap to open, x to close).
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

## New in 0.18
- App drawer column count is now capped by the real screen width and recalculated on every layout, so it cannot get stuck with dozens of tiny icons after a rotation.
- Swiping down from the Aubergine top bar over an app opens the Aubergine panel, and if Android's notification shade opens as well it is closed again with a Back action. This relies on recognising the shade's window name, which differs between phones, so it may not catch yours. Turn off "Cover system status bar" in the Shell tab if you would rather keep Android's notification shade.

## New in 0.17
- The full app drawer now opens only from the apps button (the grid of dots) at the bottom of the dock. Swiping in from the left opens the dock and stops there; an open drawer can still be swiped shut.

## New in 0.16
- **Aubergine navigation bar.** With the accessibility service on and 3-button navigation, a dark bar with small back, home and recents buttons is drawn over the system navigation bar. Recents opens Android's own Recents screen. It covers the system bar but cannot free space, so apps still lay out above it; for a smaller bar use gesture navigation. It hides in landscape and shows over full-screen portrait apps. Switch it off with "Aubergine navigation bar" in the Shell tab.

## New in 0.15
- The open-apps swipe is gone: no right-edge swipe on the home screen or over apps, and no right-edge handle. Use Android's own Recents button.

## New in 0.14
- The Recents button is no longer intercepted: it shows the normal Android Recents screen. The Aubergine open-apps spread is still available by swiping in from the right edge (over apps with "Edge swipes" on, or on the home screen).

## New in 0.13
- Removed the Settings "Force stop" automation and the bounce trick. Closing is the plain kill again (plus Home first if the app is on screen). Android does not let a launcher stop apps that run a foreground service, such as Discord.

## New in 0.10
- Removed the Settings "Force stop" automation from 0.9. Closing is back to 0.8: the x kills the app, and if it is the app on screen you are sent Home first.

## New in 0.8
- Closing the app that is currently on screen now sends you Home first, then kills it (Android refuses to kill an app while it is in front). Closing other open apps is unchanged.

## New in 0.7
- The top bar covers the system status bar in every portrait app again. It only steps aside in landscape. Android gives no dependable way to tell a full-screen portrait app, so use "Cover system status bar" in the Shell tab to turn it off if it gets in the way.

## New in 0.6
- The top bar always covers the system status bar on the Aubergine home screen again (0.5 hid it there by mistake).

## New in 0.5
- The Aubergine top bar steps aside in landscape and when a full-screen app hides the system status bar.
- The dock's home button is now the Aubergine icon.

## New in 0.4
- The edge-swipe strips are now invisible (no lines over apps).
- The lock screen is the lock activity again, so swiping up goes straight to the fingerprint or PIN prompt instead of the system lock screen.

## New in 0.3
- **First-run setup screen** asks for every permission (home app, draw over apps, accessibility, usage access, notifications) the first time you open Aubergine.
- **Recents button** now goes Home and opens the Aubergine spread there, so the system Recents screen is never left underneath. If Aubergine is not the home app it falls back to an overlay.
- **Top bar.** With the accessibility service on, an Aubergine bar is drawn above the system status bar, and panels over apps are drawn above it too, so the system bar no longer shows when you drag down. Switch it off with "Cover system status bar" in the Shell tab.
- **Learn Recents screen** (Shell tab): tap it, then press Recents once, to teach Aubergine your phone's Recents screen.
- **Lock screen** is drawn by the accessibility service when it is on.
- Limit: the cover bar also draws over full-screen apps and videos, and it sits over the system notification shade's top strip.

## New in 0.2
- Aubergine icon (adaptive, with a themed-icon silhouette).
- The app drawer now fills the screen and slides over the launcher bar.
- The top bar covers the camera cutout, and the system status bar is hidden more reliably.
- **Open apps only.** The spread lists apps that are actually in use, and the x (or Close all) kills their background processes.
- **Global overlays.** Edge swipes work over any app and open the launcher, drawer, open apps or indicator panel in a window over it.
- **Recents button.** An optional accessibility service replaces the system Recents screen with the Aubergine spread.
- **Lock screen.** An Aubergine lock screen shown each time the screen turns off.
- A **Shell** tab in the indicator panel to grant the permissions and switch these on or off.

## Turning the new features on
Open the indicator panel (tap the top bar), go to the **Shell** tab and work down the list:
1. **Home app**: make Aubergine your launcher.
2. **Draw over apps**: needed for overlays, and for the lock screen to start.
3. **Usage access**: lets "open apps" see which apps came to the front.
4. **Recents button**: turn on "Aubergine" in Accessibility. Android may warn about accessibility services; this one only watches for the Recents screen opening and reads nothing else.
5. **Edge swipes over apps** and **Lock screen**: tap to switch on.
Android 13 and later also asks once to allow notifications; the small "Aubergine is running" notification keeps the overlays alive.

## Limits
- **Lock screen is cosmetic.** It is drawn over the system one and cannot replace it. With a PIN, pattern or fingerprint, Android still asks after you swipe up, and the Android lock screen can still be reached.
- **Recents button is best effort.** There is no official hook for it. The service reacts after the system Recents screen appears, so it can flash for a moment, and it relies on that screen's name, which differs between phone makers. If your phone is not caught, say which one and the name can be added.
- **"Open" is an estimate.** Android does not tell launchers which apps are running. Open means "came to the front since boot and not closed here". An app the system freed for memory can stay listed until closed. Closing cannot kill the app currently on screen.
- **Notifications and quick toggles stay Android's.** Swipe from the very top edge for the system shade. Apps cannot flip Wi-Fi, Bluetooth or airplane mode on modern Android, so those buttons open the system screen.
- **Edge swipes vs the Back gesture.** The home screen asks Android to leave a 200dp band on each side edge alone. Over other apps the strips sit in that same band. With 3-button navigation there is no conflict.
- Not the Ubuntu font or logo (trademarked/licensed): it uses the system sans-serif and an original mark.
