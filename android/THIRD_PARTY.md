# Third-party code and licences

The built-in call-audio transport uses a minimal in-repository ADB client. It does not include `libadb-android` or `spake2-java`.

| Component | Version / source | Licence and use |
| --- | --- | --- |
| Conscrypt Android | `org.conscrypt:conscrypt-android:2.10.0` | Apache-2.0. TLS 1.3 and the public TLS exporter API. [Licence](https://github.com/google/conscrypt/blob/master/LICENSE), including its bundled BoringSSL notices. Stable Maven release checked 11 December 2026; supports modern Android page sizes. |
| EdDSA-Java | `net.i2p.crypto:eddsa:0.3.0` | CC0-1.0, permissive public-domain dedication. Ed25519 field/group arithmetic and constant-time scalar multiplication; no signature-provider registration. [Licence](https://github.com/str4d/ed25519-java/blob/v0.3.0/LICENSE.txt). |
| BoringSSL SPAKE2 protocol | `crypto/curve25519/spake25519.cc` | Apache-2.0, Copyright 2016 The BoringSSL Authors. `Spake2.kt` is a Kotlin implementation of its protocol, point constants, cofactor correction and transcript format, using EdDSA-Java arithmetic. [Reference](https://github.com/google/boringssl/blob/main/crypto/curve25519/spake25519.cc). |
| AOSP ADB wire/pairing protocol | Android Open Source Project, `adb/pairing_auth`, `adb/pairing_connection`, ADB protocol | Apache-2.0, Copyright 2020 The Android Open Source Project. Protocol constants, TLS exporter label, SPAKE2 role names, peer-info framing, HKDF and AES-GCM format. The application transport, bounded parsing and identity storage are implemented in this repository. [Reference](https://android.googlesource.com/platform/packages/modules/adb/). |
| Shizuku API/provider | `13.1.5` | Apache-2.0. Existing advanced optional mode, retained. [Licence](https://github.com/RikkaApps/Shizuku-API/blob/master/LICENSE). |
| scrcpy shell audio approach | Existing shell recorder | Apache-2.0. Shell attribution/audio context approach already used by the shared recorder. [Licence](https://github.com/Genymobile/scrcpy/blob/master/LICENSE). |

`libadb-android` 3.1.1 was evaluated: its code is dual GPL-3.0-or-later / Apache-2.0, but its `spake2-java` dependency is LGPL-3.0. Neither is added, copied or linked. The permissive EdDSA-Java primitive is the original upstream project, not the LGPL SPAKE2 fork. No GPL/LGPL ADB dependency or ShizuCallRecorder code is used.

Other existing dependencies (AndroidX/Compose, Kotlin/coroutines, WorkManager, Jetpack Security/Tink, libphonenumber and ZXing) retain their Apache-2.0 licences. Material Symbols are © Google, Apache-2.0. Android supplies system fonts. Unit-test-only Robolectric is MIT; JUnit is EPL-1.0; AndroidX test/UiAutomator is Apache-2.0. Test libraries are not packaged into the application.

The Apache-2.0 and CC0-1.0 legal texts and notices are bundled in `app/src/main/assets/licenses/`. No keys, pairing codes, device IDs or authentication tokens belong in this file or those notices.
