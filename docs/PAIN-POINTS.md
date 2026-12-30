# Pain Points & Engineering Fixes

KiteTorrent is designed around real failure modes seen in existing Android torrent clients, paired with concrete fixes and verification checks.

| Pain Point | Why Existing Apps Fail | KiteTorrent Fix | Verification |
| --- | --- | --- | --- |
| **`Permission denied, code 13` (`EACCES`)** | Android 11+ Scoped Storage blocks direct POSIX writes to shared folders; Google Play strips `MANAGE_EXTERNAL_STORAGE` | Download to app-specific external storage (`getExternalFilesDir()`), where Rust gets full POSIX random-access I/O with zero dangerous permissions | Fresh install on Android 14/15 with no storage permissions granted completes a download cleanly |
| **Slow SAF / `DocumentFile` writes** | Random piece seeks through `ParcelFileDescriptor` hurt throughput and spike CPU | Never run piece I/O through SAF; export completed files once via `MediaStore` to `Downloads/KiteTorrent/` | Disk throughput matches direct POSIX I/O |
| **Ghost battery drain** | DHT UDP chatter, trackers, and `WifiLock`/`WakeLock` stay alive after completion | Stop `Tokio` runtime, release locks, and stop Foreground Service completely when active downloads hit 0 | `dumpsys power` and `dumpsys activity services` show 0 services and 0 locks 10 min after finish |
| **Android 15 6-hour kill / ANR** | `dataSync` Foreground Service hits cumulative 6h/24h budget | Handle `Service.onTimeout()` to flush state atomically, pause cleanly, release locks, and post a resumable notification | Simulate timeout event; zero ANR, instant resume |
| **Corrupt resume state on force-kill** | Unflushed metadata forces slow multi-GB re-hash | Atomic session state persistence inside app storage | `adb shell am force-stop` mid-download resumes cleanly |
| **Silent `0 B/s` / `0/0 peers`** | Mobile CGNAT, blocked UDP, dead trackers, or metered disconnects show nothing actionable | Surface `diagnostic_hint` from Rust engine events (DHT nodes, tracker state, network type, disk space) | Block tracker or toggle airplane mode; plain-English status appears |
| **Legacy C++ / JNI bloat** | `libtorrent` + SWIG/JNI (`libtorrent4j`) + legacy Java UI | Pure Rust (`librqbit` + `tokio`) + `UniFFI` safe Kotlin bindings + Jetpack Compose | Release APK size, cold start, RSS memory |
| **Cluttered multi-file & open flow** | Buried menus; hard to pick one file or preview video | Magnet bottom sheet with file checkboxes, `FileProvider` tap-to-open, optional `127.0.0.1` HTTP range streaming | Tap `magnet:` link -> pick 1 file -> open in VLC |
