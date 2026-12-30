# Benchmarks (Measured on Physical Hardware)

- **Device:** Samsung Galaxy Tab A9+ (`SM_X216B`, `arm64-v8a`, Android 16 / `BP2A.250605.031.A3`)
- **Test Asset:** Official `ubuntu-24.04.3-desktop-amd64.iso` (`6.35 GB`, legal Linux ISO from `releases.ubuntu.com`)
- **Date:** 2026-12-30

| Metric | LibreTorrent `4.2.1` (`arm64-v8a`) | KiteTorrent `v0.1.0` (`arm64-v8a`) | Notes |
| --- | --- | --- | --- |
| Release APK size (`arm64-v8a`) | `22 MB` | **`8.0 MB`** | **2.75× smaller** (pure Rust + `rustls`, R8-minified, zero OpenSSL) |
| Cold start (`am start -W` `TotalTime`) | `1,340 ms` | **`458 ms`** | **2.93× faster** |
| Idle RAM (`TOTAL PSS`) | **`39.8 MB`** | `64.7 MB` | Classic Views vs Jetpack Compose runtime overhead |
| Active RAM (`TOTAL PSS`, Ubuntu ISO) | `153.9 MB` | **`85.6 MB`** | **1.80× less RAM** under active transfer |
| Observed early download ramp | `675 KB/s` (`11/200` peers, `8.39 MB` @ 20s) | **`21.5 MB/s`** (`87` peers, `224.3 MB` @ 8s) | Single-run snapshot; run 3× 60s medians for final published chart |
| Ubuntu 24.04.3 ISO (`6.35 GB`) completed | Stopped after snapshot | **100% (~6 min)** | Verified `ubuntu-24.04.3-desktop-amd64.iso` (`5.9 GiB`) on disk |
| Idle foreground services (0 active) | `1` (`TorrentService`, `isForeground=true`) | **`0`** | Engine & service shut down automatically |
| Held wake locks when idle | `0` | `0` | Verified via `dumpsys power` |
| Storage permission (`MANAGE_EXTERNAL_STORAGE`) | Needed outside `Downloads/` (stripped on Play Store) | **None required** | Zero `code 13` (`EACCES`) on all builds |

## Raw Verification Commands

```bash
adb shell am start -W -n <pkg>/.MainActivity
adb shell dumpsys meminfo <pkg>
adb shell dumpsys activity services <pkg>
adb shell dumpsys power | awk '/^Wake Locks: size=/,/^Suspend Blockers:/'
```
