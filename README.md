# KiteTorrent

> A tiny, ad-free, open-source Android torrent client powered by **Rust (`librqbit 9.1.0` + `rustls` + `UniFFI 0.33.0`)** and **Kotlin / Jetpack Compose**.

KiteTorrent solves real mobile torrent failures without bloat, ads, or dangerous storage permissions:

1. **Zero `Permission denied, code 13` (`EACCES`) crashes** — downloads run with full POSIX random-access speed in app-specific storage (`getExternalFilesDir()`), with clean `1 MB`-buffered `MediaStore` export to `Downloads/KiteTorrent/`. No `MANAGE_EXTERNAL_STORAGE` required.
2. **Zero idle battery drain** — the Rust `Tokio` runtime, Wi-Fi/Wake locks, and Foreground Service shut down completely when nothing is actively downloading. Optional **Wi-Fi only** and **low-battery (15%)** auto-pause included.
3. **Max-throttle defaults & plain-English diagnostics** — unlimited speed caps by default with live runtime rate-limit sliders, `250` peers/torrent, `max_request_window: 256`, `TCP + µTP`, DHT + persistence, PeX (`ut_pex`), LSD, UPnP, optional IPv4-only & `socks5://` proxy, and human-readable peer/DHT/storage hints.

---

## Engine Notes (Honest Scope)

Powered by **`librqbit 9.1.0`** with pure-Rust TLS (`rustls` + `rustls-platform-verifier`, zero OpenSSL):
- **Supported:** TCP + µTP, DHT (persistent), PeX (`ut_pex`), LSD, UPnP, fastresume, live runtime download/upload rate limits, selective file download, IPv4-only mode, `socks5://` proxy.
- **Not in `librqbit 9.1.0`:** MSE/PE peer protocol obfuscation, NAT-PMP/PCP, WebSeeds (BEP 19).

---

## Project Layout

```text
KiteTorrent/
├── .github/workflows/ci.yml    # Clippy, unit tests, and rustsec cargo audit
├── docs/
│   ├── PAIN-POINTS.md          # Failure modes & verified engineering fixes
│   ├── ARCHITECTURE.md         # System architecture, lifecycle, UniFFI contract
│   ├── BENCHMARKS.md           # Measured Ubuntu ISO benchmarks vs LibreTorrent
│   └── SECURITY-AUDIT.md       # Source, Manifest, ELF & APK audit report
├── core/                       # Pure Rust engine (librqbit + tokio + rustls + uniffi)
├── android/                    # Native Kotlin + Jetpack Compose shell
└── scripts/
    └── build-android-core.sh   # cargo-ndk (16 KB aligned) + uniffi-bindgen helper
```

## Building from Source

Prerequisites:
- Rust Android targets: `rustup target add aarch64-linux-android x86_64-linux-android`
- `cargo-ndk`: `cargo install cargo-ndk`
- Android NDK `r27+` (for modern Rust and 16 KB page-size alignment on Android 15+)
- JDK 17 or 21

```bash
cd core && cargo clippy --all-targets -- -D warnings && cargo test
cd .. && ANDROID_NDK_HOME="$HOME/Android/Sdk/ndk/27.2.12479018" ./scripts/build-android-core.sh
```

### Release Signing (Before Public Distribution)

Copy `android/keystore.properties.example` to `android/keystore.properties` (gitignored) or pass `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` via CI secrets. When unset, release builds fall back to the local debug key with a warning for on-device testing only.

## Legal Notice

KiteTorrent is a general-purpose BitTorrent client. All demos, tests, benchmarks, and screenshots in this repository use only legal, freely distributable content (such as Ubuntu Linux ISOs and Blender Open Movies).

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
