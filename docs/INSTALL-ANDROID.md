# Installing PhotoPi on Android

You need:

* A PhotoPi server running on your Raspberry Pi ([server install guide](https://github.com/josh-ho/media-backend/blob/main/docs/INSTALL.md)).
* An Android phone running **Android 11 or newer**.
* A computer with **[Android Studio](https://developer.android.com/studio)** (Windows, Mac or Linux), to build the app.

PhotoPi isn't on the Play Store. You build it yourself, so you know exactly what's on your phone.

## 1. Build and install the app

1. Clone this repository and open it in Android Studio (**File › Open**, pick the folder).
2. Optional but recommended: in `app/build.gradle.kts`, change `applicationId`
   from `app.photopi.android` to something of your own, like `com.yourname.photopi`.
3. On the phone, turn on **Developer options** (*Settings › About phone*, tap **Build number** 7 times),
   then **USB debugging** (*Settings › System › Developer options*).
4. Connect the phone with a USB cable, accept the prompt on the phone, pick it in Android
   Studio's device list and press **Run ▶**.

### A release build (recommended for everyday use)

Debug builds are fine to try PhotoPi, but a release build is faster, smaller and not
debuggable. Create a signing key once and keep it safe; you need the same key to
install updates:

```bash
keytool -genkeypair -v -keystore photopi-release.jks -alias photopi -keyalg EC -groupname secp256r1 -validity 10000
```

Then create `keystore.properties` next to `settings.gradle.kts` (it's ignored by git, never commit it):

```properties
storeFile=photopi-release.jks
storePassword=…
keyAlias=photopi
keyPassword=…
```

Build and install:

```bash
./gradlew :app:assembleRelease
```

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

> Every push to GitHub also builds a debug APK (*Actions › Build › photopi-android-debug*).
> It's signed with a throwaway key, so each new download has to replace the previous
> install (and you set the phone up again). Build it yourself for day-to-day use.

## 2. Connect the phone to your Pi

On the Pi:

```bash
cd ~/photopi && ./photopi add-device my-android
```

This shows a **QR code** (install `qrencode` once with `sudo apt install qrencode`).
The code works **once**, for **15 minutes**.

On the phone, with the phone on the **same Wi-Fi as the Pi**:

1. Open PhotoPi › **Get started** › **Scan setup code** and scan the QR code.
   (You can also scan it with the camera app: PhotoPi opens and asks you to confirm.)
2. PhotoPi checks the Pi proves it holds the certificate authority from the code, then
   fetches this phone's certificate. Its private key goes straight into the phone's
   secure hardware (the Android Keystore) and can't be copied out.
3. Allow access to **photos and videos** (choose *Allow all*), and to notifications.
4. Choose whether to also back up photos you already have, then **Start backing up**.

No QR scanner? Tap **Paste setup link** and paste the `photopi://enroll?…` link that
`add-device` printed under the QR code.

<details>
<summary>Using the certificate file instead</summary>

Copy `pki/devices/my-android.photopi` from the Pi to the phone (for example with a USB
cable), then in PhotoPi tap **Use a certificate file instead**, pick the file, type the
password `add-device` printed and your Pi's address. **Delete the file from the phone and
from the Pi afterwards** (`rm pki/devices/my-android.photopi`).
</details>

## 3. Day to day

* New photos and videos upload shortly after you take them, whenever the phone is on
  your home Wi-Fi. Away from home PhotoPi doesn't contact anything.
* Long backlogs show a progress notification; tap **Pause** to stop for now.
* Add the **Backup status** widget: long-press the home screen › *Widgets* › PhotoPi.
* The **Photos** tab shows the library on your Pi (thumbnails come straight from the Pi and
  are kept in memory only).
* **Backup › Free up space** moves photos to the phone's trash once each file is confirmed on
  your Pi by its SHA-256 fingerprint. They can be restored from the trash for 30 days.

### Make backups reliable

Some phones (Samsung, Xiaomi, OnePlus…) stop background apps aggressively. If backups only
happen while PhotoPi is open, set *Settings › Apps › PhotoPi › Battery* to **Unrestricted**.

### Backing up away from home (Tailscale)

If your Pi uses Tailscale (see the server guide), install the Tailscale app on the phone and
sign in to the same tailnet. In PhotoPi: *Backup › Settings › Back up away from home*, and enter
the Pi's Tailscale address (`tailscale ip -4` on the Pi). Uploads are still mutual-TLS
protected end to end; the web gallery stays home-only.

## Troubleshooting

| Symptom | Fix |
|---|---|
| *Join the same Wi-Fi network as your Pi* | Setup only works on your home network. Turn off mobile data and check the phone's Wi-Fi. |
| *That isn't a PhotoPi setup code* / *invalid or has expired* | Codes work once for 15 minutes. Run `./photopi revoke-device my-android` then `./photopi add-device my-android` again. |
| *Server not trusted* | The server's certificate doesn't chain to your Pi's CA. If you re-ran `./photopi setup` (new CA), set the phone up again. |
| *Device not authorized* | The phone was revoked or its certificate expired (after 2 years): make a new setup code. |
| *Photo locations are left out* | Allow the permission: without it Android removes GPS data from the files PhotoPi reads. |
| *Only some photos are shared* | You chose *Select photos*. Change it in *Settings › Apps › PhotoPi › Permissions › Photos and videos › Allow all*. |
| Backups only run with the app open | Set battery use to *Unrestricted* (above). |
