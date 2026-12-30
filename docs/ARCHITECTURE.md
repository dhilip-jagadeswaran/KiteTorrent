# KiteTorrent Architecture

## High-Level Split

- **Rust Core (`core/` -> `libkitetorrent_core.so`):** Handles all BitTorrent protocol logic (`librqbit`), async networking (`tokio`), disk I/O, diagnostics, and optional local HTTP streaming. Zero GC pauses in the hot path.
- **FFI Boundary (`UniFFI`):** Generates type-safe Kotlin bindings directly from Rust definitions. Zero manual JNI pointer arithmetic.
- **Android Layer (`android/`):** Native Kotlin + Jetpack Compose UI, `magnet:` / `.torrent` intent filters, `TorrentForegroundService` (`dataSync` + Android 15 `onTimeout()`), `ConnectivityManager` metered-network monitor, `MediaStore` export, and `FileProvider` open/share.

## Runtime Lifecycle (Zero Idle Drain)

1. **Idle:** Rust `Tokio` runtime is stopped. Zero active foreground services, zero wake locks, zero DHT traffic.
2. **Active:** Adding a torrent starts `TorrentForegroundService` (`dataSync`), initializes `KiteEngine`, and holds `WifiLock`/partial `WakeLock` only while transfers are active.
3. **Complete / Paused / Timeout:** Flushes resume state atomically, shuts down `Tokio`, releases locks, and stops the Foreground Service.

## Storage Strategy (Zero `code 13` Errors)

- **Active I/O:** App-specific external storage (`context.getExternalFilesDir(null)`), giving Rust fast direct POSIX random-access writes on every Android version without `MANAGE_EXTERNAL_STORAGE`.
- **User Export:** One-tap (or auto-on-complete) copy to `Downloads/KiteTorrent/` via `MediaStore`.
- **Open / Share:** `FileProvider` URI with `FLAG_GRANT_READ_URI_PERMISSION`.

## Planned Release Flags

- Rust: `opt-level = "s"`, `lto = "thin"`, `codegen-units = 1`, `strip = "symbols"`, `panic = "abort"`
- Android: `arm64-v8a` primary ABI for release, R8 shrinking enabled, 16 KB ELF page-size alignment for Android 15+ devices.
