# Eddy

An open-source Android companion app for the **Wheeltop EDS GeX** electronic rear
derailleur: tune each gear's position, calibrate, remap the buttons, switch cassettes
and keep backups of your setup.

Eddy is an independent project for people who own the hardware. It is **not affiliated
with or endorsed by Wheeltop**. It talks to the derailleur over Bluetooth using the same
commands as the official app, learned by studying how that app talks to the device, for
interoperability. Use it at your own risk, and make your first changes with the bike in a
stand. Firmware updates aren't part of Eddy: use the official Wheeltop app for those.

## Install

Download `eddy-<version>.apk` from the [latest release](../../releases/latest) and open it
on your phone (you'll be asked to allow installs from your browser or file manager).
Needs Android 12 or later. Updates install over the top as long as they come from these
releases.

## What it does

- **Connect:** scan, or one tap to reconnect to your remembered bike. No pairing.
  Every connection reads the full setup (`0x60`, `0x97`, `0x67`, `0x64`,
  `0xFA`/`0xFB`, `0x61`) and saves it as a JSON backup before anything can change.
- **Status:** live current gear on a cassette graphic (from `0x98` pushes),
  batteries, fault codes, mode.
- **Tune:** per-gear position fine-tuning.
  - Follows the gear you're in.
  - ±1 / ±10 steps with hold-to-repeat and haptics.
  - Saves automatically when you pause (one `0x92`, then a `0x61` read-back).
  - Shows the change from where you started; revert one gear or all.
  - A gear can't be moved past its neighbours, and you get a warning past ±150.
  - Gear 1 is locked: it's the calibration anchor (the derailleur refuses to
    fine-tune it), so Tune points to Initial calibration instead.
  - Shift up/down or "Shift to gear N" from the phone (`0x99`) to hear the result.
  - "What do you hear?": tap "ticks or climbs", "rattles or drops" or "runs quietly";
    Eddy picks the direction and halves the step when you go past the quiet spot.
  - Adjust by **Position** (`0x92`, the default) or **Trim** (`0x95 03`/`04`, one step per
    tap for the gear you're in, like the official app's fine-tune panel; not in gear 1).
    After a trim Eddy takes the new position from the derailleur's `0x68` report, or reads
    the table if none comes.
  - A position write only takes effect the next time the derailleur shifts into that gear,
    so after changing the gear you're in, Eddy shifts out of it and back in for you.
  - "Check all gears": a guided sweep. Eddy shifts up through gears 2 to n and back
    down (`0x99`, one gear at a time, reading each `0x98`), asks "What do you hear?" at
    each stop and moves on at "Runs quietly". A summary lists every changed gear with
    Undo, and flags gears that sounded good from one side but needed a change from the
    other (the GeX keeps one position per gear), with a "check again" pass for them.
  - "Predict the rest": once three or more gears, spread across the cassette, are tuned
    (changed, or marked "Runs quietly"), Eddy fits their corrections as one shift plus
    stretch and proposes the other gears in a preview where you can untick any of them.
    It refuses when the tuned gears don't share a pattern (and names the odd one out when
    it can tell), or when a result would cross a neighbour. Writes with `0x92`, with Undo.
  - Stand mode: while Tune or calibration is open, the phone screen stays on, the
    volume keys nudge ±1, and the derailleur is kept awake (`0x63 01`, released
    when you leave; not needed in Racing).
- **Setup:**
  - Cassette profiles: save the cassette that's on the bike, set up a profile
    for another one (3 to 14 speeds, as Wheeltop specifies for the GeX; positions start from your current curve or
    evenly spaced, then edit each gear), and switch between them. Switching
    sends `0x91` (only if the speed count changes) and `0x92` for every gear,
    then reads everything back. It backs up first and can be undone. A saved profile
    can be overwritten with what's on the bike ("Update from bike", e.g. after tuning),
    and saving a new profile under an existing name replaces that one; both can be undone.
  - Button mapping (`0x9C [ab, a, c, 00]`): staged with Apply/Cancel, warns if
    no button shifts one way, and offers a factory layout.
  - Initial calibration (`0x95 01`/`02`), as a three-step guide: shift to gear 1
    and confirm the chain is on the smallest sprocket, step +/− (tap = one step,
    hold = two a second, like the official app) with a net counter and "Back to
    start", then a check. Steps are refused unless the derailleur reports gear 1.
    It also fixes a wrong gear count: "chain on a bigger sprocket but Eddy says
    gear 1" (step down until the chain drops), and "chain on the smallest sprocket
    but Eddy says a higher gear" (one step, then Eddy checks the count is back to 1
    and stops if it isn't). The Check step has an automatic check: Eddy shifts to
    gear 1, up to the top and back (`0x99`), and confirms each gear is reported (`0x98`,
    or `0x97` if no push came). It stops at the first shift that doesn't register or lands
    on the wrong count. It can't see the chain, so it asks you to confirm the chain ends on
    the smallest sprocket.
  - Measure the step size: a four-step guide. In gear 1, tap + and say which way the
    guide pulley moved (if toward the frame, Eddy steps back at once), then step toward
    the bigger sprockets until it lines up under sprocket 2 (capped at 300 steps). The
    count and the gear 1 → 2 gap in the table give units per step. Eddy then steps back
    the same number, runs the automatic check, and saves the result for this derailleur.
    Calibration then shows the net steps in units too. A lost reply blocks saving.
  - Riding mode Standard/Racing (`0x93` + `0x63`): Racing needs a confirmation
    and at least 30 % battery.
  - Both changes have an Undo snackbar.
- **Status, changes made elsewhere:** Eddy keeps a per-derailleur record of what it last saw
  (positions, buttons, mode), updated after its own writes too. On connect it compares;
  differences (from the official app, a reset, a mechanic) show as "Changed since you last
  connected" with "Put it back" (writes the old values back, with Undo; gear 1 is never
  touched, a different speed count goes through the cassette switch) or "Keep the new
  settings". A low-battery card appears when the derailleur is under 20 % or a shifter's
  coin cell under 2.7 V.
- **Device, position reports:** every `0x68` frame the derailleur pushes (gear and stored
  position, with the time), to learn when it sends them.
- **Device:** firmware versions, shifter addresses, backups with one-tap restore
  (and undo), export, raw config.
- **Demo mode:** a simulated GeX (`FakeEds`) that answers every command above.

## Safety

- `EdsLink` refuses any command outside `Commands.ALLOWED`: the read set plus
  exactly `0x91`, `0x92`, `0x93`, `0x63`, `0x9C`, `0x99`, and `0x95` only with
  payload `01`–`04` (`01`/`02` calibration steps, allowed only in gear 1; `03`/`04` trim,
  never in gear 1). Shifts, calibration steps and trims are never retried, so a lost
  reply can't turn into two moves.
- Blocked: `0x94`, `0x62`, `0xBA` factory reset, `0x90`, pairing, firmware
  upgrade and all front-derailleur commands. Tests check that each of these
  never reaches the device.
- Writes are validated before sending (gear range, neighbour order, battery for
  Racing). A cassette profile must rise strictly from gear 1, may go at most 150
  past the furthest position the derailleur has used this session (Tune can go
  further step by step), and is refused if the bike is in a gear the new
  cassette won't have. Each write's reply is checked, gear positions are read back, and the
  button echo must match what was sent.
- Every connection saves a backup of the full setup before anything can change.
- The flows mirror what the official app 2.0.13 sends. Position tuning has been used on
  a real GeX; trim, calibration, step-size measurement and cassette switching have so far
  only been exercised against the simulator, so try them in a stand first.

## Layout

```
protocol/   Pure Kotlin/JVM, no Android. Codec, frame reassembly, request/reply
            link with the allowlist, config parser, decoders, snapshot model,
            simulated device (FakeEds). Unit tests run on the JVM.
app/        Android app.
  core/     Everything Eddy does with a derailleur, without Android classes:
            Eddy (session lifecycle, wires the features), Core (shared state,
            session, write/shift/read helpers), one class per feature (Tuning,
            Settings, StandMode, Calibration, GuidedSweep, Cassettes, SetupWatch)
            and BackupStore. JVM tests in app/src/test drive them against FakeEds.
  ble/      BLE scanner and GATT transport.
  ui/       Compose screens. They call the feature objects directly
            (vm.tuning.nudge(…), vm.sweep.start(), …).
  EddyViewModel  The Android shell: scanning, connecting over BLE,
            SharedPreferences, file export.
  UiState   The state every screen renders.
```

`protocol` also holds `EdsWriter` for the settings writes.
`LinkTest.replaysRealCaptureByteForByte` replays a real GeX capture
(`protocol/src/test/resources/capture_known_good.txt`, with the MAC exchanges
removed). It only passes if the app sends exactly the frames the probe sent.

## Build

Requirements: JDK 17+ and the Android SDK (platform 35). With Homebrew:

```sh
brew install openjdk@21 && brew install --cask android-commandlinetools
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
export JAVA_HOME=$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home
echo "sdk.dir=$(brew --prefix)/share/android-commandlinetools" > local.properties
```

Then:

```sh
./gradlew :protocol:test        # protocol unit tests (JVM, no phone needed)
./gradlew :app:testDebugUnitTest # feature logic against the simulated GeX (JVM)
./gradlew assembleDebug         # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug          # install on a phone connected with USB debugging
```

Android Studio can also open the repository directly.

Needs Android 12 (API 31) or later. That keeps Bluetooth to the "Nearby devices"
permission, with no location permission.

## Using it at the bike

1. Close the Wheeltop app (only one app can be connected at a time).
2. Wake the derailleur: spin the crank or bounce the rear wheel. It sleeps
   after about 2 minutes and cannot be woken over Bluetooth.
3. Open Eddy and tap your bike. After the first connection it is remembered.
4. To tune: put the bike in a stand, open **Tune**, and turn the crank.
   - Nudge the gear you're in until the chain runs quietly. A position write
     (`0x92`) only takes effect on the next shift into the gear, so after each
     change Eddy shifts out of the gear and back in to move the derailleur there.
   - Shift with the levers or the app; the tuner follows your gear.

## Releasing

Releases are built by GitHub Actions (`.github/workflows/release.yml`). Push a tag:

```sh
git tag v0.2.0 && git push origin v0.2.0
```

The workflow runs the tests, builds the release APK with the version from the tag
(`versionCode` = major·10000 + minor·100 + patch), signs it, checks the signature and
publishes `eddy-0.2.0.apk` with a `SHA256SUMS` file and generated release notes.
Signing uses the repository secrets `EDDY_KEYSTORE_BASE64`, `EDDY_KEYSTORE_PASSWORD`,
`EDDY_KEY_ALIAS` and `EDDY_KEY_PASSWORD`. Every push and pull request runs the tests
and a debug build (`ci.yml`).

## Licence

GPL-3.0: see [LICENSE](LICENSE). Wheeltop and EDS are names of their respective owner,
used only to say which hardware Eddy works with.
