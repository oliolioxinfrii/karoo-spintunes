# Local development and testing

Current build: Karoo 0.21 / phone 0.17. Branch: `experiment/gadgetbridge-ble-probe`. For first-time pairing and daily usage, see the [main README](../README.md). Historical BLE probes are documented separately in [diagnostics](../docs/diagnostics.md).

## Environment

Use Ubuntu WSL Bash on the development PC. Builds run in WSL with JDK 17, Android SDK platform 35 and the root Gradle wrapper (Gradle 8.7, Android Gradle Plugin 8.5.2). Device installation and logs use **Windows ADB** (`adb.exe`), not the Linux ADB daemon. The two probe directories are separate Gradle projects; use `-p` as shown below.

Set `ANDROID_HOME` to the installed WSL SDK and ensure Windows platform-tools is on PATH. Alternatively use a private `local.properties` with `sdk.dir` for each project. The Karoo module uses karoo-ext 1.1.9 from Maven local or GitHub Packages. If the latter requires authentication, set `GPR_USER` and `GPR_KEY` (a token with read:packages), or `gpr.user` and `gpr.key` in private Gradle user properties. Do not commit credentials.

```bash
cd ~/karoo-spintunes
git status -sb
git branch --show-current
git log -1 --oneline
# After verifying the current branch and worktree:
git pull --ff-only

export ANDROID_HOME="$HOME/android-sdk"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:/mnt/c/Android/platform-tools:$PATH"
java -version
adb.exe version
```

If package authentication is needed, use a silent prompt instead of placing a token in shell history:

```bash
export GPR_USER="YOUR_GITHUB_USERNAME"
read -rsp "GitHub package token: " GPR_KEY; export GPR_KEY; echo
```

## Build

```bash
bash ./gradlew -p ble-probe assembleDebug &&
bash ./gradlew -p phone-probe assembleDebug
```

| Project | APK |
| --- | --- |
| Karoo | `ble-probe/build/outputs/apk/debug/ble-probe-debug.apk` |
| Phone | `phone-probe/build/outputs/apk/debug/phone-probe-debug.apk` |

Require successful builds before installation. Record the commit and APK versions when testing. Do not invoke the root Spotify build. The inherited upstream workflows in `.github/workflows/` are not part of the local workflow; they target upstream builds/releases and issue comments. Do not invoke them or create release tags for this experiment.

## Connect devices

Connect the Karoo over USB with debugging enabled. For each phone, enable Developer options and Wireless debugging, select **Pair device with pairing code**, then use the address and pairing port displayed:

```bash
adb.exe pair IP_ADDRESS:PAIRING_PORT
# Enter the six-digit code when prompted.
adb.exe connect IP_ADDRESS:CONNECTION_PORT
adb.exe devices -l
```

The pairing and connection ports differ. Set the transport identifiers from the actual device list; the two phones may change address or port across Wi-Fi sessions.

```bash
KAROO="YOUR_KAROO_USB_SERIAL"
PHONE=$(adb.exe devices -l | awk '/model:Pixel_10a/ && $2=="device" {print $1; exit}')
MP3="YOUR_MOTO_CONNECTION_ADDRESS:PORT"
adb.exe -s "$KAROO" shell getprop ro.product.model
adb.exe -s "$PHONE" shell getprop ro.product.model
adb.exe -s "$MP3" shell getprop ro.product.model
```

If the Karoo is the only USB debugging device, `adb.exe -d` can be used in place of `adb.exe -s "$KAROO"`. Do not use `-e` when multiple wireless transports are present. ADB pairing is separate from music pairing.

## Install and launch

From the repository root, with the variables set and devices verified:

```bash
adb.exe -s "$KAROO" install -r "$(wslpath -w "$PWD/ble-probe/build/outputs/apk/debug/ble-probe-debug.apk")"
adb.exe -s "$PHONE" install -r "$(wslpath -w "$PWD/phone-probe/build/outputs/apk/debug/phone-probe-debug.apk")"
adb.exe -s "$MP3" install -r "$(wslpath -w "$PWD/phone-probe/build/outputs/apk/debug/phone-probe-debug.apk")"
```

Install only the modules changed by a commit; phone-only fixes do not require reinstalling the Karoo. `-r` preserves app data if signing keys match. Do not uninstall to resolve a connection problem: uninstalling deletes saved credentials.

```bash
adb.exe -s "$KAROO" shell dumpsys package io.karoomedia.bleprobe | grep versionName
adb.exe -s "$PHONE" shell dumpsys package io.karoomedia.phoneprobe | grep versionName
adb.exe -s "$MP3" shell dumpsys package io.karoomedia.phoneprobe | grep versionName

adb.exe -s "$KAROO" shell am start -n io.karoomedia.bleprobe/.MusicDisplayActivity
adb.exe -s "$PHONE" shell am start -n io.karoomedia.phoneprobe/.PhoneProbeActivity
adb.exe -s "$MP3" shell am start -n io.karoomedia.phoneprobe/.PhoneProbeActivity
```

The launcher now opens the music settings directly; `ProbeActivity` is an internal diagnostic activity.

## Host regression tests

The shared pure-Java tests can run without Android, Gradle, devices or GitHub Actions. Run from the repository root with JDK 17:

```bash
(
  set -e
  T=$(mktemp -d)
  trap 'rm -rf "$T"' EXIT
  SRC=probe-shared/src/main/java/io/karoomedia/protocol
  javac -d "$T" \
    "$SRC"/{ProbeAuth,MediaChannel,ArtworkWire,ChangeSignal,PairingCode,RetryBackoff,RideWindow,DoubleTap}.java \
    probe-shared/tests/*.java
  for test in probe-shared/tests/*Test.java; do
    java -cp "$T" "$(basename "$test" .java)"
  done
)
```

Require every test to pass. These tests cover protocol primitives, pairing-code parsing, retries, elapsed-time windows and double-tap timing; they do not exercise the Android lifecycle, KeyStore, BLE radio or Hammerhead widget host. Record actual test results rather than assuming success from source inspection.

## Hardware regression checklist

- Launch both apps; verify version, status bar visibility and pairing persistence.
- Verify a dormant live field never starts the Karoo Bluetooth lease or scan. Confirm the phone remains inactive until explicitly started, including after reboot.
- Test phone app start/stop, Quick Settings tap and long-press, searching/connected/off state, and locked-screen operation.
- Tap inactive field to connect; verify active single tap does nothing and active double tap disconnects without an overlay. Test settings Connect/Disconnect independently.
- Test music metadata, cover changes, preview/full artwork, cached album reuse, pause/seek/skip using headphones, progress and no-media state. Inspect field sizes and light/dark themes.
- Verify reconnection after temporary loss, disconnected timeouts on both devices, explicit stop, and retention of pairing. Test deletion confirmation and cancellation; avoid deleting the shared credential unnecessarily.
- Switch between Pixel and MP3 with only one phone active. Check ordinary Hammerhead companion functionality and no audible interruption.
- Measure battery consumption and long-duration reliability separately. A short successful ride or connection does not establish endurance or a quantified battery saving.

## Logs and troubleshooting

Capture logs in separate WSL terminals while reproducing the issue (redefine device variables in each terminal):

```bash
adb.exe -s "$KAROO" logcat -T 1 -v time -s KarooMusicDisplay KarooFieldProbe KarooBleProbe | tee ~/karoo-stream-test.txt
```

```bash
adb.exe -s "$PHONE" logcat -T 1 -v time -s KarooPhoneProbe KarooArtworkProbe AudioSvc | tee ~/phone-stream-test.txt
# Substitute "$MP3" when testing the Moto.
```

If a phone fails to open, reproduce with `adb.exe -s "$MP3" shell am start -W -n io.karoomedia.phoneprobe/.PhoneProbeActivity` and read `adb.exe -s "$MP3" logcat -d -b crash`. The Android 14 startup crash in version 0.15 was fixed in 0.16 by applying system bar appearance after view attachment. Inspect the actual stack trace for any new crash.

If ADB reports no devices, check `adb.exe devices -l`, cable/USB detection in Windows Device Manager, and debugging authorization. Restarting the ADB server may disconnect wireless transports; reconnect each phone using its current connection port. No rebuild is needed after an ADB transport failure if the APK already built successfully.

If BLE does not connect, check the selected phone is active, Karoo search was started explicitly, required permissions/location settings, and saved pairing. Distinguish advertisement discovery, GATT connection, authentication and media decoding failures using logs. Do not reset Hammerhead pairings, root devices, or silently bypass authentication. Review logs for private information before sharing.
