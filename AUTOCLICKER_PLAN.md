# Autoclicker — Implementation Plan

Plan document for Claude Code. Written 2026-08-26. Personal-use Android autoclicker,
distributed as a self-built APK from a GitHub repo. **Not for Play Store distribution**
(see §11).

> Implementation status is tracked in §9. Where the build deviates from this plan, the
> deviation and its reason are recorded in §12.

---

## 1. Goal

A minimal, ad-free, no-network autoclicker that can:

- Tap at one or more fixed screen coordinates
- Hold (long-press) at a coordinate for an arbitrary user-set duration
- Repeat on a user-set interval, with a repeat count or run-until-stopped
- Be started/stopped from a floating on-screen control that stays visible over other apps

**Non-goals for v1:** swipes/drags, image or color detection, macro recording, root,
cloud sync, any network access at all. The app should request zero network permissions —
that alone differentiates it from every Play Store clone.

---

## 2. How this actually works (read before writing code)

There is exactly one non-root way to inject touches into other apps:
`AccessibilityService.dispatchGesture()`. Everything else in this plan is scaffolding
around that call.

Key API facts, verified:

| Thing | Constraint |
|---|---|
| `dispatchGesture()` | API 24+ |
| `GestureDescription.StrokeDescription(path, startTime, duration)` | API 24+ |
| `StrokeDescription.continueStroke(...)` / `willContinue` | **API 26+** — required for holds longer than the per-gesture cap |
| Max single gesture duration | Query at runtime with `GestureDescription.getMaxGestureDuration()` (currently 60 s). Do not hardcode. |
| Multi-display | `GestureDescription.Builder.setDisplayId()` is API 30+. Default display is fine for v1. |

### 2.1 Critical behaviors that will waste a day if missed

1. **One gesture at a time.** `dispatchGesture()` is asynchronous and dispatching a new
   gesture cancels any in-flight one. The click loop must be driven by the
   `GestureResultCallback` (`onCompleted` / `onCancelled`), *not* by a fixed-rate timer
   firing independently. Chain the next tap from the callback.
2. **Path must have exactly one contour.** A `Path` with only `moveTo()` is rejected.
   Use `moveTo(x, y)` then `lineTo(x, y)`. If a device rejects the zero-length contour,
   fall back to a 1 px offset on the `lineTo`.
3. **Holds longer than `getMaxGestureDuration()`** must be split: dispatch stroke 1 with
   `willContinue = true`, then in `onCompleted` dispatch
   `previousStroke.continueStroke(path, 0, chunkMs, willContinue)` until the total hold
   duration is reached, with the final chunk `willContinue = false`. Any gap or dropped
   chunk releases the press — treat a dropped continuation as an error and stop the run.
4. **Drift.** Use `SystemClock.elapsedRealtime()` deltas to compute the next delay, not
   `delay(intervalMs)` in a loop, or a 50 ms interval will slowly become 65 ms.
5. **Your own overlay can eat the tap.** Injected gestures go to whatever window is under
   the coordinate. If the floating bubble sits over the target point, it may swallow it.
   Mitigations, in order of preference: `FLAG_NOT_TOUCHABLE` on any non-interactive
   overlay layer (point markers, crosshairs); keep the control bubble draggable and small;
   if needed, hide the overlay window immediately before dispatch and restore in the
   callback. Verify empirically on the target device early — this is the #1 source of
   "it just doesn't click" reports.
6. **Some apps reject injected input.** Banking apps and games with anti-cheat can and do
   ignore accessibility-injected touches. This is a platform-level limitation, not a bug
   to chase. Fail loudly rather than retrying forever.
7. **Restricted Settings.** On sideloaded APKs, Android blocks enabling the accessibility
   service until the user does App info → ⋮ → *Allow restricted settings*. Detect that the
   service isn't enabled and show step-by-step instructions including this step; users will
   otherwise assume the app is broken.

---

## 3. Toolchain — pinned versions (current as of 2026-08-26)

All rows below were re-verified against primary sources during implementation. The live
table, including the sources used, is in `CLAUDE.md`.

| Component | Version | Notes |
|---|---|---|
| compileSdk / targetSdk | **37** (Android 17) | Max API level AGP 9.3 supports |
| minSdk | **30** | Hard floor is 26 (`continueStroke`). 30 avoids compat branches. |
| AGP | **9.3.0** | July 2026 release |
| Gradle | **9.5.0** | AGP 9.3 minimum and default |
| Kotlin | **2.3.21** | |
| JDK (build) | **21** (Temurin) | AGP 9.3 floor is 17; 21 is better for Gradle |
| Compose BOM | **2026.08.00** | Compose 1.12; targets compileSdk 37 |
| SDK Build Tools | **36.0.0** | AGP 9.3 minimum and default — *not* 37 |

**AGP 9 gotcha:** AGP 9 ships *built-in Kotlin support*. Most tutorials and LLM training
data still show `id("org.jetbrains.kotlin.android")`. Follow
`developer.android.com/build/migrate-to-built-in-kotlin` for the current DSL instead of
copying older snippets. Same for the Compose compiler plugin wiring.

Use a Gradle version catalog (`gradle/libs.versions.toml`) for everything. No dynamic
versions (`9.3.+`) anywhere.

**UI decision:** Compose for the settings Activity, classic Views for the floating overlay.
Compose in a `WindowManager` overlay needs a manually-attached `ViewTreeLifecycleOwner` /
`SavedStateRegistryOwner` and is a known source of crashes — not worth it for a drag handle
and two buttons.

---

## 4. Architecture

```
core/                                # pure Kotlin JVM module, no Android imports
  ClickProfile.kt                    # serializable config model
  ClickScheduler.kt                  # what to do next, when. Injectable clock.
app/
  service/
    ClickerAccessibilityService.kt   # owns dispatchGesture, the run loop, overlay lifecycle
    GestureFactory.kt                # Path/StrokeDescription/GestureDescription builders
    RunNotifications.kt              # persistent stop control
    StopRunReceiver.kt               # backs the notification Stop action
    RunState.kt                      # shared service <-> UI state
  overlay/
    OverlayController.kt             # WindowManager add/remove/update
    BubbleView.kt                    # draggable start/stop control
    PointMarkerView.kt               # FLAG_NOT_TOUCHABLE target indicators
    PointPickerOverlay.kt            # full-screen touch-to-set-coordinate mode
  data/
    ProfileRepository.kt             # DataStore-backed
  ui/
    MainActivity.kt                  # setup, permissions (Compose)
    AutoclickerScreen.kt             # profile editor
```

`ClickScheduler` must be pure Kotlin with an injected time source and **no Android
imports** — it's the only part that's meaningfully unit-testable, and it's where the bugs
will be. It lives in its own Gradle module so that is enforced by the compiler (see §12).

### Config model

```kotlin
data class ClickPoint(
    val x: Float,
    val y: Float,
    val action: Action,          // Tap(durationMs = 50) | Hold(durationMs)
    val delayAfterMs: Long,
)

data class ClickProfile(
    val name: String,
    val points: List<ClickPoint>, // size 1 == simple autoclicker
    val startDelayMs: Long,
    val repeat: Repeat,           // Forever | Count(n)
    val jitter: Jitter?,          // optional ± px and ± ms randomization
    val autoStopAfterMs: Long?,   // safety cap, default 30 min
)
```

Persist with `androidx.datastore` (Preferences) + `kotlinx.serialization`. Room is
overkill.

---

## 5. Manifest and service config

See `app/src/main/AndroidManifest.xml` and `app/src/main/res/xml/accessibility_service_config.xml`.

Deliberate choices:

- `canRetrieveWindowContent="false"` — we never read screen contents. This is the whole
  privacy pitch; do not turn it on for convenience.
- `accessibilityEventTypes` set to a single minimal type, not `typeAllMask` — we don't
  consume events at all, we only dispatch.
- `isAccessibilityTool="false"` — an autoclicker is an automation tool, and Google
  explicitly lists automation tools as ineligible for that flag. Setting it `true` triggers
  a Play Protect warning ("This app can request full control of your device…").

Permissions: `POST_NOTIFICATIONS` (runtime, API 33+) for the persistent stop-control
notification. **No `INTERNET` permission.** No `SYSTEM_ALERT_WINDOW` if using
`TYPE_ACCESSIBILITY_OVERLAY` (see below).

### Overlay window type

Prefer `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY`, added from within the
accessibility service — it does not require the draw-over-other-apps permission. Fall back
to `TYPE_APPLICATION_OVERLAY` + `SYSTEM_ALERT_WINDOW` only if the accessibility overlay
misbehaves with injected input. Fewer permissions requested = the app looks less like the
sketchy ones it's replacing.

---

## 6. Safety / failsafes

Non-negotiable for something that injects taps into arbitrary apps:

- Persistent notification with a **Stop** action while a run is active
- Hard stop when the accessibility service is disabled or `onUnbind` fires
- `autoStopAfterMs` cap, defaulting to 30 minutes, applied even to "run forever"
- Visible countdown on start (3 s) so the user can bail
- Never start automatically on boot, never restart itself after a crash
- Optional (v1.1): volume-down as a global kill switch via
  `canRequestFilterKeyEvents="true"` + `FLAG_REQUEST_FILTER_KEY_EVENTS` and `onKeyEvent()`.
  Costs an extra scary-sounding permission grant; make it opt-in in settings.

---

## 7. Repo layout and CI

```
/AUTOCLICKER_PLAN.md      # this file
/CLAUDE.md                # persistent context for Claude Code: versions, conventions, gotchas
/core/…
/app/…
/gradle/libs.versions.toml
/.github/workflows/build.yml
```

`CLAUDE.md` carries the pinned version table from §3 and the pitfalls list from §2.1 so it
survives across sessions.

See `.github/workflows/build.yml`. Notes that turned out to matter:

- The action major tags were verified before pinning.
- This section originally assumed compileSdk 37 would be missing from the hosted runner
  image and needed an explicit `sdkmanager` install. Both halves were wrong: the image
  already ships the API 37 platforms and Build Tools 36.0.0, and **there is no package
  called `platforms;android-37`** — API levels now carry a minor version, so the packages
  are `android-37.0` / `android-37.1`. Asking for `android-37` is what made the first CI
  run fail. The workflow now installs nothing.
- Debug-signed APKs install fine for personal use. A `release` job triggered on `v*` tags
  attaches an APK to a GitHub Release, so installing on the phone is just opening a URL.
  Signing material comes from repo secrets (keystore → base64 → secret → decoded in a
  workflow step). The keystore is never committed; `.gitignore` covers `*.jks`.

---

## 8. Testing

Automated:

- Unit tests for `ClickScheduler` with a fake clock: interval accuracy, drift correction,
  repeat counts, auto-stop, hold-chunk splitting math around the max-duration boundary,
  jitter bounds.
- Unit tests for profile serialization round-trip.
- No instrumented gesture tests — CI cannot enable an accessibility service.

Manual matrix (there is no substitute for this):

| Case | Expected |
|---|---|
| Single tap, 100 ms interval, 60 s | Steady rate, no drift > ~5% |
| Hold 5 s | Press registers as a long-press in the target app |
| Hold 90 s | Chained across the max-duration boundary with no release mid-hold |
| Tap point under the floating bubble | Either works or fails visibly — never silently |
| Screen rotation mid-run | Run stops or coordinates remap; no taps at stale coordinates |
| Screen off / app backgrounded | Run stops cleanly |
| Service disabled mid-run | Immediate stop, notification cleared |

Local dev shortcut for enabling the service without tapping through Settings each build:

```
adb shell settings put secure enabled_accessibility_services \
  dev.mhayden.autoclicker/dev.mhayden.autoclicker.service.ClickerAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

---

## 9. Phases and acceptance criteria

**Phase 0 — scaffold.** Empty app, version catalog, CI green, debug APK downloadable from
Actions. *Done when: an artifact installs and launches on the device.*

**Phase 1 — proof of mechanism.** Accessibility service + coordinate + a start/stop
control. *Done when: taps land in another app at a steady rate and stop reliably.* Do not
proceed until the overlay-eats-the-tap question (§2.1 #5) is answered empirically.

**Phase 2 — overlay.** Draggable bubble with start/stop, tap-to-set point picker, target
markers. *Done when: the whole start→pick→run→stop cycle happens without opening the app.*

**Phase 3 — config.** Profile model, DataStore persistence, settings UI, multi-point
sequences. *Done when: profiles survive a reboot.*

**Phase 4 — holds.** Arbitrary hold durations including chained continuations, per-point
delays, jitter, auto-stop. *Done when: the 90 s hold test passes.*

**Phase 5 — polish.** Notification stop action, first-run setup flow including the
restricted-settings instructions, optional key-event kill switch, release signing, README
with install instructions.

### Status

Code for Phases 0–5 is written. CI is green: `:core:test` passes (28 tests), `:app`
compiles, and `assembleDebug` produces an installable APK as an Actions artifact — so
**Phase 0's acceptance criterion is met apart from installing and launching it.**

Remaining caveats:

- Everything in the **manual matrix in §8 is unverified.** No physical device was
  available, and no amount of unit testing substitutes for it. Phase 1's acceptance
  criterion — taps actually landing — has not been met, only implemented. Phases 2–4
  are likewise implemented but never exercised.
- The optional volume-down kill switch (§6, v1.1) is **not implemented**. It costs an extra
  permission grant and was scoped as v1.1.
- **Compiling is not the same as working.** The two questions that decide whether this app is usable at
  all — §2.1 #5 (does our own overlay eat the tap) and §2.1 #6 (does the target app accept
  injected input) — are answerable only on the device.

---

## 10. Open questions

Answered with defaults during implementation; revisit if any assumption is wrong.

1. **Target Android version of the device.** Assumed recent; `minSdk` is 30. If the device
   is on Android 14+, raising `minSdk` to 34 would delete some compat surface.
2. **Single point or multi-point sequences in v1?** Built for **multi-point**. A
   single-element list is exactly the plain autoclicker case, so this costs nothing and
   avoids a rewrite later.
3. **Is the target app a game with anti-cheat?** Unknown. Still worth a 10-minute Phase 1
   spike before relying on any of this — see §2.1 #6.

---

## 11. Distribution reality check

This app is not Play Store material: Google Play requires a Permission Declaration Form
for any app using the AccessibilityService API, explicitly excludes automation tools from
the `isAccessibilityTool` exemption, and requires prominent disclosure + consent otherwise.
Sideloading is the plan, and that's fine.

Relevant to the next couple of years: Google's developer-verification requirement starts
enforcing 2026-09-30 in Brazil, Indonesia, Singapore and Thailand, expanding globally in
2027. Installing your own unregistered APK will still work via ADB, and via a new
"advanced flow" for power users. If you'd rather not think about it later, the free
limited-distribution account (no government ID, up to 20 devices) covers exactly this use
case.

---

## 12. Deviations from this plan

- **`ClickScheduler` and `ClickProfile` live in a separate `:core` Gradle module** rather
  than under `app/service/` and `app/data/`. §4 requires the scheduler to have no Android
  imports; a module boundary makes that a compile error instead of a convention, and it
  means `./gradlew :core:test` runs with no Android SDK present. Keeping the
  `@Serializable` types there also means `:app` never applies the serialization compiler
  plugin, which sidesteps a question about its interaction with AGP 9's built-in Kotlin.
- **Build Tools 36.0.0, not 37.0.0** as §7 guessed. AGP 9.3 requires and defaults to 36.
- **R8 is disabled for the release build type.** Personal sideload; shrinking buys little
  and serialization keep rules are easy to get subtly wrong without a device to test on.
- **The overlay-eats-the-tap mitigations are ordered slightly differently from §2.1 #5.**
  Markers are `FLAG_NOT_TOUCHABLE` and the bubble is small and draggable as specified, but
  rather than hiding the overlay on every dispatch by default, the bubble is moved clear of
  every target point once at run start. Per-dispatch pass-through is available as an opt-in
  setting, because while it is active the bubble cannot be used to stop the run.
