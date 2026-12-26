# Kastaem Stock

The storeroom app. Staff with "Manage stock" sign in on a handheld scanner (Zebra, Honeywell,
Sunmi, Urovo, Newland and the like) or a phone, pick the branch the device is in, and:

- **Look up**: scan or type, and see the price, the codes, and the stock in every branch.
- **Receive**: a delivery against a purchase order (what's expected, scanned off), or without
  one (from a supplier or none). A carton's barcode counts as its units.
- **Count**: scan each item as it's counted. **Works without signal**: every scan is saved on
  the device and sent when there's a connection, and Kastaem counts each scan once. Several
  devices can count the same count. Finishing needs a signal.
- **Transfers**: send stock to another branch, and receive what's on its way here.
- **Labels**: barcode labels (A4 sheet of 24, or a 50 × 30 mm label printer) through
  Android's printing. Products with no barcode get one of Kastaem's (starting 20).

Built like [Kastaem Guard](../kastaem-guard/README.md): Kotlin, Jetpack Compose, Hilt,
Retrofit, CameraX + ZXing, the same scanner support (DataWedge set up by the app on Zebra;
broadcasts from Urovo, Sunmi, Newland, iData, Chainway; keyboard wedge for the rest). It
talks to the shop routes of the Kastaem backend (`../backend`, docs/shop-tools.md, "The stock
app"); the server checks every permission.

## Building

```
./gradlew :app:assembleDebug                               # the emulator (10.0.2.2:8000)
./gradlew :app:assembleDebug -PapiDevHost=192.168.1.20     # a device on the same wifi
./gradlew :app:assembleDebug -PapiDevHost=127.0.0.1        # a device on USB, after: adb reverse tcp:8000 tcp:8000
./gradlew :app:assembleRelease -PkastaemApiBaseUrl=https://api.kastaem.com
```

Debug builds can change the server on the sign-in screen. Release signing reads
`keystore.properties` (see `keystore.properties.example`; never committed).

Tests: `./gradlew :app:testDebugUnitTest` (the label barcodes match the desktop's encoder,
the keyboard wedge). The backend side: count scans, sent twice, from two devices, after the
count is finished.
