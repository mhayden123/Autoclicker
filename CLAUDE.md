# Autoclicker - context for Claude Code

Personal-use Android autoclicker, sideloaded from this repo. **Not Play Store material**
(accessibility-API apps need a Permission Declaration Form, and automation tools are
explicitly excluded from the `isAccessibilityTool` exemption).

The full design rationale lives in `AUTOCLICKER_PLAN.md`. This file carries the things
that must survive across sessions: pinned versions and the pitfalls that cost real time.

---

## Pinned versions

Every row was checked against a primary source on 2026-08-26. No dynamic versions
(`9.3.+`) anywhere; everything goes through `gradle/libs.versions.toml`.

| Component | Version | Verified against |
|---|---|---|
| compileSdk / targetSdk | 37 | AGP 9.3 release notes: "max API level supported is 37" |
| minSdk | 30 | Our choice. Hard floor is 26 (`continueStroke`); 30 avoids compat branches and gives `currentWindowMetrics`. |
| AGP | 9.3.0 | developer.android.com AGP 9.3.0 release notes (July 2026) |
| Gradle | 9.5.0 | AGP 9.3 minimum *and* default |
| Kotlin | 2.3.21 | Maven Central + the Compose compiler setup page |
| JDK (build) | 21 | AGP 9.3 floor is 17; 21 is better for Gradle |
| Compose BOM | 2026.08.00 | "Always use the latest Compose BOM version: 2026.08.00" |
| SDK Build Tools | 36.0.0 | AGP 9.3 minimum *and* default - **not 37** |
| CI Android SDK | preinstalled | The ubuntu runner image ships API 37 platforms and Build Tools 36.0.0/37.0.0 |
| androidx.core | 1.19.0 | androidx releases page |
| androidx.activity | 1.13.0 | androidx releases page |
| androidx.lifecycle | 2.11.0 | androidx releases page |
| androidx.datastore | 1.2.1 | androidx releases page |
| kotlinx-serialization-json | 1.11.0 | Maven Central |
| kotlinx-coroutines | 1.11.0 | Maven Central |

Newer majors of the CI actions exist (`checkout@v6`, `setup-java@v6`,
`gradle/actions@v5`, `upload-artifact@v5`); the pinned ones are verified working.

### AGP 9 gotchas

- **No `org.jetbrains.kotlin.android` plugin.** AGP 9 ships built-in Kotlin and applying
  the old plugin is a hard error (`Cannot add extension with name 'kotlin'`). Most
  tutorials and LLM training data still show it. The Compose compiler plugin
  (`org.jetbrains.kotlin.plugin.compose`) is still applied separately - built-in Kotlin
  replaces `kotlin-android` only.
- **`android.kotlinOptions {}` is gone**, replaced by `kotlin { compilerOptions {} }`.
  You usually don't need `jvmTarget` there: it defaults to
  `android.compileOptions.targetCompatibility`.
- `compileSdk` / `minSdk` / `targetSdk` are **still plain properties** in AGP 9. The
  deprecated things are the `minSdkVersion(...)` / `targetSdkVersion(...)` *functions*,
  which AGP 10 will remove in favour of the `minSdk { version = release(30) }` block form.
  If you migrate to AGP 10, that is the change to make.
- `kapt` is incompatible with built-in Kotlin (use KSP, or `com.android.legacy-kapt`).
  This project uses neither.

---

## Architecture

```
core/    pure Kotlin JVM - ClickProfile, ClickScheduler. No Android imports, ever.
app/     everything Android.
  service/   ClickerAccessibilityService, GestureFactory, RunNotifications, RunState
  overlay/   OverlayController, BubbleView, PointMarkerView, PointPickerOverlay
  data/      ProfileRepository (DataStore + kotlinx.serialization)
  ui/        MainActivity, AutoclickerScreen (Compose)
```

`:core` is a **separate Gradle module**, not a package inside `:app`. Two reasons:

1. It makes "no Android imports" a compile-time guarantee rather than a convention.
2. `./gradlew :core:test` runs with no Android SDK installed at all, so the only
   meaningfully testable logic stays testable anywhere.

`@Serializable` types all live in `:core`, so `:app` never applies the serialization
plugin; it gets the runtime transitively through `api(libs.kotlinx.serialization.json)`.

UI: Compose for the settings Activity, **classic Views for the overlay**. Compose in a
`WindowManager` overlay needs a hand-attached `ViewTreeLifecycleOwner` /
`SavedStateRegistryOwner` and is a known crash source - not worth it for a drag handle
and two buttons.

---

## Pitfalls (these are the ones that cost a day)

1. **One gesture at a time.** `dispatchGesture()` is async and dispatching a new gesture
   cancels any in-flight one. The run loop is chained from `GestureResultCallback`, never
   from an independent timer. `ClickScheduler` returns an absolute `atElapsedMs`; the
   service waits `atElapsedMs - now`.
2. **A Path needs exactly one contour.** `moveTo()` alone is rejected. `GestureFactory`
   uses `moveTo` + `lineTo`, and permanently falls back to a 1 px offset the first time a
   device rejects the zero-length contour.
3. **Holds past `getMaxGestureDuration()` must be chained.** Chunk 1 with
   `willContinue = true`, then `previousStroke.continueStroke(path, 0, chunk, willContinue)`
   from `onCompleted` until done, final chunk `willContinue = false`. Any gap or dropped
   chunk releases the press, so a cancellation is treated as a hard failure, never a retry.
   The max is queried at runtime - never hardcode 60 s.
4. **Drift.** Timing uses `SystemClock.elapsedRealtime()` deltas against an ideal
   timeline, not `delay(interval)` in a loop, or a 50 ms interval becomes 65 ms. If the
   run falls more than `maxCatchUpMs` behind it resyncs instead of firing a catch-up burst.
5. **Our own overlay can eat the tap.** Injected gestures go to whatever window is under
   the coordinate. Mitigations, in order: markers are `FLAG_NOT_TOUCHABLE`; the bubble is
   small, draggable, and gets moved clear of every target point at run start; and an
   opt-in setting makes the bubble untouchable around each dispatch. **This is the #1
   source of "it just doesn't click" reports - verify it on the real device early.**
6. **Some apps reject injected input.** Banking apps and games with anti-cheat ignore
   accessibility-injected touches. Platform limitation, not a bug to chase. Fail loudly.
7. **Restricted Settings.** On a sideloaded APK, Android greys out the accessibility
   toggle until the user does App info -> ⋮ -> *Allow restricted settings*. The setup card
   in the app spells this out; users otherwise assume the app is broken.

---

## Deliberate choices - do not "fix" these

- **No `INTERNET` permission.** Zero network access is the whole pitch. Do not add it.
- **`canRetrieveWindowContent="false"`.** We never read screen contents.
- **`isAccessibilityTool="false"`.** An autoclicker is an automation tool; Google excludes
  those from that flag, and setting it true triggers a Play Protect warning.
- **`accessibilityEventTypes="typeWindowStateChanged"`**, not `typeAllMask` - we dispatch
  events, we never consume them.
- **No `SYSTEM_ALERT_WINDOW`.** Overlays are `TYPE_ACCESSIBILITY_OVERLAY`, added from the
  service, which needs no draw-over-other-apps permission.
- **R8 off for release.** Personal sideload; shrinking buys little and serialization keep
  rules are easy to get subtly wrong.
- **Never starts on boot, never restarts itself after a crash.**

---

## Build and test

```bash
./gradlew :core:test            # scheduler + serialization; no Android SDK needed
./gradlew :app:assembleDebug
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug   # what CI runs
```

Enabling the service without tapping through Settings on every build:

```bash
adb shell settings put secure enabled_accessibility_services \
  dev.mhayden.autoclicker/dev.mhayden.autoclicker.service.ClickerAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

### Android minor API versions

API levels now carry a minor version. The SDK packages are `platforms;android-37.0`,
`android-37.1`, `android-37.2-beta3` - **there is no plain `platforms;android-37`**, and
asking sdkmanager for one fails with "Failed to find package". AGP exposes this as
`compileSdk` plus an optional `compileSdkMinor`; `compileSdk = 37` alone resolves to
`android-37.0`.

CI therefore installs nothing: the hosted runner image already ships the API 37 platforms
and Build Tools 36.0.0. A `sdkmanager` step is not just redundant, it is how this build
first broke.
