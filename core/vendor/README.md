# Vendored librqbit

`librqbit` and `librqbit-tracker-comms` 9.1.0 from <https://github.com/ikatson/rqbit>,
licensed under Apache-2.0 (see `../../LICENSE`). They are modified for KiteTorrent.
Examples, the web UI, test resources and the build script were removed.

## Changes

| Area | Files | Change |
|---|---|---|
| Input validation | `kite.rs`, `torrent_state/mod.rs` | Reject invalid piece lengths, missing piece hashes, oversized totals and file counts. Sanitize and de-duplicate file names. |
| Magnet metadata | `peer_info_reader/mod.rs`, `dht_utils.rs` | No panic on out-of-order pieces. 10 MiB cap, 45 s per-peer timeout, at most 16 peers queried at once. |
| Tracker policy | `librqbit-tracker-comms/src/*`, `session.rs` | Block non-public addresses, UDP trackers behind a proxy, and HTTPS when TLS is unavailable. At most 50 trackers. |
| Tracker limits | `tracker_comms.rs` | 30 s HTTP timeout, 1 MiB response cap, clamped announce intervals. |
| Privacy | `session.rs`, `stream_connect.rs` | Private torrents never get extra trackers. Magnets that name trackers skip extras until resolved. Proxy URLs stay out of errors. |
| Peers | `torrent_state/live/mod.rs` | Filter peers by address. Apply the configured keep-alive. |
| Peer encryption | `mse.rs`, `kite.rs`, `stream_connect.rs`, `peer_connection.rs`, `dht_utils.rs`, `peer_info_reader/mod.rs`, `error.rs`, `session.rs`, `Cargo.toml` | MSE/PE with `num-bigint`. In Auto mode outgoing connections try plaintext, reconnect with encryption if refused, and remember peers that needed it. Silent peers and peers that refused both are not retried, and magnet lookups try fresh peers before retries. Incoming connections accept both and prefer an encrypted handshake with plaintext data. Require allows only RC4; Off allows only plaintext. |
| Lifecycle | `torrent_state/mod.rs`, `session.rs` | Honor pause and resume during the file check. Restore paused. Fall back when the saved DHT port is taken. |
| Persistence | `session_persistence/json.rs`, `session.rs` | Move a damaged `session.json` aside and skip entries that can't be restored. |
| Storage | `storage/filesystem/fs.rs` | Open file handles on demand, at most 64 per torrent. |

## Maintenance

Encryption is tested from `core/src/tests.rs` and `scripts/mse-interop.py`.

`cargo audit` does not check path dependencies. Watch upstream advisories for librqbit,
and re-apply or drop these patches when upgrading.
