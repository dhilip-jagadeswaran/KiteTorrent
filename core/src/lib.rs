#[cfg(target_os = "android")]
mod android_tls;
mod diagnostics;
mod error;

use std::collections::HashSet;
use std::num::NonZeroU32;
use std::path::PathBuf;
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Duration;

use librqbit::api::TorrentIdOrHash;
use librqbit::dht::DhtPersistenceConfig;
use librqbit::limits::LimitsConfig;
use librqbit::{
    AddTorrent, AddTorrentOptions, AddTorrentResponse, ConnectionOptions, DhtSessionConfig,
    ListenerMode, ListenerOptions, PeerConnectionOptions, Session, SessionOptions,
    SessionPersistenceConfig,
};
use tokio::runtime::{Builder, Runtime};
use url::Url;

/// Supplemental public trackers used automatically for non-private torrents.
/// `librqbit` skips `SessionOptions::trackers` when `info.private == true`.
const DEFAULT_PUBLIC_TRACKERS: &[&str] = &[
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://explodie.org:6969/announce",
    "udp://tracker.dler.org:6969/announce",
    "udp://open.demonii.com:1337/announce",
    "udp://exodus.desync.com:6969/announce",
];

const CLIENT_NAME_AND_VERSION: &str = "KiteTorrent 0.1.3";
const MIN_PEER_LIMIT: usize = 20;
const MAX_PEER_LIMIT: usize = 500;
const MAX_MAGNET_URI_LEN: usize = 16 * 1024;
const MAX_TORRENT_BYTES: usize = 512 * 1024;

pub use error::{ErrorKind, KiteError};

uniffi::setup_scaffolding!();

fn lock_unpoisoned<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    match mutex.lock() {
        Ok(guard) => guard,
        Err(poisoned) => poisoned.into_inner(),
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TransportMode {
    TcpAndUtp,
    TcpOnly,
    UtpOnly,
}

impl TransportMode {
    fn to_listener_mode(self) -> ListenerMode {
        match self {
            TransportMode::TcpAndUtp => ListenerMode::TcpAndUtp,
            TransportMode::TcpOnly => ListenerMode::TcpOnly,
            TransportMode::UtpOnly => ListenerMode::UtpOnly,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct EngineConfig {
    pub download_dir: String,
    pub state_dir: String,
    pub enable_dht: bool,
    pub stop_seeding_on_complete: bool,
    pub enable_lsd: bool,
    pub enable_upnp: bool,
    pub transport_mode: TransportMode,
    pub ipv4_only: bool,
    pub peer_limit: u32,
    pub download_limit_bps: u32,
    pub upload_limit_bps: u32,
    pub proxy_url: Option<String>,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum TorrentState {
    Initializing,
    FetchingMetadata,
    Downloading,
    Paused,
    Seeding,
    Completed,
    Error { message: String },
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct TorrentFile {
    pub index: u32,
    pub path: String,
    pub size_bytes: u64,
    pub selected: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct TorrentSnapshot {
    pub id: String,
    pub name: String,
    pub state: TorrentState,
    pub total_bytes: u64,
    pub downloaded_bytes: u64,
    pub uploaded_bytes: u64,
    pub download_bps: u64,
    pub upload_bps: u64,
    pub connected_peers: u32,
    pub dht_nodes: u32,
    pub primary_file_path: Option<String>,
    pub diagnostic_hint: Option<String>,
}

#[uniffi::export(callback_interface)]
pub trait EngineListener: Send + Sync {
    fn on_snapshots(&self, items: Vec<TorrentSnapshot>);
    fn on_completed(&self, id: String);
}

struct EngineInner {
    runtime: Arc<Runtime>,
    session: Arc<Session>,
}

#[derive(uniffi::Object)]
pub struct KiteEngine {
    inner: Mutex<Option<EngineInner>>,
    enable_dht: bool,
    stop_seeding_on_complete: bool,
}

fn validate_proxy_url(raw: Option<String>) -> Result<Option<String>, KiteError> {
    let Some(value) = raw else {
        return Ok(None);
    };
    let trimmed = value.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    let parsed =
        Url::parse(trimmed).map_err(|_| KiteError::invalid_input("Invalid proxy URL format"))?;
    if !parsed.scheme().eq_ignore_ascii_case("socks5") {
        return Err(KiteError::invalid_input(
            "Only socks5:// proxy URLs are supported",
        ));
    }
    if parsed.host_str().is_none() {
        return Err(KiteError::invalid_input("Proxy URL must include a host"));
    }
    Ok(Some(trimmed.to_string()))
}

impl KiteEngine {
    /// Clone Arcs out of the short-lived lock so blocking operations never stall `snapshots()`.
    fn handles(&self) -> Result<(Arc<Runtime>, Arc<Session>), KiteError> {
        let guard = lock_unpoisoned(&self.inner);
        let inner = guard.as_ref().ok_or_else(KiteError::engine_stopped)?;
        Ok((Arc::clone(&inner.runtime), Arc::clone(&inner.session)))
    }

    fn add_torrent_inner(
        &self,
        add: AddTorrent<'_>,
        selected_files: Option<Vec<u32>>,
        err_prefix: &str,
    ) -> Result<String, KiteError> {
        let (rt, session) = self.handles()?;
        let add_opts = AddTorrentOptions {
            overwrite: false,
            only_files: selected_files.map(|v| v.into_iter().map(|i| i as usize).collect()),
            ..Default::default()
        };

        let resp = rt
            .block_on(session.add_torrent(add, Some(add_opts)))
            .map_err(|e| KiteError::new(ErrorKind::NetworkError, format!("{err_prefix}: {e}")))?;

        let handle = match resp {
            AddTorrentResponse::Added(_, handle)
            | AddTorrentResponse::AlreadyManaged(_, handle) => handle,
            AddTorrentResponse::ListOnly(_) => {
                return Err(KiteError::invalid_input("Unexpected list-only response"));
            }
        };

        Ok(handle.info_hash().as_string())
    }
}

fn pick_primary_file_index(sizes: &[u64]) -> Option<usize> {
    sizes
        .iter()
        .enumerate()
        .max_by_key(|(_, len)| **len)
        .map(|(idx, _)| idx)
}

#[uniffi::export]
impl KiteEngine {
    #[uniffi::constructor]
    pub fn new(config: EngineConfig) -> Result<Arc<Self>, KiteError> {
        let download_dir = PathBuf::from(&config.download_dir);
        let state_dir = PathBuf::from(&config.state_dir);

        std::fs::create_dir_all(&download_dir)
            .map_err(|e| KiteError::storage(format!("Cannot create download dir: {e}")))?;
        std::fs::create_dir_all(&state_dir)
            .map_err(|e| KiteError::storage(format!("Cannot create state dir: {e}")))?;

        let proxy_url = validate_proxy_url(config.proxy_url)?;
        let use_proxy = proxy_url.is_some();
        let peer_limit = (config.peer_limit as usize).clamp(MIN_PEER_LIMIT, MAX_PEER_LIMIT);
        let enable_tcp = config.transport_mode != TransportMode::UtpOnly;

        let runtime = Arc::new(
            Builder::new_multi_thread()
                .worker_threads(2)
                .thread_name("kite-rt")
                .enable_all()
                .build()
                .map_err(|e| {
                    KiteError::new(ErrorKind::NetworkError, format!("Runtime init failed: {e}"))
                })?,
        );

        // When a SOCKS5 proxy is active, disable direct UDP/LAN/inbound transports to prevent IP leaks.
        let trackers: HashSet<Url> = if use_proxy {
            HashSet::new()
        } else {
            DEFAULT_PUBLIC_TRACKERS
                .iter()
                .filter_map(|u| Url::parse(u).ok())
                .collect()
        };
        let enable_dht = config.enable_dht && !use_proxy;

        let opts = SessionOptions {
            fastresume: true,
            trackers,
            client_name_and_version: Some(CLIENT_NAME_AND_VERSION.to_string()),
            disable_local_service_discovery: !config.enable_lsd || use_proxy,
            ipv4_only: config.ipv4_only,
            ratelimits: LimitsConfig {
                download_bps: NonZeroU32::new(config.download_limit_bps),
                upload_bps: NonZeroU32::new(config.upload_limit_bps),
            },
            listen: if use_proxy {
                None
            } else {
                Some(ListenerOptions {
                    mode: config.transport_mode.to_listener_mode(),
                    enable_upnp_port_forwarding: config.enable_upnp,
                    ipv4_only: config.ipv4_only,
                    ..Default::default()
                })
            },
            connect: Some(ConnectionOptions {
                enable_tcp,
                proxy_url,
                peer_opts: Some(PeerConnectionOptions {
                    connect_timeout: Some(Duration::from_secs(5)),
                    read_write_timeout: Some(Duration::from_secs(30)),
                    keep_alive_interval: Some(Duration::from_secs(60)),
                    max_request_window: Some(256),
                }),
            }),
            peer_limit: Some(peer_limit),
            dht: if enable_dht {
                Some(DhtSessionConfig {
                    persistence: Some(DhtPersistenceConfig {
                        config_filename: Some(state_dir.join("dht.json")),
                        ..Default::default()
                    }),
                    ..Default::default()
                })
            } else {
                None
            },
            persistence: Some(SessionPersistenceConfig::Json {
                folder: Some(state_dir),
            }),
            ..Default::default()
        };

        let session = runtime
            .block_on(Session::new_with_opts(download_dir, opts))
            .map_err(|e| {
                KiteError::new(ErrorKind::NetworkError, format!("Session init failed: {e}"))
            })?;

        Ok(Arc::new(Self {
            inner: Mutex::new(Some(EngineInner { runtime, session })),
            enable_dht,
            stop_seeding_on_complete: config.stop_seeding_on_complete,
        }))
    }

    /// Live runtime update of global bandwidth caps (0 = unlimited). No restart required.
    pub fn set_rate_limits(&self, download_bps: u32, upload_bps: u32) -> Result<(), KiteError> {
        let (_, session) = self.handles()?;
        session
            .ratelimits
            .set_download_bps(NonZeroU32::new(download_bps));
        session
            .ratelimits
            .set_upload_bps(NonZeroU32::new(upload_bps));
        Ok(())
    }

    pub fn add_magnet(
        &self,
        uri: String,
        selected_files: Option<Vec<u32>>,
    ) -> Result<String, KiteError> {
        let trimmed = uri.trim();
        if trimmed.len() > MAX_MAGNET_URI_LEN {
            return Err(KiteError::invalid_input("Magnet URI exceeds 16 KB limit"));
        }
        let is_magnet = trimmed
            .get(..8)
            .is_some_and(|prefix| prefix.eq_ignore_ascii_case("magnet:?"));
        if !is_magnet {
            return Err(KiteError::invalid_input("URI must start with magnet:?"));
        }
        self.add_torrent_inner(
            AddTorrent::from_url(trimmed),
            selected_files,
            "add_magnet failed",
        )
    }

    pub fn add_torrent_bytes(
        &self,
        data: Vec<u8>,
        selected_files: Option<Vec<u32>>,
    ) -> Result<String, KiteError> {
        if data.is_empty() {
            return Err(KiteError::invalid_input("Empty .torrent payload"));
        }
        if data.len() > MAX_TORRENT_BYTES {
            return Err(KiteError::invalid_input(
                ".torrent payload exceeds 512 KB limit",
            ));
        }
        self.add_torrent_inner(
            AddTorrent::from_bytes(data),
            selected_files,
            "Invalid .torrent file",
        )
    }

    pub fn pause(&self, id: String) -> Result<(), KiteError> {
        let (rt, session) = self.handles()?;
        let parsed = TorrentIdOrHash::parse(&id).map_err(|_| KiteError::not_found(&id))?;
        let handle = session
            .get(parsed)
            .ok_or_else(|| KiteError::not_found(&id))?;

        match rt
            .block_on(async {
                tokio::time::timeout(Duration::from_secs(10), session.pause(&handle)).await
            })
            .map_err(|_| KiteError::new(ErrorKind::NetworkError, "Pause timed out"))?
        {
            Ok(()) => Ok(()),
            Err(e) if e.to_string().to_lowercase().contains("already paused") => Ok(()),
            Err(e) => Err(KiteError::new(
                ErrorKind::NetworkError,
                format!("Pause failed: {e}"),
            )),
        }
    }

    pub fn resume(&self, id: String) -> Result<(), KiteError> {
        let (rt, session) = self.handles()?;
        let parsed = TorrentIdOrHash::parse(&id).map_err(|_| KiteError::not_found(&id))?;
        let handle = session
            .get(parsed)
            .ok_or_else(|| KiteError::not_found(&id))?;

        match rt
            .block_on(async {
                tokio::time::timeout(Duration::from_secs(10), session.unpause(&handle)).await
            })
            .map_err(|_| KiteError::new(ErrorKind::NetworkError, "Resume timed out"))?
        {
            Ok(()) => Ok(()),
            Err(e) if e.to_string().to_lowercase().contains("already live") => Ok(()),
            Err(e) => Err(KiteError::new(
                ErrorKind::NetworkError,
                format!("Resume failed: {e}"),
            )),
        }
    }

    pub fn remove(&self, id: String, delete_files: bool) -> Result<(), KiteError> {
        let (rt, session) = self.handles()?;
        let parsed = TorrentIdOrHash::parse(&id).map_err(|_| KiteError::not_found(&id))?;

        rt.block_on(session.delete(parsed, delete_files))
            .map_err(|e| KiteError::new(ErrorKind::NetworkError, format!("Remove failed: {e}")))
    }

    pub fn list_files(&self, id: String) -> Result<Vec<TorrentFile>, KiteError> {
        let (_, session) = self.handles()?;
        let parsed = TorrentIdOrHash::parse(&id).map_err(|_| KiteError::not_found(&id))?;
        let handle = session
            .get(parsed)
            .ok_or_else(|| KiteError::not_found(&id))?;

        let only_files = handle.only_files();
        let files = handle
            .with_metadata(|meta| {
                meta.file_infos
                    .iter()
                    .enumerate()
                    .map(|(idx, f)| TorrentFile {
                        index: idx as u32,
                        path: f.relative_filename.to_string_lossy().into_owned(),
                        size_bytes: f.len,
                        selected: only_files.as_ref().is_none_or(|sel| sel.contains(&idx)),
                    })
                    .collect()
            })
            .unwrap_or_default();

        Ok(files)
    }

    pub fn snapshots(&self) -> Vec<TorrentSnapshot> {
        let Ok((rt, session)) = self.handles() else {
            return Vec::new();
        };

        let dht_nodes = session
            .get_dht()
            .map(|dht| {
                let s = dht.stats();
                (s.routing_table_size + s.routing_table_size_v6) as u32
            })
            .unwrap_or(0);

        let (out, to_stop_seeding) = session.with_torrents(|torrents| {
            let mut list = Vec::new();
            let mut stop_list = Vec::new();
            for (_, handle) in torrents {
                let id_str = handle.info_hash().as_string();
                let stats = handle.stats();

                let (state, state_label, err_msg) = match stats.state {
                    librqbit::TorrentStatsState::Initializing { paused } => {
                        if paused {
                            (TorrentState::Paused, "Paused", None)
                        } else {
                            (TorrentState::Initializing, "Initializing", None)
                        }
                    }
                    librqbit::TorrentStatsState::Live => {
                        if stats.finished {
                            if self.stop_seeding_on_complete {
                                stop_list.push(handle.clone());
                                (TorrentState::Completed, "Completed", None)
                            } else {
                                (TorrentState::Seeding, "Seeding", None)
                            }
                        } else {
                            (TorrentState::Downloading, "Downloading", None)
                        }
                    }
                    librqbit::TorrentStatsState::Paused => {
                        if stats.finished {
                            (TorrentState::Completed, "Completed", None)
                        } else {
                            (TorrentState::Paused, "Paused", None)
                        }
                    }
                    librqbit::TorrentStatsState::Error => {
                        let msg = stats
                            .error
                            .clone()
                            .unwrap_or_else(|| "Unknown error".to_string());
                        (
                            TorrentState::Error {
                                message: msg.clone(),
                            },
                            "Error",
                            Some(msg),
                        )
                    }
                };

                let (download_bps, upload_bps, connected_peers) = match stats.live.as_ref() {
                    Some(live) => (
                        live.download_speed.as_bytes(),
                        live.upload_speed.as_bytes(),
                        live.snapshot.peer_stats.live,
                    ),
                    None => (0, 0, 0),
                };

                let primary_file_path = if stats.finished {
                    let base = handle.output_folder().to_path_buf();
                    handle
                        .with_metadata(|meta| {
                            let sizes: Vec<u64> = meta.file_infos.iter().map(|f| f.len).collect();
                            pick_primary_file_index(&sizes).and_then(|idx| {
                                meta.file_infos.get(idx).map(|f| {
                                    base.join(&f.relative_filename)
                                        .to_string_lossy()
                                        .into_owned()
                                })
                            })
                        })
                        .ok()
                        .flatten()
                } else {
                    None
                };

                let diagnostic_hint = diagnostics::build_diagnostic_hint(
                    state_label,
                    connected_peers,
                    download_bps,
                    self.enable_dht,
                    dht_nodes,
                    err_msg.as_deref(),
                );

                let name = handle
                    .name()
                    .unwrap_or_else(|| id_str.chars().take(12).collect());

                list.push(TorrentSnapshot {
                    id: id_str,
                    name,
                    state,
                    total_bytes: stats.total_bytes,
                    downloaded_bytes: stats.progress_bytes,
                    uploaded_bytes: stats.uploaded_bytes,
                    download_bps,
                    upload_bps,
                    connected_peers,
                    dht_nodes,
                    primary_file_path,
                    diagnostic_hint,
                });
            }
            (list, stop_list)
        });

        for handle in to_stop_seeding {
            let _ = rt.block_on(session.pause(&handle));
        }

        out
    }

    /// Clean shutdown to guarantee zero ghost background activity on Android.
    pub fn shutdown(&self) {
        let taken = lock_unpoisoned(&self.inner).take();
        if let Some(inner) = taken {
            inner.runtime.block_on(inner.session.stop());
            drop(inner.session);
            drop(inner.runtime);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!("kitetorrent_{tag}_{nanos}"))
    }

    fn test_config(base: &std::path::Path) -> EngineConfig {
        EngineConfig {
            download_dir: base.join("dl").to_string_lossy().into_owned(),
            state_dir: base.join("state").to_string_lossy().into_owned(),
            enable_dht: false,
            stop_seeding_on_complete: true,
            enable_lsd: false,
            enable_upnp: false,
            transport_mode: TransportMode::TcpAndUtp,
            ipv4_only: false,
            peer_limit: 250,
            download_limit_bps: 0,
            upload_limit_bps: 0,
            proxy_url: None,
        }
    }

    #[test]
    fn rejects_invalid_magnet_and_empty_bytes() {
        let base = temp_dir("validation");
        let engine = KiteEngine::new(test_config(&base)).unwrap();

        assert!(engine
            .add_magnet("https://example.com".into(), None)
            .is_err());
        assert!(engine
            .add_magnet(
                format!("magnet:?xt=urn:btih:{}", "a".repeat(MAX_MAGNET_URI_LEN)),
                None
            )
            .is_err());
        assert!(engine.add_torrent_bytes(Vec::new(), None).is_err());
        assert!(engine
            .add_torrent_bytes(vec![0u8; MAX_TORRENT_BYTES + 1], None)
            .is_err());
        assert!(engine.set_rate_limits(2_000_000, 500_000).is_ok());
        assert!(engine.set_rate_limits(0, 0).is_ok());
        engine.shutdown();
        let _ = std::fs::remove_dir_all(base);
    }

    #[test]
    fn proxy_mode_disables_dht_and_defaults_have_no_plaintext_http_trackers() {
        assert!(DEFAULT_PUBLIC_TRACKERS
            .iter()
            .all(|t| !t.starts_with("http://")));

        let base = temp_dir("proxy_leak");
        let mut cfg = test_config(&base);
        cfg.enable_dht = true;
        cfg.proxy_url = Some("socks5://127.0.0.1:9050".into());
        let engine = KiteEngine::new(cfg).unwrap();
        assert!(!engine.enable_dht);
        engine.shutdown();
        let _ = std::fs::remove_dir_all(base);
    }

    #[test]
    fn rejects_unsafe_proxy_schemes() {
        assert!(validate_proxy_url(None).unwrap().is_none());
        assert!(validate_proxy_url(Some("   ".into())).unwrap().is_none());
        assert!(validate_proxy_url(Some("http://127.0.0.1:8080".into())).is_err());
        assert!(validate_proxy_url(Some("file:///etc/passwd".into())).is_err());
        assert!(validate_proxy_url(Some("socks5://".into())).is_err());
        assert!(validate_proxy_url(Some("socks5://127.0.0.1:9050".into())).is_ok());
    }

    #[test]
    fn picks_largest_file_as_primary() {
        assert_eq!(pick_primary_file_index(&[]), None);
        assert_eq!(pick_primary_file_index(&[1024]), Some(0));
        // README.nfo (4 KB), main.mkv (2.5 GB), sample.mkv (50 MB)
        assert_eq!(
            pick_primary_file_index(&[4_096, 2_500_000_000, 50_000_000]),
            Some(1)
        );
    }

    fn minimal_valid_torrent_bytes() -> Vec<u8> {
        // Valid bencoded single-file torrent ("hello.txt", 5 bytes, 1 SHA-1 piece hash).
        let mut out = Vec::new();
        out.extend_from_slice(
            b"d4:infod6:lengthi5e4:name9:hello.txt12:piece lengthi16384e6:pieces20:",
        );
        out.extend_from_slice(&[0x11u8; 20]);
        out.extend_from_slice(b"ee");
        out
    }

    #[test]
    fn repeated_pause_resume_and_restart_keeps_torrent_state() {
        let base = temp_dir("pause_resume_journey");
        let cfg = test_config(&base);
        let engine = KiteEngine::new(cfg.clone()).unwrap();

        let id = engine
            .add_torrent_bytes(minimal_valid_torrent_bytes(), None)
            .unwrap();
        // Wait for initial metadata/file setup before hammering pause/resume.
        for _ in 0..40 {
            let s = engine.snapshots();
            if s.len() == 1 && !matches!(s[0].state, TorrentState::Initializing) {
                break;
            }
            std::thread::sleep(Duration::from_millis(25));
        }
        assert_eq!(engine.snapshots().len(), 1);

        // Rapid repeated pause + resume must never drop the torrent or error out.
        for _ in 0..10 {
            engine.pause(id.clone()).unwrap();
            let snaps_paused = engine.snapshots();
            assert_eq!(snaps_paused.len(), 1);
            assert!(
                !matches!(snaps_paused[0].state, TorrentState::Error { .. }),
                "error after pause: {:?}",
                snaps_paused[0].state
            );

            engine.resume(id.clone()).unwrap();
            let snaps_resumed = engine.snapshots();
            assert_eq!(snaps_resumed.len(), 1);
            assert!(
                !matches!(snaps_resumed[0].state, TorrentState::Error { .. }),
                "error after resume: {:?}",
                snaps_resumed[0].state
            );
        }

        // Pause -> full shutdown -> fresh engine restart must preserve the torrent (Android FGS cycle).
        engine.pause(id.clone()).unwrap();
        engine.shutdown();

        let restarted = KiteEngine::new(cfg).unwrap();
        let persisted = restarted.snapshots();
        assert_eq!(persisted.len(), 1);
        assert_eq!(persisted[0].id, id);

        // Immediate resume after cold restart (like ResumeAll after FGS shutdown) must succeed.
        restarted.resume(id.clone()).unwrap();
        let mut resumed_ok = false;
        for _ in 0..40 {
            let after_resume = restarted.snapshots();
            assert_eq!(after_resume.len(), 1);
            if !matches!(
                after_resume[0].state,
                TorrentState::Paused | TorrentState::Error { .. }
            ) {
                resumed_ok = true;
                break;
            }
            std::thread::sleep(Duration::from_millis(25));
        }
        assert!(resumed_ok, "torrent did not leave Paused after resume");

        let files = restarted.list_files(id.clone()).unwrap();
        assert_eq!(files.len(), 1);
        assert_eq!(files[0].path, "hello.txt");
        assert_eq!(files[0].size_bytes, 5);

        // Remove cleans up state completely.
        restarted.remove(id, true).unwrap();
        assert!(restarted.snapshots().is_empty());

        restarted.shutdown();
        let _ = std::fs::remove_dir_all(base);
    }

    #[test]
    fn operations_fail_cleanly_after_shutdown() {
        let base = temp_dir("shutdown");
        let engine = KiteEngine::new(test_config(&base)).unwrap();

        engine.shutdown();
        assert!(engine.snapshots().is_empty());
        assert!(engine.pause("0".into()).is_err());
        assert!(engine.resume("0".into()).is_err());
        assert!(engine.set_rate_limits(1000, 1000).is_err());
        let _ = std::fs::remove_dir_all(base);
    }
}
