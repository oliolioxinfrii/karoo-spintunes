# Karoo BLE Probe

Standalone diagnostic for the Karoo 2 (Android 8.1). It registers a Nordic UART GATT service and attempts connectable legacy BLE advertising. It does not implement a media controller, execute received data, store payloads, change the Bluetooth name, or require any Spotify/Hammerhead credentials. The probe is active only while its activity is visible. Incoming bytes are discarded. Do not grant Gadgetbridge access to personal notifications for this transport-only test.

## Build

From the repository root with JDK 17, Android SDK platform 35, and the Gradle wrapper:

```sh
./gradlew -p ble-probe assembleDebug
```

APK: `ble-probe/build/outputs/apk/debug/ble-probe-debug.apk`.

## Test

Install the debug APK on the Karoo using ADB. Open Karoo BLE Probe, enable Bluetooth in system settings if needed, then tap Start BLE probe. Record all displayed results. If advertising starts, scan from the Android phone for the Nordic UART service UUID `6e400001-b5a3-f393-e0a9-e50e24dcca9e`. The advertisement does not include a device name. A generic BLE scanner can verify the UUID and connect if Gadgetbridge discovery does not identify it. A successful advertiser callback alone does not establish radio visibility. Press Stop or leave the activity to terminate the test.

ADB diagnostics:

```sh
adb logcat -d -s KarooBleProbe
```

This test does not establish Gadgetbridge pairing, music control, security, or background reliability.
