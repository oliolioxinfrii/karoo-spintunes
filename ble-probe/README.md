# Karoo BLE Probe

Foreground diagnostic for Karoo 2 (Android 8.1). The two tests acquire a Bluetooth resource through KarooSystemService, wait for the Android adapter to turn on, and release the resource on stop. A request acknowledgement does not establish that Bluetooth is enabled.

## Local build

Use JDK 17, SDK platform 35, and the root Gradle wrapper. The probe uses karoo-ext 1.1.9, matching the extension. If not already published to Maven local, the SDK is fetched from GitHub Packages. Set GPR_USER and GPR_KEY (a personal access token with read:packages) in your shell, or gpr.user and gpr.key in your private Gradle user properties. Never commit credentials.

```sh
./gradlew -p ble-probe assembleDebug
```

APK: `ble-probe/build/outputs/apk/debug/ble-probe-debug.apk`.

## Nordic UART advertising

Tap **Test Nordic UART advertising**. After resource acquisition the app registers a Nordic UART GATT service and attempts connectable legacy advertising. Scan from the phone for service UUID `6e400001-b5a3-f393-e0a9-e50e24dcca9e`. The advertisement omits the device name. A generic BLE scanner can verify radio visibility and connect. Incoming bytes are discarded. Do not grant Gadgetbridge notification access for this transport-only test. Press Stop or leave the activity to release the resource.

## Phone media service

Start music on the phone and tap **Test phone media service**, then **Choose bonded phone**. The list contains Android adapter bonds, not necessarily Hammerhead companion pairings. Select only your own phone. The probe discovers GMCS (0x1849), reads media characteristics and allows explicit play/pause writes when supported. Verify actual playback separately. Press Close connection to release the resource.

## Logs

```sh
adb logcat -d -s KarooBleProbe
```

The tests do not establish background reliability, permission to access GMCS, or coexistence with cycling sensors. Review logs before sharing.
