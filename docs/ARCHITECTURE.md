# KiteTorrent Architecture

## High-Level Split

- **Rust Core (`core/` -> `libkitetorrent_core.so`):** Handles all BitTorrent protocol logic (`librqbit`), async networking (`tokio`), input validation, disk I/O, and diagnostics. Security and robustness fixes to `librqbit` live in [`core/vendor`](../core/vendor/README.md). Zero GC pauses in the hot path.
- **FFI Boundary (`UniFFI`):** Generates type-safe Kotlin bindings directly from Rust definitions. Zero manual JNI pointer arithmetic.
- **Android Layer (`android/`):** Native Kotlin + Jetpack Compose UI, `magnet:` / `.torrent` intent filters, `Transfers` (owns the engine, queue, and seeding policy), `TorrentForegroundService` (`dataSync` + Android 15 `onTimeout()`), `TransferPolicy` (network, battery, and VPN rules), `ResumeJobService`, `MediaStore` export, and `FileProvider` open/share.

## Runtime Lifecycle (Zero Idle Drain)

1. **Idle:** Rust `Tokio` runtime is stopped. Zero active foreground services, zero wake locks, zero DHT traffic.
2. **Browsing:** Opening the app loads saved torrents in an offline engine that opens no sockets, then shuts it down.
3. **Active:** Every torrent is added or restored paused. `Transfers` records which ones the user wants, starts `TorrentForegroundService`, brings the engine online, and resumes up to the concurrency limit in queue order. All engine calls run on one serial thread. Locks are held only while transfers or exports run.
4. **Blocked:** On a metered network (Wi-Fi only), low battery, or a missing VPN, the engine closes. The queue is persisted and `ResumeJobService` restarts it when conditions allow, or posts a notification if Android refuses a background start.
5. **Complete / Paused / Timeout:** Flushes resume state, shuts down `Tokio`, releases locks, and stops the Foreground Service. Downloads with no progress for 30 minutes pause, and seeding ends after 2 hours or a ratio of 2.

## Storage Strategy (Zero `code 13` Errors)

- **Active I/O:** App-specific external storage (`context.getExternalFilesDir(null)`), giving Rust fast direct POSIX random-access writes on every Android version without `MANAGE_EXTERNAL_STORAGE`.
- **Layout:** Each torrent gets its own folder named after its info hash. Free space is checked before adding and exporting.
- **User Export:** One-tap (or auto-on-complete) copy of every selected file, with its folders, to `Downloads/KiteTorrent/` via `MediaStore`. Files already exported are skipped.
- **Open / Share:** `FileProvider` URI with `FLAG_GRANT_READ_URI_PERMISSION`.

## Planned Release Flags

- Rust: `opt-level = "s"`, `lto = "thin"`, `codegen-units = 1`, `strip = "symbols"`, `panic = "abort"`
- Android: `arm64-v8a` primary ABI for release, R8 shrinking enabled, 16 KB ELF page-size alignment for Android 15+ devices.
