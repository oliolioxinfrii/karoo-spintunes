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

## Background phone music remote prototype

Install Karoo BLE Probe 0.11 and Phone Probe 0.7. Grant the phone app notification-listener access using **Grant media access**; this is the public Android mechanism for enumerating active media sessions. Notification contents are not read. Start YouTube Music playback, then return to the phone probe. Run the ADB provisioning script (one fresh shared key per attempt). Start **Start music display / artwork test** on the phone and **Music display (diagnostic)** then **Connect music display** on Karoo. The original key-possession test remains available in both apps.

After the existing mutual HMAC proof exchange, both sides derive direction-specific AES-128-GCM keys using HMAC-SHA256 over role-separated labels and the fresh nonces. Each direction has an implicit monotonically increasing record counter used as the 96-bit nonce. Commands are one encrypted byte (17 bytes including tag); replies are encrypted bounded JSON snapshots, framed with a two-byte length and read in at most 20-byte chunks. An invalid command, tag or frame is a terminal error on the client; commands are never retried automatically. The custom companion selects YouTube Music and is read-only: the phone ignores playback requests, advertises zero actions, and the Karoo sends only REFRESH. Metadata is not logged. Artwork is inventoried locally but not transmitted yet. The Karoo polls two seconds after each completed snapshot while its Activity is visible. Music mode has no fixed time limit. The phone owns GATT and media access in a user-started connectedDevice foreground service with a Stop action in the service notification (grant notification permission via the phone UI for drawer access). The Activity may be left or the phone locked; no wake lock, automatic restart, or battery exemption is used. Stop the phone service explicitly at the end of a ride/test. The key stays in memory for that service instance. The diagnostic remains limited to five minutes. Karoo disconnects on Activity stop or GATT failure; automatic reconnect and persistent pairing are not implemented. To reconnect after a failure, stop both sides, provision a fresh key and restart. Logs count every tenth completed snapshot without recording metadata.

This is an experimental record protocol using standard primitives, not an audited production security design. Provisioning remains debug-only and ephemeral; discovery may connect to an impersonator but does not send a media command until mutual proof succeeds. Length/timing and advertisement identity are visible; active relay and denial of service remain possible. Verify original Hammerhead connectivity separately. Do not grant notification access to unrelated apps. For background validation, confirm playback/metadata changes with the Pixel locked for at least ten minutes, including after the old five-minute limit, then verify both Stop actions release resources. This does not establish Doze endurance, reconnect behavior or cycling sensor coexistence.

## Display feasibility diagnostics

The standalone **Music field size test** graphical field (extension **Karoo Display Probe**) uses the pinned SDK 1.1.9. It is independent of BLE and does not start the companion or access Spotify. Add it through the ride profile page editor, using available half-width, full-width, tall and single-field page layouts. Save and view the page as well as previewing it. Logcat tag `KarooFieldProbe` reports grid spans, configured pixel dimensions, suggested text size, display density, header request, boundaries, alignment and preview flag. The fixed high-contrast field is a diagnostic, not a final theme or artwork layout. SDK dimensions are allocated, not measured painted bounds; record any clipping or margins and take screenshots if needed. Remove diagnostic fields from the profile when done.

For artwork availability, use the normal read-only music display session and headphones to change tracks, including while the phone is locked. Logcat tag `KarooArtworkProbe` reports a run-local track sequence number, lock/screen state, bitmap dimensions for ALBUM_ART, ART and DISPLAY_ICON, and URI schemes only. It compares a coarse bitmap pixel sample internally to detect some artwork changes even when dimensions are identical. No title, artist, album, media ID, URI contents, pixel hashes or images are logged or retained on disk. URI presence does not establish URI readability; sampled artwork equality is not proof of identical images. No URI is opened, no image is encoded or sent, and no transport parameters change. Test streamed tracks from different albums and downloaded music if available. Use the headphones to control playback; stop both tests explicitly at completion. Next phase depends on these measurements.

## Phone media service

Start music on the phone and tap **Test phone media service**, then **Choose bonded phone**. The list contains Android adapter bonds, not necessarily Hammerhead companion pairings. Select only your own phone. The probe discovers GMCS (0x1849), reads media characteristics and allows explicit play/pause writes when supported. Verify actual playback separately. Press Close connection to release the resource.

## Logs

```sh
adb logcat -d -s KarooBleProbe
```

The tests do not establish background reliability, permission to access GMCS, or coexistence with cycling sensors. Review logs before sharing.
