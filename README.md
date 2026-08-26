# Autoclicker

A minimal Android autoclicker: taps and holds at coordinates you pick, on an interval you
set, started and stopped from a floating button that stays visible over other apps.

**No ads. No network access — the app does not request the `INTERNET` permission at all.
It never reads your screen contents.**

Built to be sideloaded from this repo. It is not on the Play Store and is not intended to
be; see [`AUTOCLICKER_PLAN.md` §11](AUTOCLICKER_PLAN.md) for why.

---

## Install

1. Grab an APK:
   - **From a release** — download the APK attached to the latest
     [release](../../releases) and open it on the phone.
   - **From CI** — open the latest green run under
     [Actions](../../actions/workflows/build.yml) and download the `autoclicker-debug`
     artifact.
   - **Build it yourself** — `./gradlew :app:assembleDebug`, then the APK is at
     `app/build/outputs/apk/debug/`.
2. Install it (allow installing unknown apps if prompted).
3. Open Autoclicker and follow the setup card.

### Enabling the accessibility service

Dispatching taps into other apps is only possible through an accessibility service, so
nothing works until this is on.

Settings → Accessibility → Autoclicker → turn on.

**If the toggle is greyed out**, that is Android blocking a sideloaded app rather than
anything being broken. Open App info (long-press the icon → App info), tap the ⋮ menu in
the top corner, choose **Allow restricted settings**, then go back to Accessibility.

The app's setup screen has buttons that take you straight to both places.

---

## Using it

1. **Add point** — the app steps aside and you tap the spot you want clicked. Repeat for as
   many points as you want; they are tapped in order, then repeated.
2. Per point, set the press duration (or switch it to a **hold** of any length) and how long
   to wait afterwards.
3. Set the repeat mode (forever or a count), the start countdown, and the auto-stop cap.
4. **Start.** The app backgrounds itself and the floating button counts down before the
   first tap, so you can bail.

Stop a run in any of these ways:

- Tap the floating button
- Tap **Stop** on the notification
- Turn the screen off
- Rotate the screen (coordinates would be stale, so the run stops rather than tapping
  somewhere unintended)
- Disable the accessibility service

A run also stops on its own when the repeat count finishes or the auto-stop cap is reached.
The cap defaults to 30 minutes and applies even in "repeat forever" mode.

---

## Things it cannot do

- **Some apps ignore injected touches.** Banking apps and games with anti-cheat reject
  accessibility-injected input. This is a platform limitation, not a bug — the app stops
  and tells you rather than silently retrying.
- **The floating button can swallow its own tap.** An injected tap goes to whichever window
  sits under the coordinate. The app moves the button clear of your points when a run
  starts, and the target markers never take touches; if a point is still not registering,
  there is a "let taps pass through the button" setting for it.
- No swipes or drags, no image or colour detection, no macro recording, no root.

---

## Development

```bash
./gradlew :core:test          # scheduler + serialization tests, no Android SDK needed
./gradlew :app:assembleDebug
```

`core/` is a pure Kotlin JVM module holding the config model and the scheduling logic, with
no Android imports — that is where the timing, hold-chunking and jitter rules are tested.
`app/` is everything Android.

See [`CLAUDE.md`](CLAUDE.md) for pinned versions and the platform pitfalls worth knowing
before changing gesture dispatch, and [`AUTOCLICKER_PLAN.md`](AUTOCLICKER_PLAN.md) for the
design rationale.

> Confirmed working on a real device. The edge cases in the `AUTOCLICKER_PLAN.md` §8
> matrix — long chained holds, rotation mid-run, a target point under the floating button
> — have not each been run individually; see §9 for what is and is not verified.
