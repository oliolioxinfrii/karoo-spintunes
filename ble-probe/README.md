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

## Custom companion key-possession test

Build both debug APKs: `./gradlew -p ble-probe assembleDebug && ./gradlew -p phone-probe assembleDebug`. Install only the phone APK on the Pixel, and the BLE probe on Karoo. Stop nRF Connect advertising.

With both devices connected to Windows ADB from WSL, run:

```sh
bash ble-probe/provision-test-key.sh
```

The script uses Python 3's standard-library CSPRNG to generate a fresh 128-bit key, then transfers it over the authorized ADB connections to each debug application's private files directory using `run-as`. The key is not printed, supplied as a command-line argument, or committed. Each app consumes and removes its own file when starting the test. Reprovision before each new test. The script assumes exactly one USB Karoo and one physical Pixel 10a, and selects the first connected Pixel ADB transport. If a device rejects `run-as`, stop and inspect the error rather than using root or changing device security.

Open **Karoo Phone Probe**, grant Nearby devices permission if necessary, and tap **Start ADB-provisioned test**. The phone's foreground service stops after five minutes or when stopped explicitly. On Karoo open **Test custom companion**, then **Start ADB-provisioned test**. The probe attempts one connection immediately upon the first connectable matching advertisement; authentication, not the Bluetooth address, tests peer key possession. Failure is terminal for that attempt. No user must race the changing address. Other scan modes retain their existing manual selection logic. The phone claims the diagnostic peer only when its authentication characteristic is read; it does not cancel other GATT clients' connections.

The apps exchange fresh 16-byte nonces and role-separated HMAC-SHA256 proofs truncated to 16 bytes. Both endpoints must accept the appropriate proof. All characteristic values fit the default ATT MTU. For a negative control, stop both tests and run `bash ble-probe/provision-test-key.sh --wrong-key`; the apps receive different keys and authentication must fail.

This is a development diagnostic, not a production security protocol. The ADB provisioning path is accepted only by debuggable applications. Keys may remain in private storage until consumed if the test never starts. It provides no confidentiality, channel binding, authenticated encryption of subsequent data, or protection against active relays; it carries no media metadata or commands. No notification access is requested. Logs: `adb logcat -d -s KarooPhoneProbe` on the phone and `adb logcat -d -s KarooBleProbe` on the Karoo. Verify original Hammerhead companion functionality separately.

## Live read-only music display prototype

Install Karoo Probe 0.13 and Pixel Probe 0.9. Build both locally, stop old sessions, provision one fresh key using `bash ble-probe/provision-test-key.sh`. Grant the phone app notification-listener and nearby-device access. Start YouTube Music, then **Start music display** on the phone. Open **Music display (live prototype)** on Karoo, then **Connect music display**. Grant location if prompted and press Connect again.

The Karoo foreground service owns the Bluetooth lease and authenticated GATT session while the activity is hidden. The standalone native preview offers the five HTML study 02 reference sizes; choose the ride theme manually in this test. The same renderer is registered as **Music display** under **Karoo Music Display** in the profile editor. Add it to available small, wide, half-page and full-page configurations. Remove old Music field size test fields. Editing previews display synthetic sample data; saved ride fields show live data or disconnected state. If the field is absent, record this separately; test the live standalone preview to isolate SDK registration. Neither path uses a WebView or Spotify.

V3 data characteristic uses the existing authenticated record layer, a 247-byte MTU request after proof, and a notification subscription (CCCD) restricted to the authenticated peer. Each response is framed as before (maximum 4096-byte plaintext), but the server sends chunks through notifications, waiting for onNotificationSent before sending the next. A new request may queue its record only once the preceding record's final chunk is accepted. The client waits for both write acknowledgement and complete authenticated response. No speculative fallback or retransmission. Image blocks remain at most 3072 bytes; metadata refresh is interleaved between thumbnail and image blocks. New image identity invalidates partial data and the previous cover. JPEGs preserve original proportions, up to 480px longest edge with no further resolution reduction; the preferred 32 KiB budget is retained, with a hard 64 KiB ceiling for complex artwork. A separate up-to-96px JPEG (max 3 KiB) is displayed before the full image unless the full image is already smaller. Both images have SHA-256 descriptors, checked before decode, and dimensions are bounded. An 8 MiB decoded-bitmap LRU cache keyed by full JPEG digest avoids retransferring recently seen covers. Cache is RAM-only and cleared when the session stops. No URI fetches, artwork files, control commands, automatic reconnect or permanent pairing. If either session fails, stop both and provision a fresh key. This remains an experimental, unaudited record protocol. Compare logged preview/full timings with 0.12/0.8 baseline; return to a previous album within the same session and check for a cache hit.

Logs: Karoo `KarooMusicDisplay KarooFieldProbe KarooBleProbe`; phone `KarooPhoneProbe KarooArtworkProbe AudioSvc`. Check first image decode time, metadata while locked, change to different albums using headphones, landscape artwork, and leaving the standalone activity for a saved ride page. Verify no audible interruption. Stop connection on Karoo and Stop on phone; confirm Bluetooth lease released. Do not alter Hammerhead pairing. Test automatic reconnect and endurance separately.

## Phone media service

Start music on the phone and tap **Test phone media service**, then **Choose bonded phone**. The list contains Android adapter bonds, not necessarily Hammerhead companion pairings. Select only your own phone. The probe discovers GMCS (0x1849), reads media characteristics and allows explicit play/pause writes when supported. Verify actual playback separately. Press Close connection to release the resource.

## Logs

```sh
adb logcat -d -s KarooBleProbe
```

The tests do not establish background reliability, permission to access GMCS, or coexistence with cycling sensors. Review logs before sharing.
