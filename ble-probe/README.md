# Karoo BLE Probe

Foreground diagnostic for Karoo 2 (Android 8.1). The tests acquire a Bluetooth resource through KarooSystemService, wait for the Android adapter to turn on, and release the resource on stop. A request acknowledgement does not establish that Bluetooth is enabled.

## Local build

Use JDK 17, SDK platform 35, and the root Gradle wrapper. The probe uses karoo-ext 1.1.9, matching the extension. If not already published to Maven local, the SDK is fetched from GitHub Packages. Set GPR_USER and GPR_KEY (a personal access token with read:packages) in your shell, or gpr.user and gpr.key in your private Gradle user properties. Never commit credentials.

```sh
./gradlew -p ble-probe assembleDebug
```

APK: `ble-probe/build/outputs/apk/debug/ble-probe-debug.apk`.

## Nordic UART advertising

Tap **Test Nordic UART advertising**. After resource acquisition the app registers a Nordic UART GATT service and attempts connectable legacy advertising. Scan from the phone for service UUID `6e400001-b5a3-f393-e0a9-e50e24dcca9e`. The advertisement omits the device name. A generic BLE scanner can verify radio visibility and connect. Incoming bytes are discarded. Do not grant Gadgetbridge notification access for this transport-only test. Press Stop or leave the activity to release the resource.

## Phone advertisement reception

In nRF Connect for Mobile, create a legacy advertisement containing the complete 128-bit service UUID `9b751b01-64e3-4ef4-9ce1-3ba88c65e721`. Put the UUID in advertising data, not solely in the scan response. Keep the phone near the Karoo. No GATT server or pairing is required.

Tap **Test phone BLE advertisement**, then **Start 60-second scan**. Grant coarse location permission, which Android 8.1 requires for BLE scan results. Location services must be enabled; the probe does not request geographic coordinates. Scanning is unfiltered so that counts of other received advertisements serve as a receiver control. Only the specified UUID is counted as a target; no unrelated device identities are logged. Each five-second interval reports the total and target counts. Start and stop the phone advertisement during the scan to distinguish it from unrelated traffic. The scan stops and releases Bluetooth after 60 seconds, on Stop, or when leaving the activity.

A target match establishes advertisement reception, not a GATT connection. With a single connectable target detected, press **Connect and read media title** before the scan ends. Keep the phone advertising, and start music on the phone before the test. The probe stops scanning while retaining the Bluetooth resource, connects directly to the observed device, discovers GATT services, and attempts a single read of the GMCS Track Title characteristic (0x2b97) if available. It does not call createBond or send any media-control commands. The platform may prompt for authorization or pairing; record any prompt and do not remove existing pairings. Each stage has a bounded timeout. The test closes the GATT client and releases Bluetooth at completion, on failure, on Stop, or when leaving the activity. Successful discovery does not imply media authorization; an empty title does not demonstrate active media metadata. No target matches with other results is a different outcome from no scan results at all. A scan error or missing permission is not a negative radio result.

## Phone media service

Start music on the phone and tap **Test phone media service**, then **Choose bonded phone**. The list contains Android adapter bonds, not necessarily Hammerhead companion pairings. Select only your own phone. The probe discovers GMCS (0x1849), reads media characteristics and allows explicit play/pause writes when supported. Verify actual playback separately. Press Close connection to release the resource.

## Logs

```sh
adb logcat -d -s KarooBleProbe
```

The tests do not establish background reliability, permission to access GMCS, or coexistence with cycling sensors. Review logs before sharing.
