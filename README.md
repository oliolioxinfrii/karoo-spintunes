# Karoo Music

A read-only music display for Hammerhead Karoo 2, with a companion application for Android phones. Display the current track, artist, album artwork and playback progress on a ride page. Music plays on the phone; control playback with the phone or headphones.

This branch (`experiment/gadgetbridge-ble-probe`) is a fork of [Karoo Spintunes](https://github.com/timklge/karoo-spintunes), but the music display does not use Spotify Connect, a Spotify account, the Spotify Web API, or the Hammerhead companion connection. The original Spotify extension remains in `app/` and is not part of this build. See the [original upstream README](docs/upstream-spintunes.md) for context.

## Compatibility and status

| Component | Current version | Platform |
| --- | --- | --- |
| Karoo Music display | 0.21 | Karoo 2, Android 8.1 (API 27) |
| Karoo Music companion | 0.17 | Android 12 or newer (minSdk 31) |

Development hardware: Karoo 2, Google Pixel 10a and Motorola moto g 5G (2023, Android 14). Local installation, QR pairing, music display, and manual connection controls have been exercised on the development devices; the developer reports that the current workflow works, including the double-tap change. This is an experimental build, not a general compatibility or endurance certification. Other music players must expose standard Android media sessions. Karoo 3 and other Android models have not been qualified by this project.

The display transports metadata and artwork over Bluetooth Low Energy (BLE), not audio. It works without requiring a network connection between the devices; the music player may have its own streaming or download requirements.

## Install

Build both debug APKs locally using JDK 17, Android SDK platform 35 and the repository's Gradle wrapper. See [local development and installation](ble-probe/README.md) for the WSL / Windows ADB commands and SDK/package credentials. Use the two probe APKs, not the upstream Spotify APK or upstream release downloads. Install updates over the existing applications to retain saved pairing.

## First-time setup

1. Open **Karoo Music** on the Karoo. Select **Pair phone** and generate the QR code. If already paired, disconnect first and select **Show pairing QR code** instead.
2. Open Karoo Music on the Android phone. Select **Pair with Karoo → Scan QR code**, grant camera access and confirm saving the credential. Keep the code private. Manual entry is available if needed.
3. Grant media (notification listener) access and Nearby devices access on the phone. Allow ride notifications to expose the foreground service's Stop action. On the Karoo, allow location permission and enable location services when requested for Android 8.1 BLE scanning.
4. Add **Music display** from **Karoo Music Display** to a Karoo ride profile. Choose a square, compact, medium, half-page or full-page field. Select the light/dark ride theme in Karoo Music settings.
5. Optionally edit Android Quick Settings and add the **Karoo Music** tile. Tap it to start or stop the phone service; long-press to open settings.

## Daily use

- Start **Karoo Music** on the phone (app button or Quick Settings tile).
- Tap the inactive Karoo music field once, or press **Connect** in Karoo Music settings. Start music on the phone. The Karoo shows the current media session; audio stays on the phone/headphones.
- While searching or connected, double-tap the same ride field within 500 ms to stop, or use **Disconnect** in settings. Single taps on an active field do nothing.
- Stop the phone service using its tile, app or foreground notification. Disconnecting does not delete pairing.

Closing the phone app or locking the screen does not itself stop a running ride session. Opening a ride field, launching settings, or rebooting does not activate Bluetooth in Karoo Music.

### Switching phones

Display the same saved QR code on the Karoo and scan it on the second phone. Stop the first phone's ride connection before starting the other. The Karoo can use the existing connection or reconnect after a transient disconnect; for a deliberate switch, disconnect on the Karoo and tap to connect again after activating the desired phone.

There is one shared credential, not a list of independently named or revocable devices. Only one phone should advertise at a time. **Delete pairing** asks for confirmation and removes the credential on that device; deleting on the Karoo invalidates its pairing with both phones. To replace a shared credential, delete on all participating devices, generate a new code and scan it again. Ordinary Hammerhead Bluetooth pairing is unaffected.

## Battery management

| | Karoo | Phone |
| --- | --- | --- |
| Inactive | No scan or Bluetooth lease; dormant field redraws on state/theme changes | No companion advertising or scanning |
| Searching | Bounded BLE scan attempts with retry backoff | Low-power BLE advertising |
| Connected | Local progress interpolation; event-driven metadata/artwork | Advertising stops after first valid authenticated media request |
| No connection | Stops after 10 min | Configurable 5/10/15/30 min (default 10) |
| Absolute session limit | 12 h | Configurable 6/12/24 h (default 12) |

The timers also apply to reconnection, and failed attempts do not extend the disconnected window. The Karoo session can remain active when changing ride pages. If the Karoo disconnects, the phone may continue advertising until its timeout or manual stop. Neither service automatically restarts after reboot or process death. Android deep idle can delay timeout execution; these are not exact-alarm guarantees. Incremental battery consumption has not been quantified.

## Development and limitations

- [Local builds, ADB, tests and troubleshooting](ble-probe/README.md)
- [BLE protocol, lifecycle and security](docs/architecture.md)
- [Retained historical diagnostics](docs/diagnostics.md)

The applications use saved app-private credentials and an experimental authenticated encrypted BLE protocol. It is not independently security-audited. No playback commands, audio streaming or native media-control emulation are part of normal music display operation. The original diagnostic activities are still present under advanced settings; they are not required for riding.

All builds and device testing are local. GitHub is used for source control, not for generating APKs or publishing releases for this branch.

## Credits and license

Forked from [timklge/karoo-spintunes](https://github.com/timklge/karoo-spintunes). Uses [karoo-ext](https://github.com/hammerheadnav/karoo-ext), [ZXing](https://github.com/zxing/zxing) and [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded). Original upstream icon attribution is in [icon_credits.txt](icon_credits.txt). See [LICENSE](LICENSE).
