# PhotoPi for Android: security notes

The Android app follows the same design as the iPhone app; the full threat model and
review covering all three parts (server, iPhone, Android) is in the server repository:
[SECURITY-EVALUATION.md](https://github.com/josh-ho/media-backend/blob/main/docs/SECURITY-EVALUATION.md).

| Area | What the app does |
|---|---|
| Device key | Imported from the PKCS#12 into the **Android Keystore** (hardware-backed TEE), non-exportable, signing only. TLS gets a key *reference*. Never in backups, never moved to another phone. |
| Server trust | A custom trust manager accepts only chains that validate (PKIX) to the **pinned PhotoPi CA**; the system CA store is never used. The hostname / IP is checked against the certificate. Server certificates must be meant for TLS servers (EKU). |
| Transport | TLS 1.3 only (OkHttp `RESTRICTED_TLS`), no redirects, no cookies, no HTTP cache, no cleartext (network security config). |
| Setup codes | `photopi://enroll` links must point at a **private IPv4** address; the phone must be on that subnet; the TLS connection is pinned to the **CA fingerprint in the code**; the returned certificate must chain to that same CA before anything is replaced. Links opened from other apps always need confirmation, with a stronger warning if they would replace the current Pi. |
| Home only | Uploads only when the phone has Wi-Fi/Ethernet *and* the Pi's address is inside that network's subnet; otherwise nothing is contacted (Tailscale optional). Hostnames are only resolved on the subnet where the Pi was last reached. |
| Data at rest | Upload history (MediaStore IDs + SHA-256s) and settings live in app-private storage, excluded from cloud backup and device transfer (`allowBackup=false`, data extraction rules). Library thumbnails are cached **in memory only**; videos opened from the Pi are deleted when you leave them. |
| Integrity | Each file is hashed (SHA-256) before upload; the Pi recomputes and rejects mismatches. Damaged files the Pi reports are re-uploaded. *Free up space* re-verifies every hash with the Pi right before Android's trash prompt. |
| Permissions | Photos/videos (read), media location (to keep originals intact), notifications, network state, foreground data sync. No camera permission (QR scanning runs in Google Play services), no contacts, no location. |

## Residual risks

* **A rooted or compromised phone** can use the key (not copy it) while compromised. Revoke the
  device on the Pi: `./photopi revoke-device <name>`.
* **Debug builds** are debuggable: someone with USB access and your unlocked phone could read the
  upload history (not the key). Use a release build day to day.
* **CI-built APKs** are signed with a throwaway key. Build and sign your own for daily use.
* **The QR scanner** comes from Google Play services. Without it, paste the setup link instead.
