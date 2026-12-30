# KiteTorrent Security Audit Report (`v0.1.0`)

**Date:** 2026-12-30  
**Scope:** Full static source audit (Rust + Kotlin + Manifest + Gradle/ProGuard) and compiled release APK / ELF binary inspection (`app-release.apk`, `9.2 MB`, `arm64-v8a`).  
**Method:** Manual OWASP Mobile / Android component review, static pattern scan, `llvm-readelf` binary hardening check, `aapt2` manifest inspection, `apksigner` signature verification. *(Note: no external `REA` skill was installed on this machine; audit was executed directly with local toolchain.)*

---

## Executive Summary

| Area | Status | Notes |
|---|---|---|
| Rust Memory & FFI Safety | **PASS** | 1 `unsafe` block total (`android_tls.rs`), now null-guarded. Zero non-test `.unwrap()` / `.expect()` / `panic!()`. |
| Android Manifest & Permissions | **PASS** | Least-privilege only. Zero `MANAGE_EXTERNAL_STORAGE` / storage permissions. `debuggable=false`, `allowBackup=false`, `fullBackupContent=false`, `dataExtractionRules` excludes all domains. |
| Exported Components & IPC | **PASS** | `TorrentForegroundService` and `FileProvider` are `exported="false"`. All `PendingIntent`s use `FLAG_IMMUTABLE`. |
| Path Traversal & Storage Safety | **PASS (Hardened)** | Added canonical root containment check (`isInsideAllowedRoots`) + filename sanitization in `FileExporter.kt`. |
| Input Validation | **PASS** | `magnet:?` case-insensitive check, `512 KB` `.torrent` Binder guard, `socks5://` strict scheme/host check in Rust + Kotlin, peer limit clamped `20..=500`. |
| Secrets & Logging | **PASS** | Zero hardcoded API keys, tokens, credentials, private keys, or `Log.*` / `printStackTrace()` leaks. |
| Native Binary Hardening (ELF) | **PASS** | Full RELRO (`GNU_RELRO` + `BIND_NOW`), NX stack (`GNU_STACK RW`), 16 KB page alignment (`0x4000` on all 4 `LOAD` segments), stripped (`.symtab`/`.debug_*` absent), no `RPATH`/`RUNPATH`, only `libc`/`libdl`/`libm`. |
| TLS / Transport | **PARTIAL (Protocol Limit)** | HTTPS tracker requests use pure-Rust `rustls` + `rustls-platform-verifier` (Android system CA store). Plain `http://` trackers and unencrypted BitTorrent peer handshakes (no MSE/PE in `librqbit 9.1.0`) remain inherent to BitTorrent v1 without protocol obfuscation. |
| APK Signing Key | **WIRED (Keystore Needed)** | `build.gradle.kts` now reads `android/keystore.properties` (gitignored) or `RELEASE_*` env vars, with warning fallback to debug key for local testing only. Supply a private `.jks` before public release. |
| Dependency CVE Scan | **TRIAGED (CI FIXED)** | `RUSTSEC-2026-0293` (`ringbuf 0.4.8` via `librqbit-utp 0.7.0`) requires a panicking `T::Drop` in `Consumer::skip`/`clear`. Verified **unreachable**: `librqbit-utp` instantiates `SharedRb<Heap<u8>>` (`u8` drop is trivial/infallible). Unmaintained warnings: `RUSTSEC-2026-0374` (`basic-toml`), `RUSTSEC-2026-0543` (`chrono` via `librqbit-dht`). `.github/workflows/ci.yml` runs `cargo audit --ignore RUSTSEC-2026-0293` directly without requiring `checks: write`. |

---

## Fixes Applied During Audit

1. **Path Traversal Containment ([FileExporter.kt](file:///home/djagade/Dhilip/KiteTorrent/android/app/src/main/java/dev/thelinuxdev/kitetorrent/data/FileExporter.kt))**
   - Enforced `canonicalFile` containment inside `externalFilesDir/torrents` or `filesDir/torrents` before any `exportToDownloads()`, `openWithExternalApp()`, or `shareFile()` operation.
   - Added `sanitizeFileName()` stripping `/`, `\`, control chars, and leading dots before `MediaStore` insert.
   - Removed raw `Uri.fromFile()` return value on pre-Q branch (uses `FileProvider`).
2. **JNI Null-Pointer Guard ([android_tls.rs](file:///home/djagade/Dhilip/KiteTorrent/core/src/android_tls.rs))**
   - Added `if context.is_null() { return; }` before `unsafe { JObject::from_raw(env, context) }`.
3. **Android 12+ Backup / Transfer Block ([AndroidManifest.xml](file:///home/djagade/Dhilip/KiteTorrent/android/app/src/main/AndroidManifest.xml), [data_extraction_rules.xml](file:///home/djagade/Dhilip/KiteTorrent/android/app/src/main/res/xml/data_extraction_rules.xml))**
   - Added `android:fullBackupContent="false"`, `android:dataExtractionRules="@xml/data_extraction_rules"` (excluding `root`, `file`, `sharedpref`, `external` from both cloud backup and device-to-device transfer), and `android:usesCleartextTraffic="false"`.
4. **Proxy Scheme Hardening ([lib.rs](file:///home/djagade/Dhilip/KiteTorrent/core/src/lib.rs))**
   - Added `validate_proxy_url()` rejecting non-`socks5://` schemes (e.g. `http://`, `file://`) and hostless URIs, covered by unit test `rejects_unsafe_proxy_schemes`.

---

## Verified Binary Evidence

- **APK:** `app/build/outputs/apk/release/app-release.apk` (`9.2 MB`, `arm64-v8a` only)
- **Native Libraries:**
  - `lib/arm64-v8a/libkitetorrent_core.so` (`7,001,320` bytes)
    - `LOAD`: 4/4 segments aligned to `0x4000` (16 KB)
    - `GNU_RELRO` + `FLAGS: BIND_NOW` + `FLAGS_1: NOW`
    - `GNU_STACK`: `RW` (NX enabled)
    - `NEEDED`: `libdl.so`, `libm.so`, `libc.so`
    - Symbols: stripped (no `.symtab` or `.debug_*`)
  - `lib/arm64-v8a/libjnidispatch.so` (`168,280` bytes)
  - `lib/arm64-v8a/libandroidx.graphics.path.so` (`10,096` bytes)
- **Unexpected packaged files:** none (no `.jks`, `.keystore`, `.pem`, `.key`, `.env`, `.rs`, `.kt`, `.map`).
- **Permissions (`aapt2 dump badging`):** `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
- **Cold start on `SM_X216B` (Android 16):** `447 ms`, zero `AndroidRuntime:E` crashes.

---

## Open Pre-Release Items (Before Public Launch)

1. Generate and configure a private release `.jks` signing keystore outside the repo (or CI secrets).
2. Run `cargo audit` in CI to check Rust crate advisories (`librqbit`, `rustls`, `ring`, `tokio`, `uniffi`).
3. Upgrade AGP / Gradle wrapper to a version officially tested with `compileSdk = 35` to remove the build warning.
4. Keep public documentation honest: `librqbit 9.1.0` does not support MSE/PE peer obfuscation or NAT-PMP/PCP; `android:usesCleartextTraffic="false"` protects Android/Java networking, while BitTorrent HTTP trackers are handled inside Rust (`reqwest`).
