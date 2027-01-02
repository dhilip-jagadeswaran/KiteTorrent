# KiteTorrent Architecture

> Pure-Rust BitTorrent engine bridged via UniFFI to a native Kotlin + Jetpack Compose Android UI — engineered for **low RAM (~85 MB active), ~10 MB APK size, zero `EACCES` storage crashes, and zero idle battery drain**.

---

## 1. High-Level System Architecture

```mermaid
flowchart TB
    subgraph Android["Android App Layer (Kotlin · Jetpack Compose)"]
        UI["UI Layer\nMainActivity.kt · KiteComponents.kt\nKiteTheme.kt · KiteIcons.kt"]
        Intents["Entry Points\nmagnet: / .torrent Intents\nImports.kt"]
        Svc["Lifecycle & Queue\nTransfers.kt · Scheduler.kt\nTransferPolicy.kt"]
        FG["Background Execution\nTorrentForegroundService (dataSync)\nResumeJobService"]
        Store["Settings & Export\nAppSettings.kt · FileExporter.kt\nMediaStore · FileProvider"]
        TLS["Native TLS Bridge\nNativeTls.kt"]
    end

    subgraph Bridge["Type-Safe FFI Boundary"]
        UniFFI["UniFFI Generated Bindings\nuniffi/kitetorrent_core/kitetorrent_core.kt"]
    end

    subgraph Rust["Pure Rust Core (libkitetorrent_core.so)"]
        Lib["Engine Facade\nlib.rs · error.rs · input.rs"]
        Diag["Diagnostics\ndiagnostics.rs"]
        RTLS["Android Trust Verifier\nandroid_tls.rs (rustls)"]
        Engine["Patched librqbit 9.1.0\ncore/vendor/ (MSE/PE · Tokio)"]
    end

    subgraph OS["Android OS & Storage"]
        Posix["App-Specific External Dir\ngetExternalFilesDir(null)"]
        Public["Downloads/KiteTorrent/\n(MediaStore API)"]
        Net["TCP · µTP · DHT · PeX · LSD\n(or SOCKS5 Proxy Only)"]
    end

    Intents --> UI
    UI --> Svc
    UI --> Store
    Svc --> FG
    Svc --> UniFFI
    TLS --> UniFFI
    UniFFI --> Lib
    Lib --> Engine
    Lib --> Diag
    Lib --> RTLS
    Engine --> Posix
    Engine --> Net
    Store --> Public
```

### Layer Responsibilities
- **Rust Core (`core/` -> `libkitetorrent_core.so`):** All BitTorrent protocol logic (`librqbit`), async networking (`tokio`), input validation (`input.rs`), TLS (`rustls` + `rustls-platform-verifier`), disk I/O, and plain-English diagnostics (`diagnostics.rs`). Security and MSE/PE patches live in [`core/vendor`](../core/vendor/README.md). Zero GC pauses in the hot path.
- **FFI Boundary (`UniFFI`):** Generates type-safe Kotlin bindings directly from Rust definitions (`core/src/bin/uniffi-bindgen.rs`). CI verifies generated bindings match via `git diff --exit-code -- android/app/src/main/java/uniffi`.
- **Android Layer (`android/`):** Native Material 3 Jetpack Compose UI with battery-friendly obsidian glass surfaces (`KiteTheme.kt`, `KiteComponents.kt`), `Transfers` (owns the single serial engine thread, queue, and seeding policy), `TorrentForegroundService` (`dataSync` + Android 15/16 `Service.onTimeout()`), `TransferPolicy` (Wi-Fi-only, battery, and VPN checks), `ResumeJobService`, `MediaStore` export, and `FileProvider` open/share.

---

## 2. Runtime Lifecycle (Zero Idle Battery Drain)

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Browsing: App opened
    Browsing --> Idle: Closed (offline engine shut down)
    Browsing --> Active: User adds or resumes torrent
    Idle --> Active: ResumeJobService triggers

    state Active {
        [*] --> EngineOnline
        EngineOnline --> Downloading: Queue slots available
        Downloading --> Seeding: Download complete
        Downloading --> Stalled: 30m no progress (auto-pause)
        Seeding --> Stopped: 2h elapsed OR ratio >= 2
    }

    Active --> Blocked: Metered Wi-Fi / Low Battery / Missing VPN
    Blocked --> Active: ResumeJobService (conditions restored)
    Active --> Idle: All paused/done OR Android 15+ onTimeout()

    note right of Idle
        Tokio runtime STOPPED
        0 Foreground Services
        0 WakeLocks / WifiLocks
        0 DHT traffic
    end note
```

1. **Idle:** Rust `Tokio` runtime is stopped. Zero active foreground services, zero wake locks, zero DHT traffic.
2. **Browsing:** Opening the app loads saved torrents in an offline engine that opens no sockets, then shuts down immediately.
3. **Active:** Every torrent is added or restored paused. `Transfers` records wanted items, starts `TorrentForegroundService`, brings the engine online, and resumes up to the concurrency limit in queue order. All engine calls serialize on one dedicated thread. Locks are held only while transfers or exports run.
4. **Blocked:** On a metered network (Wi-Fi only), low battery, or a missing VPN, the engine closes cleanly. The queue persists and `ResumeJobService` restarts it when conditions allow (or posts a notification if Android refuses a background start).
5. **Complete / Paused / Timeout:** Flushes fastresume state, shuts down `Tokio`, releases locks, and stops `TorrentForegroundService`. Downloads stalled for 30 minutes pause; seeding ends after 2 hours or ratio `2.0`.

---

## 3. Add Torrent & Download Sequence

```mermaid
sequenceDiagram
    actor User
    participant UI as Compose UI (MainActivity)
    participant T as Transfers (Serial Thread)
    participant Svc as TorrentForegroundService
    participant Core as Rust Core (librqbit)
    participant MS as FileExporter (MediaStore)

    User->>UI: Tap magnet: / .torrent / Paste
    UI->>UI: Explicit confirmation + free-space check
    User->>UI: Select files & Start
    UI->>T: Enqueue (paused initially)
    T->>Svc: Start foreground service (dataSync)
    T->>Core: Bring engine online + add/resume
    loop Every tick while active
        Core-->>T: TorrentSnapshot (speed, peers, DHT, state)
        T-->>UI: StateFlow update (UI renders tabular mono)
    end
    Core-->>T: Download complete
    T->>MS: 1 MB-buffered export to Downloads/KiteTorrent/
    MS-->>UI: Exported badge + FileProvider Open/Share URI
    T->>Core: Flush fastresume & shut down Tokio (after 5s grace)
    T->>Svc: Stop foreground service (0 idle locks)
```

---

## 4. Storage Strategy (Zero `code 13` / `EACCES` Errors)

```mermaid
flowchart LR
    Core["Rust Core\n(POSIX random-access I/O)"] --> AppDir["getExternalFilesDir(null)\n/<info_hash>/..."]
    AppDir --> Check["Already exported?"]
    Check -- "No" --> Exp["FileExporter.kt\n1 MB-buffered stream\nMediaStore API"]
    Check -- "Yes" --> Skip["Skip duplicate copy"]
    Exp --> Pub["Downloads/KiteTorrent/\n(visible in Files app)"]
    Pub --> Share["FileProvider URI\nFLAG_GRANT_READ_URI_PERMISSION"]
    AppDir -. "Zero MANAGE_EXTERNAL_STORAGE" .-> Note["Scoped Storage Safe\nAndroid 10–16"]
```

- **Active I/O:** App-specific external storage (`context.getExternalFilesDir(null)`), giving Rust fast direct POSIX random-access writes on every Android version without `MANAGE_EXTERNAL_STORAGE`.
- **Layout:** Each torrent gets its own folder named after its info hash. Free space is checked before adding and before exporting.
- **User Export:** One-tap (or auto-on-complete) copy of every selected file, preserving folder structure, to `Downloads/KiteTorrent/` via `MediaStore`. Already-exported files are skipped.
- **Open / Share:** `FileProvider` URI with `FLAG_GRANT_READ_URI_PERMISSION`.

---

## 5. Privacy & Proxy Isolation

```mermaid
flowchart TD
    Cfg["User Enables SOCKS5 Proxy\n(socks5:// or socks5h://)"] --> Gate["Strict Proxy Mode"]
    Gate --> On["ALL tracker & peer TCP\nrouted via SOCKS5"]
    Gate --> Off1["DHT: Disabled"]
    Gate --> Off2["LSD: Disabled"]
    Gate --> Off3["UPnP: Disabled"]
    Gate --> Off4["Inbound ports & UDP trackers: Disabled"]
```

- **External intents:** `magnet:` and `.torrent` links from outside the app require explicit user confirmation before any peer connection starts.
- **Peer encryption (MSE/PE):** One setting under Advanced engine, following libtorrent's approach. See the [security audit](SECURITY-AUDIT.md#peer-encryption-since-v015) for details. *(Obfuscates traffic and allows encryption-only peers; does not hide your IP address or protect against active attackers.)*
  - **Auto (default):** Outgoing connections start in plaintext and reconnect with encryption if the peer refuses. Peers that stay silent are not retried, and magnet lookups try fresh peers before any retry. Peers that needed encryption, and peers that refused both ways, are remembered until the engine stops. Incoming connections accept both, and when the peer allows it only the handshake is encrypted.
  - **Require:** Only fully encrypted (RC4) connections are made or accepted.
  - **Off:** Only plaintext connections are made or accepted.

---

## 6. Release & Binary Profile

- **Rust (`core/Cargo.toml`):** `opt-level = "s"`, `lto = "thin"`, `codegen-units = 1`, `strip = "symbols"`, `panic = "abort"`.
- **Android (`android/app/build.gradle.kts`):** `arm64-v8a` primary release ABI, R8 shrinking enabled, 16 KB ELF page-size alignment for Android 15+ devices.
- **Build & CI (`.github/workflows/`):**
  - `ci.yml` — runs `cargo clippy -- -D warnings`, `cargo test`, `mse-interop.py`, `cargo audit`, UniFFI drift check, and `gradle testDebugUnitTest assembleDebug`.
  - `release.yml` — triggered by matching `v*` tag or manual `workflow_dispatch`; builds, signs, verifies with `apksigner` / `jarsigner`, writes `SHA256SUMS`, and publishes the GitHub Release APK + AAB.
