# PhotoPi for Android

[![Build](https://github.com/josh-ho/media-android/actions/workflows/build.yml/badge.svg)](https://github.com/josh-ho/media-android/actions/workflows/build.yml)

Backs up every photo and video on your Android phone to your own Raspberry Pi
(the [PhotoPi server](https://github.com/josh-ho/media-backend)), just like the
[iPhone app](https://github.com/josh-ho/media-ios). Nothing goes to the cloud.

| | |
|---|---|
| **Setup in seconds** | Scan the QR code from `./photopi add-device`. The app checks the Pi's identity against the fingerprint in the code, then moves this phone's key into the Android Keystore, where it can't be copied out. |
| **Secure by default** | Mutual TLS 1.3 to your Pi only. The app trusts your Pi's own certificate authority and nothing else; your Pi accepts only certificates it issued. |
| **Home network only** | Uploads only when the phone is on the Pi's own network; away from home nothing is contacted. Optional: back up from anywhere through your own Tailscale network. |
| **Automatic** | New photos and videos upload shortly after you take them; big backlogs run with a progress notification you can pause. |
| **Exact copies** | Every file is fingerprinted (SHA-256) and checked by the Pi; duplicates are never sent twice; files the Pi finds damaged are re-sent. Original files with their location data (with your permission). |
| **Google Photos-style** | A **Photos** tab with your Pi's library by month, a **Backup** tab with progress and your Pi's health, **Free up space**, alerts, and a 4×4 home-screen widget with a one-tap **Back up** button. |

**Requirements:** Android 11+, a PhotoPi server, and Android Studio to build the app.

* Install: [docs/INSTALL-ANDROID.md](docs/INSTALL-ANDROID.md)
* Security: [docs/SECURITY.md](docs/SECURITY.md) and the whole-system
  [security evaluation](https://github.com/josh-ho/media-backend/blob/main/docs/SECURITY-EVALUATION.md)

## Project layout

```
core/   plain Kotlin, no Android: TLS pinning + mutual TLS (OkHttp), the Pi's API,
        setup codes, PKCS#12 import checks, upload ledger. Unit tests + a live-server test.
app/    the Android app: Compose UI, MediaStore, WorkManager, Android Keystore, Glance widget.
```

## Development

```bash
./gradlew :core:test :app:assembleDebug :app:lintDebug
```

No Android SDK at hand? The `core` module builds and tests on any JDK 17+:

```bash
PHOTOPI_CORE_ONLY=1 ./gradlew :core:test
```

To run `core`'s test against a real PhotoPi server, set `PHOTOPI_TEST_HOST`, `PHOTOPI_TEST_PORT`,
`PHOTOPI_TEST_P12`, `PHOTOPI_TEST_P12_PASSWORD` (and optionally `PHOTOPI_TEST_ROGUE_P12` for a
device from another CA, `PHOTOPI_TEST_ENROLL` for a staged setup code), see
`core/src/test/kotlin/app/photopi/core/ServerIntegrationTest.kt`.

> Dependabot will propose newer Jetpack Compose and OkHttp versions that need `compileSdk 37`
> and Android Gradle Plugin 9. Upgrade AGP first, then those libraries.
