<p align="center">
  <img src="docs/images/logo.svg" width="112" alt="Eddy logo">
</p>

<h1 align="center">Eddy</h1>

<p align="center">
  An open-source Android app for setting up and tuning the<br>
  <strong>Wheeltop EDS GeX</strong> electronic rear derailleur.
</p>

<p align="center">
  <a href="https://github.com/dwzg/eddy/releases/latest"><img src="https://img.shields.io/github/v/release/dwzg/eddy?label=download&color=3d5a98" alt="Latest release"></a>
  <a href="https://github.com/dwzg/eddy/actions/workflows/ci.yml"><img src="https://github.com/dwzg/eddy/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/dwzg/eddy?color=555" alt="Licence: GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-3ddc84" alt="Android 12 or later">
</p>

<p align="center">
  <img src="docs/images/status.png" width="200" alt="Status: current gear on a cassette graphic, faults and batteries">&nbsp;
  <img src="docs/images/tune.png" width="200" alt="Tune: the gear you're in, its position and ±1/±10 buttons">&nbsp;
  <img src="docs/images/sweep.png" width="200" alt="Check all gears: Eddy shifts through every gear and asks how it sounds">
</p>

Put the bike in a stand, turn the crank and tune each gear until the chain runs quietly.
Eddy follows the gear you're in, shifts for you, and remembers where you started, so
every change can be undone.

> [!NOTE]
> Eddy is an independent project, **not affiliated with or endorsed by Wheeltop**. It
> talks to the derailleur over Bluetooth with the same commands as the official app,
> worked out for interoperability with hardware we own. Use it at your own risk, and make
> your first changes with the bike in a stand. For firmware updates, use the official
> Wheeltop app.

## Features

- **Tune by ear.** Nudge the gear you're in by ±1 or ±10, or tell Eddy what you hear
  ("ticks", "rattles", "runs quietly") and it picks the direction and step size. The
  phone's volume buttons nudge too.
- **Check all gears.** Eddy shifts up through the cassette and back down, stopping at each
  gear to ask how it sounds, then lists every change with Undo.
- **Predict the rest.** Tune three gears spread across the cassette and Eddy proposes the
  others from the pattern.
- **Initial calibration**, as a guided three-step flow that only steps in gear 1, with a
  recovery path for a gear count that's off and an automatic shift check afterwards.
- **Cassette profiles.** Save the cassette on the bike, set one up for another wheel
  (3 to 14 speeds) and switch between them.
- **Buttons and riding mode.** Remap the lever buttons, switch between Standard and
  Racing.
- **Backups.** Every connection saves the full setup before anything can change, and
  Eddy notices when something else (the official app, a reset, a mechanic) changed the
  derailleur since you last connected.
- **Demo mode.** A simulated GeX, so you can try everything without the bike.

<p align="center">
  <img src="docs/images/calibration.png" width="200" alt="Initial calibration: a guided flow that starts in gear 1">&nbsp;
  <img src="docs/images/profiles.png" width="200" alt="Cassette profiles: save, update and switch cassettes">&nbsp;
  <img src="docs/images/setup.png" width="200" alt="Setup: cassette, button mapping and riding mode">
</p>

The full list, with the Bluetooth commands behind each feature, is in
[docs/features.md](docs/features.md).

## Install

1. Download `eddy-<version>.apk` from the [latest release](https://github.com/dwzg/eddy/releases/latest)
   on your phone and open it. Android asks once to allow installs from your browser or
   file manager.
2. Close the Wheeltop app: only one app can be connected at a time.
3. Wake the derailleur by spinning the crank, open Eddy and tap your bike. No pairing
   needed; Eddy remembers it for next time.

Needs Android 12 or later. Updates from the releases page install over the top.

## Safe by design

- Eddy only sends the commands it needs. Everything else, including factory reset and
  firmware updates, is refused before it reaches the derailleur, and tests check that.
- Only the EDS GeX can be changed. Every connection starts read-only, and writes are
  unlocked only when the derailleur's own configuration names a GeX with no front
  derailleur. Other Wheeltop models (TX, TXR, TXTT, OX, OX2) can be read and backed up,
  but Eddy won't change them.
- Gear 1 is never written: it's the calibration anchor. Calibration steps are only sent
  when the derailleur reports gear 1.
- Shifts and calibration steps are never retried, so a lost reply can't move the
  derailleur twice.
- Every write is checked: replies, a read-back of the positions, and gears can't cross
  their neighbours.

Position tuning has been used on a real GeX. Trim, calibration, step-size measurement and
cassette switching have so far only run against the simulator, so try those in a stand
first. Reports from your bike are welcome in the issues.

## How it works

The derailleur speaks a small binary protocol over Bluetooth Low Energy (Nordic UART):
XOR-obfuscated frames with a CRC, a password handshake, one position value per gear, and
pushes when you shift. [docs/protocol.md](docs/protocol.md) documents everything we know:
frames, commands, the config block, how the settings flows work and what's still open.

## Build

Requirements: JDK 17 or later and the Android SDK (platform 35). With Homebrew:

```sh
brew install openjdk@21 && brew install --cask android-commandlinetools
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
export JAVA_HOME=$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home
echo "sdk.dir=$(brew --prefix)/share/android-commandlinetools" > local.properties
```

Then:

```sh
./gradlew :protocol:test :app:testDebugUnitTest   # tests, on the JVM (no phone needed)
./gradlew assembleDebug                           # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug                            # install on a phone with USB debugging
```

Or open the repository in Android Studio. The code layout is described in
[docs/features.md](docs/features.md#code-layout).

## Releasing

Releases are built by GitHub Actions. Push a tag:

```sh
git tag v0.2.0 && git push origin v0.2.0
```

[`release.yml`](.github/workflows/release.yml) runs the tests, builds the APK with the
version from the tag (`versionCode` = major·10000 + minor·100 + patch), signs it, checks
the signature and publishes `eddy-0.2.0.apk` with a `SHA256SUMS` file and generated
release notes. Signing uses the repository secrets `EDDY_KEYSTORE_BASE64`,
`EDDY_KEYSTORE_PASSWORD`, `EDDY_KEY_ALIAS` and `EDDY_KEY_PASSWORD`. Every push and pull
request runs the tests and a debug build ([`ci.yml`](.github/workflows/ci.yml)).

## Licence

[GPL-3.0](LICENSE). Wheeltop and EDS are names of their owner, used only to say which
hardware Eddy works with.
