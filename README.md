<div align="center">

<img src="docs/assets/kitetorrent-banner.png" alt="KiteTorrent — 10 MB Ad-free Open-Source Android Torrent Client" width="100%" />

**A 10 MB, ad-free, open-source Android torrent client built in pure Rust + Jetpack Compose.**

*Half the RAM. 3× faster cold start. Zero `code 13` storage crashes. Zero idle battery drain.*

<br/>

[![CI](https://github.com/dhilip-jagadeswaran/KiteTorrent/actions/workflows/ci.yml/badge.svg)](https://github.com/dhilip-jagadeswaran/KiteTorrent/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/dhilip-jagadeswaran/KiteTorrent?color=38bdf8&labelColor=0b0f17)](https://github.com/dhilip-jagadeswaran/KiteTorrent/releases/latest)
[![License](https://img.shields.io/badge/License-Apache_2.0-a78bfa?labelColor=0b0f17)](LICENSE)
[![Rust](https://img.shields.io/badge/Core-Pure_Rust-f97316?logo=rust&labelColor=0b0f17)](core/)
[![Android](https://img.shields.io/badge/Android-10--16_(16KB_Aligned)-34d399?logo=android&logoColor=white&labelColor=0b0f17)](android/)

**[⬇️ Download Latest APK](https://github.com/dhilip-jagadeswaran/KiteTorrent/releases/latest)** · **[⚡ How It Works](#how-it-works)** · **[📊 Benchmarks](#benchmarks-physical-hardware)** · **[🏗️ Architecture](#architecture--flows)** · **[🔒 Security Audit](docs/SECURITY-AUDIT.md)**

</div>

---

## How It Works

<img src="docs/assets/kitetorrent-flow.png" alt="KiteTorrent End-to-End Transfer Pipeline — Validate and Confirm, Pure-Rust Engine, Direct POSIX IO, MediaStore Export, Clean Shutdown" width="100%" />

Most Android torrent apps are either **ad-packed closed-source binaries** or **20+ MB legacy C++ (`libtorrent` + Boost + OpenSSL + JNI) wrappers** that break on Android 13–16 Scoped Storage and keep foreground services running in the background.

KiteTorrent replaces the entire stack with a **pure-Rust engine (`librqbit 9.1.0` + `tokio` + `rustls`)** bridged via **`UniFFI 0.33.0`** to a modern **Material 3 Jetpack Compose** UI:

| Pain Point on Android | How KiteTorrent Solves It |
| --- | --- |
| **`Permission denied, code 13` (`EACCES`)** | Downloads with direct POSIX random-access I/O inside `getExternalFilesDir()` and exports finished files via `1 MB`-buffered `MediaStore` to `Downloads/KiteTorrent/`. **Zero `MANAGE_EXTERNAL_STORAGE`.** |
| **Ghost background battery drain** | After a 5s idle grace window, the Rust `Tokio` runtime, `WifiLock`, `WakeLock`, and Foreground Service shut down to **`0` services and `0` locks**. |
| **Android 15/16 `dataSync` 6-hour ANR** | `Service.onTimeout()` stops the service at once, shuts the engine down in the background, and posts a notification to resume. |
| **C++ parser CVEs & JNI bloat** | Pure-Rust BitTorrent wire/bencode parsing + `rustls` (zero OpenSSL), 16 KB page-size aligned for Android 15+. |
| **Drive-by links & proxy leaks** | External `magnet:` / `.torrent` intents require explicit confirmation; enabling a SOCKS5 proxy disables DHT, LSD, UPnP, inbound ports, and all UDP trackers. |
| **Silent `0 B/s · 0 peers`** | Live plain-English diagnostics for DHT bootstrap, tracker state, disk full, Wi-Fi-only, and low-battery auto-pause. |

---

## Benchmarks (Physical Hardware)

<img src="docs/assets/kitetorrent-benchmarks.png" alt="KiteTorrent vs LibreTorrent 4.2.1 physical hardware benchmarks on Samsung Galaxy Tab A9+ Android 16" width="100%" />

Measured on a **Samsung Galaxy Tab A9+ (`SM_X216B`, `arm64-v8a`, Android 16)** downloading the official **`ubuntu-24.04.3-desktop-amd64.iso` (`6.35 GB`)** against **LibreTorrent `4.2.1`** (full raw commands in [`docs/BENCHMARKS.md`](docs/BENCHMARKS.md)):

| Metric | LibreTorrent `4.2.1` (`arm64-v8a`) | **KiteTorrent (`arm64-v8a`)** | Difference |
| --- | --- | --- | --- |
| **Release APK size** | `22.0 MB` | **`10.4 MB`** *(v0.1.3)* / `8.0 MB` *(v0.1.0)* | **~2.1×–2.75× smaller** |
| **Cold start (`am start -W`)** | `1,340 ms` | **`458 ms`** | **2.93× faster** |
| **Active RAM (`TOTAL PSS`)** | `153.9 MB` | **`85.6 MB`** | **1.80× less RAM** |
| **Idle Foreground Services** | `1` (`TorrentService`) | **`0`** | **Zero background drain** |
| **Idle Wake Locks** | `0` | **`0`** | Verified via `dumpsys power` |
| **Idle UI RAM (`TOTAL PSS`)** | **`39.8 MB`** *(XML Views)* | `64.7 MB` *(Jetpack Compose)* | Compose baseline overhead |
| **Early download ramp**\* | `675 KB/s` (`11/200` peers @ 20s) | **`21.5 MB/s`** (`87` peers @ 8s) | Single-run snapshot |
| **`6.35 GB` Ubuntu ISO** | Stopped after snapshot | **100% (~6 min)** | Verified on disk |
| **`MANAGE_EXTERNAL_STORAGE`** | Required outside `Downloads/` | **None** | Zero storage permissions |

> These figures were measured with the earlier defaults (250 peers per torrent, unlimited concurrent downloads). The defaults are now 100 peers and 3 concurrent downloads, and both can be raised in Settings.

> \* *Honesty note:* The `21.5 MB/s` vs `675 KB/s` ramp is a single-run snapshot (swarm/peer warmup varies across runs). Peak sustained speed on clean Wi-Fi is network/protocol-bound; KiteTorrent's structural advantage is **half the active RAM, half the APK size, 3× faster launch, zero `EACCES`, and zero idle battery drain**.

### Reproducing the Measurements

```bash
adb shell am start -W -n dev.thelinuxdev.kitetorrent/.MainActivity
adb shell dumpsys meminfo dev.thelinuxdev.kitetorrent
adb shell dumpsys activity services dev.thelinuxdev.kitetorrent
adb shell dumpsys power | awk '/^Wake Locks: size=/,/^Suspend Blockers:/'
```

---

## Architecture & Flows

> Full layer breakdown and `Add Torrent -> Complete -> Export` sequence diagrams live in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

### 1. System Architecture

```mermaid
flowchart TB
    subgraph Android["Android App Layer (Kotlin · Jetpack Compose)"]
        UI["Adaptive Compose UI (MainActivity · KiteComponents · KiteTheme)"]
        Svc["Transfers + TorrentForegroundService (dataSync) + ResumeJobService"]
        Exp["FileExporter (MediaStore · FileProvider) + AppSettings"]
    end

    subgraph Bridge["Type-Safe FFI Boundary"]
        FFI["UniFFI 0.33.0 Generated Bindings"]
    end

    subgraph Rust["Pure-Rust Core (libkitetorrent_core.so)"]
        Lib["Engine Facade (lib.rs · input.rs · diagnostics.rs)"]
        Engine["Patched librqbit 9.1.0 + Tokio (2 workers) + rustls (MSE/PE)"]
    end

    subgraph OS["Android OS & Storage"]
        Posix["App-Specific Dir: getExternalFilesDir(null)"]
        Pub["Public Storage: Downloads/KiteTorrent/"]
        Net["TCP · µTP · DHT · PeX · LSD (or SOCKS5 Only)"]
    end

    UI --> Svc
    UI --> Exp
    Svc --> FFI
    FFI --> Lib
    Lib --> Engine
    Engine --> Posix
    Engine --> Net
    Exp --> Pub
```

### 2. Zero-Idle-Drain Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Browsing: App opened
    Browsing --> Idle: Closed (offline engine stops)
    Browsing --> Active: User adds or resumes torrent
    Idle --> Active: ResumeJobService triggers

    state Active {
        [*] --> EngineOnline
        EngineOnline --> Downloading: Queue slot available
        Downloading --> Seeding: Download complete
        Downloading --> Stalled: 30m no progress (auto-pause)
        Seeding --> Stopped: 2h elapsed or ratio >= 2.0
    }

    Active --> Blocked: Metered Wi-Fi / Low Battery / Missing VPN
    Blocked --> Active: Conditions restored
    Active --> Idle: All paused/done or Android 15+ onTimeout()

    note right of Idle
        Tokio runtime stopped
        0 foreground services
        0 wake/Wi-Fi locks
        0 DHT traffic
    end note
```

### 3. Zero-`code 13` Storage & SOCKS5 Isolation

```mermaid
flowchart LR
    Core["Rust Core (Direct POSIX I/O)"] --> AppDir["getExternalFilesDir(null)/info_hash/"]
    AppDir --> Check{"Already exported?"}
    Check -- "No" --> Export["FileExporter (1 MB MediaStore stream)"]
    Check -- "Yes" --> Skip["Skip duplicate copy"]
    Export --> Pub["Downloads/KiteTorrent/"]
    Pub --> Share["FileProvider URI (read-only grant)"]
```

```mermaid
flowchart LR
    Proxy["User enables SOCKS5 (socks5:// or socks5h://)"] --> Gate["Strict Proxy Mode"]
    Gate --> On["All tracker + peer TCP via SOCKS5"]
    Gate --> Off["DHT, LSD, UPnP, inbound ports & UDP trackers OFF"]
```

---

## Security & Privacy Hardening

- **Zero ads, zero analytics, zero telemetry.**
- **ELF binary hardening:** Full RELRO (`GNU_RELRO` + `BIND_NOW`), NX stack, stripped symbols, **16 KB page-size alignment** (`0x4000`) on every `.so` for Android 15/16.
- **Intent & storage safety:** External `magnet:` / `content://` intents are validated first and require confirmation showing the info hash and, when known, the size; `file://` BROWSABLE intents blocked; canonical path-containment + filename sanitization in `FileExporter.kt`; `allowBackup="false"` and `data_extraction_rules.xml` exclude all domains.
- **SOCKS5 proxy isolation:** When a `socks5://` or `socks5h://` proxy is set, DNS goes through the proxy, and DHT, LSD, UPnP, inbound listeners, and all UDP trackers are disabled to prevent IP leaks.
- **VPN kill switch:** The optional "Require VPN" setting binds all traffic to the VPN and stops transfers when it drops.
- **Private torrents:** The optional extra public trackers are never added to private torrents.
- **Untrusted input:** Torrent metadata is validated before use, trackers and peers on loopback or private addresses are refused, and tracker responses are size- and time-limited. See [`core/vendor/README.md`](core/vendor/README.md).
- **Quiet when idle:** Opening the app starts no DHT, UPnP, or listening port until something downloads. Local discovery is off by default.
- **Automated CI:** GitHub Actions runs `cargo clippy --all-targets -- -D warnings`, `cargo test`, an encryption interop test against libtorrent, `cargo audit`, and the Android unit tests and build.

---

## Engine Notes (Honest Scope)

Powered by a patched **`librqbit 9.1.0`** + **`rustls`** + **`rustls-platform-verifier`**:
- **Supported:** `TCP + µTP`, DHT (persistent), PeX (`ut_pex`), LSD, UPnP, fastresume, live runtime download/upload rate limits, selective file download, IPv4-only mode, `socks5://` and `socks5h://` proxy, download queue, seeding limits (2 hours or ratio 2).
- **Peer encryption (MSE/PE):** Added in KiteTorrent's patched `librqbit`, with an Auto / Require / Off setting under Advanced engine. Auto, the default, follows libtorrent: it connects in plaintext, retries with encryption when a peer refuses, and accepts both kinds of incoming connection. Require allows only fully encrypted connections. Encryption obfuscates traffic. It does not hide your IP address or protect against an active attacker.
- **Not yet in `librqbit 9.1.0`:** NAT-PMP/PCP, WebSeeds (BEP 19), BitTorrent v2-only torrents. Uploading during a download can be limited to 50 KB/s but not turned off.

---

## Project Layout

```text
KiteTorrent/
├── .github/workflows/          # ci.yml (clippy, tests, audit, Android) & release.yml
├── core/                       # Pure Rust engine (librqbit + tokio + rustls + uniffi)
│   └── vendor/                 # Patched librqbit crates (security + MSE/PE)
├── android/                    # Native Kotlin + Jetpack Compose app (minSdk 29, targetSdk 35)
├── scripts/
│   ├── build-android-core.sh   # cargo-ndk (16 KB aligned) + uniffi-bindgen generator
│   └── mse-interop.py          # Encryption interop test against libtorrent
└── docs/
    ├── assets/                 # Hero banner, end-to-end flow & hardware benchmark chart
    ├── BENCHMARKS.md           # Measured Ubuntu ISO benchmarks vs LibreTorrent
    ├── SECURITY-AUDIT.md       # Static, Manifest, ELF & APK security audit
    ├── ARCHITECTURE.md         # Full Mermaid diagrams, threading & UniFFI contract
    └── PAIN-POINTS.md          # Android torrent failure modes & fixes
```

---

## Building from Source

**Prerequisites:**
- Rust + Android targets: `rustup target add aarch64-linux-android x86_64-linux-android`
- `cargo-ndk`: `cargo install cargo-ndk`
- Android NDK `r27+` (for 16 KB page-size alignment) & JDK 17/21

```bash
# 1. Lint & test Rust core
cd core && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test
# Optional: check encryption against libtorrent (needs python3-libtorrent)
python3 ../scripts/mse-interop.py

# 2. Cross-compile 16 KB-aligned Android .so libs & regenerate UniFFI bindings
cd .. && ANDROID_NDK_HOME="$HOME/Android/Sdk/ndk/27.2.12479018" ./scripts/build-android-core.sh

# 3. Build Android APK / Play Store AAB
cd android
gradle :app:testDebugUnitTest :app:assembleDebug
gradle :app:bundleRelease   # requires android/keystore.properties or RELEASE_* env vars
```

### Release Signing

Copy `android/keystore.properties.example` to `android/keystore.properties` (gitignored) or supply `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` via environment variables. Release builds stay unsigned unless a real keystore is configured (or `-PallowDebugReleaseSigning=true` is explicitly passed for local testing).

### Publishing a Release

Bump `versionName` and `versionCode` in `android/app/build.gradle.kts` and `version` in `core/Cargo.toml`, optionally add notes in `.github/release-notes/vX.Y.Z.md`, then push a matching tag or start the **Release** workflow manually. [`.github/workflows/release.yml`](.github/workflows/release.yml) tests, builds, signs, and publishes it. It needs the Actions secrets `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`.

Releases from v0.1.4 onward are signed with a private release key. APKs up to v0.1.3 used a debug key, so users of those builds must uninstall once before installing v0.1.4 or later.

---

## Legal Notice

KiteTorrent is a general-purpose BitTorrent client. All demos, tests, benchmarks, and screenshots in this repository use only legal, freely distributable content (such as Ubuntu Linux ISOs and Blender Open Movies).

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
