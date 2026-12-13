# Retained BLE diagnostics

These experiments preceded the read-only music display. They remain available for targeted development investigations, not daily operation. Stop the music sessions on both devices before running a diagnostic. Use the [local build and installation guide](../ble-probe/README.md) and explicit ADB device selectors for logs. The native controller investigation was discontinued after testing; no successful locked-screen control path is claimed. Do not treat these instructions as current music pairing instructions.

## Nordic UART advertising

On Karoo open **Preview & diagnostics → Open BLE diagnostics → Test Nordic UART advertising**. After resource acquisition the app registers a Nordic UART GATT service and attempts connectable legacy advertising. Scan from the phone for service UUID `6e400001-b5a3-f393-e0a9-e50e24dcca9e`. The advertisement omits the device name. A generic BLE scanner can verify radio visibility and connect. Incoming bytes are discarded. Do not grant Gadgetbridge notification access for this transport-only test. Press Stop or leave the activity to release the resource.

## Phone advertisement reception

In nRF Connect for Mobile, create a legacy advertisement containing the complete 128-bit service UUID `9b751b01-64e3-4ef4-9ce1-3ba88c65e721`. Put the UUID in advertising data, not solely in the scan response. Keep the phone near the Karoo. No GATT server or pairing is required.

On Karoo open **Preview & diagnostics → Open BLE diagnostics → Test phone BLE advertisement**, then **Start 60-second scan**. Grant coarse location permission, which Android 8.1 requires for BLE scan results. Location services must be enabled; the probe does not request geographic coordinates. Scanning is unfiltered so that counts of other received advertisements serve as a receiver control. Only the specified UUID is counted as a target; no unrelated device identities are logged. Each five-second interval reports the total and target counts. Start and stop the phone advertisement during the scan to distinguish it from unrelated traffic. The scan stops and releases Bluetooth after 60 seconds, on Stop, or when leaving the activity.

A target match establishes advertisement reception, not a GATT connection. With a single connectable target detected, press **Connect and read media title** before the scan ends. Keep the phone advertising, and start music on the phone before the test. The probe stops scanning while retaining the Bluetooth resource, connects directly to the observed device, discovers GATT services, and attempts a single read of the GMCS Track Title characteristic (0x2b97) if available. It does not call createBond or send any media-control commands. The platform may prompt for authorization or pairing; record any prompt and do not remove existing pairings. Each stage has a bounded timeout. The test closes the GATT client and releases Bluetooth at completion, on failure, on Stop, or when leaving the activity. Successful discovery does not imply media authorization; an empty title does not demonstrate active media metadata. No target matches with other results is a different outcome from no scan results at all. A scan error or missing permission is not a negative radio result.

## Custom companion key-possession test

Build both debug APKs: `./gradlew -p ble-probe assembleDebug && ./gradlew -p phone-probe assembleDebug`. Install only the phone APK on the Pixel, and the BLE probe on Karoo. Stop nRF Connect advertising.

With both devices connected to Windows ADB from WSL, run:

```sh
bash ble-probe/provision-test-key.sh
```

The script uses Python 3's standard-library CSPRNG to generate a fresh 128-bit key, then transfers it over the authorized ADB connections to each debug application's private files directory using `run-as`. The key is not printed, supplied as a command-line argument, or committed. Each app consumes and removes its own file when starting the test. Reprovision before each new test. The script assumes exactly one USB Karoo and one physical Pixel 10a, and selects the first connected Pixel ADB transport. If a device rejects `run-as`, stop and inspect the error rather than using root or changing device security.

Open **Karoo Music** on the phone, grant Nearby devices permission if necessary, expand **Advanced diagnostics**, and tap **Start ADB-provisioned test**. The phone's foreground service stops after five minutes or when stopped explicitly. On Karoo open **Preview & diagnostics → Open BLE diagnostics → Test custom companion**, then **Start ADB-provisioned test**. The probe attempts one connection immediately upon the first connectable matching advertisement; authentication, not the Bluetooth address, tests peer key possession. Failure is terminal for that attempt. No user must race the changing address. Other scan modes retain their existing manual selection logic. The phone claims the diagnostic peer only when its authentication characteristic is read; it does not cancel other GATT clients' connections.

The apps exchange fresh 16-byte nonces and role-separated HMAC-SHA256 proofs truncated to 16 bytes. Both endpoints must accept the appropriate proof. All characteristic values fit the default ATT MTU. For a negative control, stop both tests and run `bash ble-probe/provision-test-key.sh --wrong-key`; the apps receive different keys and authentication must fail.

This is a development diagnostic, not a production security protocol. The ADB provisioning path is accepted only by debuggable applications. Keys may remain in private storage until consumed if the test never starts. It provides no confidentiality, channel binding, authenticated encryption of subsequent data, or protection against active relays; it carries no media metadata or commands. No notification access is requested. Logs: `adb.exe logcat -d -s KarooPhoneProbe` on the phone and `adb.exe logcat -d -s KarooBleProbe` on the Karoo. Verify original Hammerhead companion functionality separately.


## Phone media service

Start music on the phone and on Karoo open **Preview & diagnostics → Open BLE diagnostics → Test phone media service**, then **Choose bonded phone**. The list contains Android adapter bonds, not necessarily Hammerhead companion pairings. Select only your own phone. The probe discovers GMCS (0x1849), reads media characteristics and allows explicit play/pause writes when supported. Verify actual playback separately. Press Close connection to release the resource.

## Logs

```sh
adb.exe logcat -d -s KarooBleProbe
```

The tests do not establish background reliability, permission to access GMCS, or coexistence with cycling sensors. Review logs before sharing.
