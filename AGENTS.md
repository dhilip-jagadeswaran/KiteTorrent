# KiteTorrent — Rust & Android Engineering Rules

Follow these best practices in every commit to `KiteTorrent`:

## 1. Rust Core (`core/`)
- **No panics across FFI:** Never use `.unwrap()` or `.expect()` on runtime state or external input (`magnet:`, `.torrent`, filesystem, network). Return `Result<T, KiteError>` with a clear `ErrorKind`. (Note: existing `Mutex::lock()` calls should handle poisoning gracefully instead of panicking.)
- **Keep the FFI surface coarse-grained:** Pass plain `uniffi::Record` / `uniffi::Enum` snapshots; never expose internal `librqbit` or `tokio` types across `UniFFI`.
- **Bounded async runtime:** Cap Tokio worker threads (2 workers on mobile) so the engine stays gentle on battery and memory.
- **Deterministic shutdown:** `shutdown()` must stop the `librqbit` session, flush resume state, drop the Tokio runtime, and clear in-memory maps so zero threads or sockets linger when idle.
- **Clippy & formatting:** Run `cargo fmt --check` and `cargo clippy --all-targets -- -D warnings` before committing.
- **Release binary hygiene:** Keep `opt-level = "s"`, `lto = "thin"`, `codegen-units = 1`, `strip = "symbols"`, `panic = "abort"`, and link Android `.so` files with `-Wl,-z,max-page-size=16384` (Android 15+ 16 KB page-size alignment).
- **Avoid heavy unnecessary features:** Audit new crates in `Cargo.toml` for mobile binary size, TLS backend duplication, and MSRV compatibility (`rustc 1.96+`).

## 2. Android Layer (`android/`)
- **Zero `MANAGE_EXTERNAL_STORAGE`:** Active downloads always stay in `getExternalFilesDir(null)` (fast direct POSIX I/O, zero `code 13` / `EACCES`). Export finished files via `MediaStore` to `Downloads/KiteTorrent/` and open via `FileProvider`.
- **Android 14/15+ Foreground Service:** Use `foregroundServiceType="dataSync"`, implement `Service.onTimeout()` to flush state and pause cleanly before ANR, and call `stopForeground()` + `stopSelf()` when no active transfers remain.
- **Radio & battery hygiene:** Acquire `WifiLock`/partial `WakeLock` only during active transfers; pause on metered networks when Wi-Fi-only is enabled.
- **Throttled UI snapshots:** Poll/push at `1 Hz` when the Compose UI is visible, `0.33 Hz` in background notifications only, and `0 Hz` when idle.

## 3. Security, Trust & Legal Hygiene
- **Zero ads, zero telemetry, zero hidden network calls.**
- **Legal test assets only:** Use Ubuntu ISOs, Arch ISOs, or Blender Open Movies in tests, benchmarks, screenshots, README, and demos.
