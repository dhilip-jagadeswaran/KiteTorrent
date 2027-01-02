#[cfg(target_os = "android")]
mod android_tls;
mod diagnostics;
mod error;
mod input;

use std::collections::{HashMap, HashSet};
use std::net::SocketAddr;
use std::num::NonZeroU32;
use std::path::{Path, PathBuf};
use std::str::FromStr;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Duration;

use librqbit::api::TorrentIdOrHash;
use librqbit::dht::DhtPersistenceConfig;
use librqbit::kite::{Encryption, KitePolicy, TrackerPolicy};
use librqbit::limits::LimitsConfig;
use librqbit::{
    AddTorrent, AddTorrentOptions, AddTorrentResponse, ConnectionOptions, DhtSessionConfig, Id20,
    ListenerMode, ListenerOptions, ManagedTorrent, PeerConnectionOptions, Session, SessionOptions,
    SessionPersistenceConfig, TorrentMetadata,
};
use tokio::runtime::{Builder, Handle, Runtime};
use tokio::task::AbortHandle;
use url::Url;

use input::{ParsedMagnet, display_name, normalize_proxy, parse_magnet, parse_torrent};

/// Supplemental public trackers, used only for public torrents when enabled.
const DEFAULT_PUBLIC_TRACKERS: &[&str] = &[
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://explodie.org:6969/announce",
    "udp://tracker.dler.org:6969/announce",
    "udp://open.demonii.com:1337/announce",
    "udp://exodus.desync.com:6969/announce",
];

const CLIENT_NAME_AND_VERSION: &str = concat!("KiteTorrent ", env!("CARGO_PKG_VERSION"));
const MIN_PEER_LIMIT: usize = 20;
const MAX_PEER_LIMIT: usize = 500;
/// librqbit's limiter rejects requests larger than one second of budget.
const MIN_RATE_LIMIT: u32 = 32 * 1024;
const COMMAND_TIMEOUT: Duration = Duration::from_secs(10);
const MAGNET_TIMEOUT: Duration = Duration::from_secs(5 * 60);
const MAX_PENDING_MAGNETS: usize = 20;
const FREE_SPACE_RESERVE: u64 = 100 * 1024 * 1024;

pub use error::{ErrorKind, KiteError};
pub use input::TorrentPreview;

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

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum EncryptionMode {
    /// Plain connections first; encryption only for peers that need it.
    Auto,
    Require,
    Off,
}

impl EncryptionMode {
    fn to_core(self) -> Encryption {
        match self {
            EncryptionMode::Auto => Encryption::Auto,
            EncryptionMode::Require => Encryption::Require,
            EncryptionMode::Off => Encryption::Off,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct EngineConfig {
    pub download_dir: String,
    pub state_dir: String,
    /// Load saved torrents without opening any network connections.
    pub offline: bool,
    pub enable_dht: bool,
    pub enable_extra_trackers: bool,
    pub enable_lsd: bool,
    pub enable_upnp: bool,
    pub transport_mode: TransportMode,
    pub encryption_mode: EncryptionMode,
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
    pub absolute_path: String,
    pub size_bytes: u64,
    pub selected: bool,
    pub complete: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct TorrentSnapshot {
    pub id: String,
    pub name: String,
    pub state: TorrentState,
    /// Files are still being verified, so progress and completion are not known yet.
    pub checking: bool,
    pub total_bytes: u64,
    pub downloaded_bytes: u64,
    pub uploaded_bytes: u64,
    pub download_bps: u64,
    pub upload_bps: u64,
    pub connected_peers: u32,
    pub dht_nodes: u32,
    /// Largest selected file.
    pub primary_file_path: Option<String>,
    /// Number of selected files.
    pub file_count: u32,
    /// Set while a magnet link is still waiting for its metadata.
    pub pending_magnet: Option<String>,
    pub diagnostic_hint: Option<String>,
}

#[uniffi::export]
pub fn inspect_magnet(input: String) -> Result<TorrentPreview, KiteError> {
    Ok(parse_magnet(&input)?.preview())
}

#[uniffi::export]
pub fn inspect_torrent(data: Vec<u8>) -> Result<TorrentPreview, KiteError> {
    let parsed = parse_torrent(&data)?;
    let id = parsed.id.as_string();
    let summary = summarize(&parsed.meta, None);
    Ok(TorrentPreview {
        name: parsed
            .meta
            .info
            .name()
            .map(|n| display_name(&n))
            .filter(|n| !n.is_empty())
            .unwrap_or_else(|| id[..12].to_string()),
        id,
        total_bytes: Some(summary.bytes),
        file_count: Some(summary.count),
        is_private: parsed.meta.info.info().private,
        magnet_uri: None,
    })
}

/// Validates a proxy address and returns it normalized, or an empty string when unset.
#[uniffi::export]
pub fn validate_proxy_url(raw: String) -> Result<String, KiteError> {
    Ok(normalize_proxy(&raw)?.unwrap_or_default())
}

#[uniffi::export]
pub fn max_torrent_bytes() -> u32 {
    librqbit::kite::MAX_METADATA_BYTES as u32
}

struct Summary {
    primary: Option<PathBuf>,
    count: u32,
    bytes: u64,
}

fn summarize(meta: &TorrentMetadata, only: Option<&[usize]>) -> Summary {
    let only: Option<HashSet<usize>> = only.map(|o| o.iter().copied().collect());
    let mut best: Option<(usize, u64)> = None;
    let (mut count, mut bytes) = (0u32, 0u64);
    for (idx, f) in meta.file_infos.iter().enumerate() {
        if f.attrs.padding || only.as_ref().is_some_and(|o| !o.contains(&idx)) {
            continue;
        }
        count += 1;
        bytes = bytes.saturating_add(f.len);
        if best.is_none_or(|(_, len)| f.len > len) {
            best = Some((idx, f.len));
        }
    }
    Summary {
        primary: best.map(|(idx, _)| meta.file_infos[idx].relative_filename.clone()),
        count,
        bytes,
    }
}

/// Drops out-of-range and padding entries; an unusable selection falls back to everything.
fn usable_selection(meta: &TorrentMetadata, wanted: &[usize]) -> Option<Vec<usize>> {
    let mut picked: Vec<usize> = wanted
        .iter()
        .copied()
        .filter(|i| meta.file_infos.get(*i).is_some_and(|f| !f.attrs.padding))
        .collect();
    picked.sort_unstable();
    picked.dedup();
    (!picked.is_empty() && summarize(meta, Some(&picked)).bytes > 0).then_some(picked)
}

fn rate_limit(bps: u32) -> Option<NonZeroU32> {
    NonZeroU32::new(bps).map(|v| v.max(NonZeroU32::new(MIN_RATE_LIMIT).unwrap_or(v)))
}

fn parse_id(id: &str) -> Result<Id20, KiteError> {
    if id.len() != 40 {
        return Err(KiteError::not_found(id));
    }
    Id20::from_str(id).map_err(|_| KiteError::not_found(id))
}

fn engine_error(prefix: &str, detail: String) -> KiteError {
    let lower = detail.to_lowercase();
    let kind = if lower.contains("no space") || lower.contains("os error 28") {
        ErrorKind::DiskFull
    } else if lower.contains("error creating") || lower.contains("error opening") {
        ErrorKind::StorageError
    } else {
        ErrorKind::NetworkError
    };
    let hint = diagnostics::build_diagnostic_hint("Error", 0, 0, false, 0, Some(&detail));
    match kind {
        ErrorKind::DiskFull => KiteError::new(kind, hint.unwrap_or(detail)),
        _ => KiteError::new(kind, format!("{prefix}: {detail}")),
    }
}

fn already_exists() -> KiteError {
    KiteError::new(
        ErrorKind::AlreadyExists,
        "This torrent is already in your downloads",
    )
}

enum PendingStatus {
    Fetching(AbortHandle),
    Paused,
    Failed(String),
}

struct PendingMagnet {
    magnet: ParsedMagnet,
    status: PendingStatus,
    generation: u64,
}

struct Shared {
    session: Arc<Session>,
    rt: Handle,
    download_dir: PathBuf,
    offline: bool,
    enable_dht: bool,
    has_extra_trackers: bool,
    policy: KitePolicy,
    pending: Mutex<HashMap<Id20, PendingMagnet>>,
    generation: AtomicU64,
    /// Serializes adds and removes so a cancelled magnet can never slip in.
    commit: tokio::sync::Mutex<()>,
    last_progress: Mutex<HashMap<Id20, (u64, u64)>>,
}

impl Shared {
    fn folder_for(&self, id: Id20) -> PathBuf {
        self.download_dir.join(id.as_string())
    }

    fn get(&self, id: Id20) -> Result<Arc<ManagedTorrent>, KiteError> {
        self.session
            .get(TorrentIdOrHash::Hash(id))
            .ok_or_else(|| KiteError::not_found(&id.as_string()))
    }

    fn run<T>(
        &self,
        what: &str,
        fut: impl Future<Output = Result<T, String>>,
    ) -> Result<T, KiteError> {
        self.rt
            .block_on(async { tokio::time::timeout(COMMAND_TIMEOUT, fut).await })
            .map_err(|_| KiteError::new(ErrorKind::NetworkError, format!("{what} timed out")))?
            .map_err(|e| engine_error(&format!("{what} failed"), e))
    }

    /// Adds a torrent paused, in its own folder named after the info hash.
    async fn add_paused(
        &self,
        id: Id20,
        meta: &TorrentMetadata,
        only_files: Option<Vec<usize>>,
        peers: Vec<SocketAddr>,
    ) -> Result<(), KiteError> {
        if self.get(id).is_ok() {
            return Err(already_exists());
        }
        let folder = self.folder_for(id);
        let existed = folder.exists();
        let needed = summarize(meta, only_files.as_deref()).bytes;
        if !existed
            && let Some(free) = librqbit::kite::free_space(&self.download_dir)
            && needed.saturating_add(FREE_SPACE_RESERVE) > free
        {
            return Err(KiteError::new(
                ErrorKind::DiskFull,
                format!(
                    "Not enough storage: this download needs {} MB and {} MB is free",
                    needed / 1_000_000,
                    free / 1_000_000
                ),
            ));
        }
        let opts = AddTorrentOptions {
            paused: true,
            overwrite: true,
            only_files,
            sub_folder: Some(id.as_string()),
            initial_peers: Some(peers),
            ..Default::default()
        };
        let result = self
            .session
            .add_torrent(
                AddTorrent::from_bytes(meta.torrent_bytes.clone()),
                Some(opts),
            )
            .await;
        match result {
            Ok(AddTorrentResponse::Added(..)) => Ok(()),
            Ok(_) => Err(already_exists()),
            Err(e) => {
                if !existed {
                    let _ = std::fs::remove_dir_all(&folder);
                }
                Err(engine_error("Could not add torrent", format!("{e:#}")))
            }
        }
    }

    fn can_resolve(&self, magnet: &ParsedMagnet) -> bool {
        self.enable_dht
            || self.has_extra_trackers
            || magnet
                .trackers
                .iter()
                .any(|t| self.policy.trackers.allows(t))
            || magnet.peers.iter().any(|p| self.policy.peer_allowed(*p))
    }

    fn start_fetch(self: &Arc<Self>, magnet: ParsedMagnet) {
        let id = magnet.id;
        let generation = self.generation.fetch_add(1, Ordering::Relaxed);
        let mut pending = lock_unpoisoned(&self.pending);
        let this = Arc::clone(self);
        let job = magnet.clone();
        let task = self.rt.spawn(async move {
            let result = this.fetch(job, generation).await;
            let mut pending = lock_unpoisoned(&this.pending);
            if let Some(entry) = pending.get_mut(&id)
                && entry.generation == generation
            {
                match result {
                    Ok(()) => {
                        pending.remove(&id);
                    }
                    Err(KiteError::Engine { detail, .. }) => {
                        entry.status = PendingStatus::Failed(detail);
                    }
                }
            }
        });
        pending.insert(
            id,
            PendingMagnet {
                magnet,
                status: PendingStatus::Fetching(task.abort_handle()),
                generation,
            },
        );
    }

    async fn fetch(&self, magnet: ParsedMagnet, generation: u64) -> Result<(), KiteError> {
        let opts = AddTorrentOptions {
            list_only: true,
            sub_folder: Some(magnet.id.as_string()),
            initial_peers: Some(magnet.peers.clone()),
            ..Default::default()
        };
        let resolve = self
            .session
            .add_torrent(AddTorrent::from_url(magnet.to_uri(false)), Some(opts));
        let resolved = match tokio::time::timeout(MAGNET_TIMEOUT, resolve).await {
            Err(_) => {
                return Err(KiteError::new(
                    ErrorKind::NoSeeders,
                    "No peers sent this torrent's details within 5 minutes. Resume to try again.",
                ));
            }
            Ok(Err(e)) => return Err(engine_error("Could not load magnet link", format!("{e:#}"))),
            Ok(Ok(AddTorrentResponse::ListOnly(r))) => r,
            Ok(Ok(_)) => return Err(already_exists()),
        };
        let parsed = parse_torrent(&resolved.torrent_bytes)?;
        let only_files = usable_selection(&parsed.meta, &magnet.select_only);
        let mut peers = magnet.peers;
        peers.extend(resolved.seen_peers.into_iter().take(100));

        let _guard = self.commit.lock().await;
        let current = lock_unpoisoned(&self.pending)
            .get(&magnet.id)
            .is_some_and(|p| p.generation == generation);
        if !current {
            return Ok(());
        }
        self.add_paused(magnet.id, &parsed.meta, only_files, peers)
            .await?;
        lock_unpoisoned(&self.pending).remove(&magnet.id);
        Ok(())
    }

    /// Stops a fetch in progress. Returns false when `id` is not a pending magnet.
    fn stop_fetch(&self, id: Id20, forget: bool) -> bool {
        let _guard = self.rt.block_on(self.commit.lock());
        let mut pending = lock_unpoisoned(&self.pending);
        let Some(entry) = pending.get_mut(&id) else {
            return false;
        };
        if let PendingStatus::Fetching(task) = &entry.status {
            task.abort();
            entry.status = PendingStatus::Paused;
        }
        entry.generation = self.generation.fetch_add(1, Ordering::Relaxed);
        if forget {
            pending.remove(&id);
        }
        true
    }
}

#[derive(uniffi::Object)]
pub struct KiteEngine {
    inner: Mutex<Option<(Runtime, Arc<Shared>)>>,
    startup_warning: Option<String>,
}

fn tls_ready() -> bool {
    #[cfg(target_os = "android")]
    return android_tls::TLS_READY.load(Ordering::SeqCst);
    #[cfg(not(target_os = "android"))]
    true
}

impl KiteEngine {
    /// Clone out of the short-lived lock so blocking operations never stall `snapshots()`.
    fn shared(&self) -> Result<Arc<Shared>, KiteError> {
        lock_unpoisoned(&self.inner)
            .as_ref()
            .map(|(_, s)| Arc::clone(s))
            .ok_or_else(KiteError::engine_stopped)
    }

    fn start(config: EngineConfig, allow_local: bool) -> Result<Arc<Self>, KiteError> {
        let download_dir = PathBuf::from(&config.download_dir);
        let state_dir = PathBuf::from(&config.state_dir);

        std::fs::create_dir_all(&download_dir)
            .map_err(|e| KiteError::storage(format!("Cannot create download folder: {e}")))?;
        std::fs::create_dir_all(&state_dir)
            .map_err(|e| KiteError::storage(format!("Cannot create state folder: {e}")))?;

        let offline = config.offline;
        // A bad proxy must not hide saved torrents, but must never fall back to direct traffic.
        let proxy_url = if offline {
            None
        } else {
            normalize_proxy(config.proxy_url.as_deref().unwrap_or(""))?
        };
        let use_proxy = proxy_url.is_some();
        let direct = !offline && !use_proxy;
        let peer_limit = (config.peer_limit as usize).clamp(MIN_PEER_LIMIT, MAX_PEER_LIMIT);

        let runtime = Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("kite-rt")
            .enable_all()
            .build()
            .map_err(|e| {
                KiteError::new(ErrorKind::NetworkError, format!("Runtime init failed: {e}"))
            })?;

        // When a SOCKS5 proxy is active, disable direct UDP/LAN/inbound transports to prevent IP leaks.
        let trackers: HashSet<Url> = if direct && config.enable_extra_trackers {
            DEFAULT_PUBLIC_TRACKERS
                .iter()
                .filter_map(|u| Url::parse(u).ok())
                .collect()
        } else {
            HashSet::new()
        };
        let has_extra_trackers = !trackers.is_empty();
        let enable_dht = config.enable_dht && direct;
        let enable_lsd = config.enable_lsd && direct;
        let policy = KitePolicy {
            trackers: TrackerPolicy {
                block_local: !allow_local,
                block_udp: !direct,
                block_https: !tls_ready(),
            },
            allow_lan_peers: enable_lsd,
            restore_paused: true,
            encryption: config.encryption_mode.to_core(),
        };
        let damaged = state_dir.join(librqbit::kite::DAMAGED_SESSION_FILE);
        let _ = std::fs::rename(&damaged, state_dir.join("session.json.damaged.old"));

        let opts = SessionOptions {
            fastresume: true,
            trackers,
            disable_trackers: offline,
            kite: policy,
            client_name_and_version: Some(CLIENT_NAME_AND_VERSION.to_string()),
            disable_local_service_discovery: !enable_lsd,
            ipv4_only: config.ipv4_only,
            ratelimits: LimitsConfig {
                download_bps: rate_limit(config.download_limit_bps),
                upload_bps: rate_limit(config.upload_limit_bps),
            },
            listen: direct.then(|| ListenerOptions {
                mode: config.transport_mode.to_listener_mode(),
                enable_upnp_port_forwarding: config.enable_upnp,
                ipv4_only: config.ipv4_only,
                ..Default::default()
            }),
            connect: Some(ConnectionOptions {
                // Proxied traffic is TCP only.
                enable_tcp: use_proxy || config.transport_mode != TransportMode::UtpOnly,
                proxy_url,
                peer_opts: Some(PeerConnectionOptions {
                    connect_timeout: Some(Duration::from_secs(if use_proxy { 15 } else { 8 })),
                    read_write_timeout: Some(Duration::from_secs(120)),
                    keep_alive_interval: Some(Duration::from_secs(60)),
                    max_request_window: Some(256),
                }),
            }),
            peer_limit: Some(peer_limit),
            dht: enable_dht.then(|| DhtSessionConfig {
                persistence: Some(DhtPersistenceConfig {
                    config_filename: Some(state_dir.join("dht.json")),
                    ..Default::default()
                }),
                ..Default::default()
            }),
            persistence: Some(SessionPersistenceConfig::Json {
                folder: Some(state_dir),
            }),
            ..Default::default()
        };

        let session = match runtime.block_on(Session::new_with_opts(download_dir.clone(), opts)) {
            Ok(s) => s,
            Err(e) => {
                runtime.shutdown_timeout(Duration::from_secs(2));
                return Err(engine_error("Engine failed to start", format!("{e:#}")));
            }
        };

        let failures = session.restore_failures.load(Ordering::Relaxed);
        let startup_warning = if damaged.exists() {
            Some("The saved download list was damaged and has been reset.".to_string())
        } else if failures > 0 {
            Some(format!(
                "{failures} saved download(s) could not be restored."
            ))
        } else {
            None
        };

        let shared = Arc::new(Shared {
            session,
            rt: runtime.handle().clone(),
            download_dir,
            offline,
            enable_dht,
            has_extra_trackers,
            policy,
            pending: Mutex::default(),
            generation: AtomicU64::new(0),
            commit: tokio::sync::Mutex::new(()),
            last_progress: Mutex::default(),
        });
        Ok(Arc::new(Self {
            inner: Mutex::new(Some((runtime, shared))),
            startup_warning,
        }))
    }
}

impl Drop for KiteEngine {
    fn drop(&mut self) {
        self.shutdown();
    }
}

#[uniffi::export]
impl KiteEngine {
    #[uniffi::constructor]
    pub fn new(config: EngineConfig) -> Result<Arc<Self>, KiteError> {
        Self::start(config, false)
    }

    pub fn startup_warning(&self) -> Option<String> {
        self.startup_warning.clone()
    }

    /// Live runtime update of global bandwidth caps (0 = unlimited). No restart required.
    pub fn set_rate_limits(&self, download_bps: u32, upload_bps: u32) -> Result<(), KiteError> {
        let s = self.shared()?;
        s.session
            .ratelimits
            .set_download_bps(rate_limit(download_bps));
        s.session.ratelimits.set_upload_bps(rate_limit(upload_bps));
        Ok(())
    }

    /// Registers a magnet link and returns at once. Metadata is fetched in the background
    /// unless `fetch_now` is false; the resolved torrent is added paused.
    pub fn add_magnet(&self, uri: String, fetch_now: bool) -> Result<String, KiteError> {
        let magnet = parse_magnet(&uri)?;
        let s = self.shared()?;
        let id = magnet.id;
        let _guard = s.rt.block_on(s.commit.lock());
        if s.get(id).is_ok() || lock_unpoisoned(&s.pending).contains_key(&id) {
            return Err(already_exists());
        }
        if lock_unpoisoned(&s.pending).len() >= MAX_PENDING_MAGNETS {
            return Err(KiteError::invalid_input(
                "Too many magnet links are waiting. Remove some and try again.",
            ));
        }
        if fetch_now && !s.offline {
            if !s.can_resolve(&magnet) {
                return Err(no_sources(s.policy));
            }
            s.start_fetch(magnet);
        } else {
            let generation = s.generation.fetch_add(1, Ordering::Relaxed);
            lock_unpoisoned(&s.pending).insert(
                id,
                PendingMagnet {
                    magnet,
                    status: PendingStatus::Paused,
                    generation,
                },
            );
        }
        Ok(id.as_string())
    }

    /// Adds a .torrent file paused. Call `resume` to start it.
    pub fn add_torrent_bytes(&self, data: Vec<u8>) -> Result<String, KiteError> {
        let parsed = parse_torrent(&data)?;
        let s = self.shared()?;
        let _guard = s.rt.block_on(s.commit.lock());
        s.rt.block_on(s.add_paused(parsed.id, &parsed.meta, None, Vec::new()))?;
        if let Some(entry) = lock_unpoisoned(&s.pending).remove(&parsed.id)
            && let PendingStatus::Fetching(task) = entry.status
        {
            task.abort();
        }
        Ok(parsed.id.as_string())
    }

    pub fn pause(&self, id: String) -> Result<(), KiteError> {
        let s = self.shared()?;
        let id = parse_id(&id)?;
        if s.stop_fetch(id, false) {
            return Ok(());
        }
        let handle = s.get(id)?;
        s.run("Pause", async {
            match s.session.pause(&handle).await {
                Err(e) if !is_benign(&e.to_string()) => Err(format!("{e:#}")),
                _ => Ok(()),
            }
        })
    }

    pub fn resume(&self, id: String) -> Result<(), KiteError> {
        let s = self.shared()?;
        if s.offline {
            return Err(KiteError::new(ErrorKind::NetworkError, "Engine is offline"));
        }
        let id = parse_id(&id)?;
        {
            let _guard = s.rt.block_on(s.commit.lock());
            let waiting = lock_unpoisoned(&s.pending).get(&id).map(|p| {
                (!matches!(p.status, PendingStatus::Fetching(_))).then(|| p.magnet.clone())
            });
            match waiting {
                Some(Some(magnet)) => {
                    if !s.can_resolve(&magnet) {
                        let KiteError::Engine { detail, .. } = no_sources(s.policy);
                        if let Some(p) = lock_unpoisoned(&s.pending).get_mut(&id) {
                            p.status = PendingStatus::Failed(detail);
                        }
                        return Ok(());
                    }
                    s.start_fetch(magnet);
                    return Ok(());
                }
                Some(None) => return Ok(()),
                None => {}
            }
        }
        let handle = s.get(id)?;
        s.run("Resume", async {
            match s.session.unpause(&handle).await {
                Err(e) if !is_benign(&e.to_string()) => Err(format!("{e:#}")),
                _ => Ok(()),
            }
        })
    }

    pub fn remove(&self, id: String, delete_files: bool) -> Result<(), KiteError> {
        let s = self.shared()?;
        let id = parse_id(&id)?;
        if s.stop_fetch(id, true) {
            return Ok(());
        }
        let _guard = s.rt.block_on(s.commit.lock());
        let handle = s.get(id)?;
        let own_folder = s.folder_for(id);
        let owns = handle.output_folder() == own_folder;
        s.rt.block_on(s.session.delete(TorrentIdOrHash::Hash(id), delete_files))
            .map_err(|e| engine_error("Remove failed", format!("{e:#}")))?;
        lock_unpoisoned(&s.last_progress).remove(&id);
        if delete_files && owns && own_folder.exists() {
            std::fs::remove_dir_all(&own_folder)
                .map_err(|e| KiteError::storage(format!("Could not delete files: {e}")))?;
        }
        Ok(())
    }

    pub fn list_files(&self, id: String) -> Result<Vec<TorrentFile>, KiteError> {
        let s = self.shared()?;
        let id = parse_id(&id)?;
        if lock_unpoisoned(&s.pending).contains_key(&id) {
            return Ok(Vec::new());
        }
        let handle = s.get(id)?;
        let only: Option<HashSet<usize>> = handle.only_files().map(|o| o.into_iter().collect());
        let progress = handle.stats().file_progress;
        let base = handle.output_folder();
        Ok(handle
            .with_metadata(|meta| {
                meta.file_infos
                    .iter()
                    .enumerate()
                    .filter(|(_, f)| !f.attrs.padding)
                    .map(|(idx, f)| TorrentFile {
                        index: idx as u32,
                        path: f.relative_filename.to_string_lossy().into_owned(),
                        absolute_path: path_string(&base.join(&f.relative_filename)),
                        size_bytes: f.len,
                        selected: only.as_ref().is_none_or(|o| o.contains(&idx)),
                        complete: progress.get(idx).is_some_and(|have| *have >= f.len),
                    })
                    .collect()
            })
            .unwrap_or_default())
    }

    pub fn select_files(&self, id: String, indices: Vec<u32>) -> Result<(), KiteError> {
        let s = self.shared()?;
        let handle = s.get(parse_id(&id)?)?;
        let wanted: Vec<usize> = indices.into_iter().map(|i| i as usize).collect();
        let picked = handle
            .with_metadata(|m| usable_selection(m, &wanted))
            .ok()
            .flatten()
            .ok_or_else(|| KiteError::invalid_input("Select at least one file"))?;
        let picked: HashSet<usize> = picked.into_iter().collect();
        s.run("Changing files", async {
            handle
                .wait_until_initialized()
                .await
                .map_err(|e| format!("{e:#}"))?;
            s.session
                .update_only_files(&handle, &picked)
                .await
                .map_err(|e| format!("{e:#}"))
        })
    }

    pub fn snapshots(&self) -> Vec<TorrentSnapshot> {
        let Ok(s) = self.shared() else {
            return Vec::new();
        };
        let dht_nodes = s
            .session
            .get_dht()
            .map(|dht| {
                let st = dht.stats();
                (st.routing_table_size + st.routing_table_size_v6) as u32
            })
            .unwrap_or(0);
        let hint = |label: &str, peers: u32, bps: u64, err: Option<&str>| {
            diagnostics::build_diagnostic_hint(label, peers, bps, s.enable_dht, dht_nodes, err)
        };

        // Read pending first: a magnet leaves `pending` only after it is in the session.
        let mut pending: Vec<TorrentSnapshot> = lock_unpoisoned(&s.pending)
            .values()
            .map(|p| {
                let (state, label, err) = match &p.status {
                    PendingStatus::Fetching(_) => {
                        (TorrentState::FetchingMetadata, "FetchingMetadata", None)
                    }
                    PendingStatus::Paused => (TorrentState::Paused, "Paused", None),
                    PendingStatus::Failed(m) => (
                        TorrentState::Error { message: m.clone() },
                        "Error",
                        Some(m.as_str()),
                    ),
                };
                let preview = p.magnet.preview();
                TorrentSnapshot {
                    id: preview.id,
                    name: preview.name,
                    state,
                    checking: false,
                    total_bytes: 0,
                    downloaded_bytes: 0,
                    uploaded_bytes: 0,
                    download_bps: 0,
                    upload_bps: 0,
                    connected_peers: 0,
                    dht_nodes,
                    primary_file_path: None,
                    file_count: 0,
                    pending_magnet: preview.magnet_uri,
                    diagnostic_hint: hint(label, 0, 0, err),
                }
            })
            .collect();
        pending.sort_by(|a, b| a.id.cmp(&b.id));

        let mut handles: Vec<(usize, Arc<ManagedTorrent>)> = s
            .session
            .with_torrents(|it| it.map(|(i, h)| (i, h.clone())).collect());
        handles.sort_by_key(|(i, _)| *i);

        let mut last = lock_unpoisoned(&s.last_progress);
        let mut out = Vec::with_capacity(handles.len() + pending.len());
        for (_, handle) in handles {
            let hash = handle.info_hash();
            let id = hash.as_string();
            let stats = handle.stats();
            let only = handle.only_files();
            let summary = handle
                .with_metadata(|m| summarize(m, only.as_deref()))
                .unwrap_or(Summary {
                    primary: None,
                    count: 0,
                    bytes: stats.total_bytes,
                });

            let (mut done, mut total) = (stats.progress_bytes, stats.total_bytes);
            let (known_done, known_total) = last.get(&hash).copied().unwrap_or((0, summary.bytes));
            let mut checking = false;
            let (state, label, err) = match stats.state {
                librqbit::TorrentStatsState::Initializing { paused } => {
                    checking = true;
                    total = known_total;
                    if paused {
                        done = known_done;
                        (TorrentState::Paused, "Initializing", None)
                    } else {
                        done = done.min(total);
                        (TorrentState::Initializing, "Initializing", None)
                    }
                }
                librqbit::TorrentStatsState::Live if stats.finished => {
                    (TorrentState::Seeding, "Seeding", None)
                }
                librqbit::TorrentStatsState::Live => {
                    (TorrentState::Downloading, "Downloading", None)
                }
                librqbit::TorrentStatsState::Paused if stats.finished => {
                    (TorrentState::Completed, "Completed", None)
                }
                librqbit::TorrentStatsState::Paused => (TorrentState::Paused, "Paused", None),
                librqbit::TorrentStatsState::Error => {
                    (done, total) = (known_done, known_total);
                    let msg = stats.error.unwrap_or_else(|| "Unknown error".to_string());
                    (
                        TorrentState::Error {
                            message: msg.clone(),
                        },
                        "Error",
                        Some(msg),
                    )
                }
            };
            if !checking && err.is_none() {
                last.insert(hash, (done, total));
            }

            let (download_bps, upload_bps, connected_peers) = match stats.live.as_ref() {
                Some(live) => (
                    live.download_speed.as_bytes(),
                    live.upload_speed.as_bytes(),
                    live.snapshot.peer_stats.live,
                ),
                None => (0, 0, 0),
            };

            out.push(TorrentSnapshot {
                name: handle
                    .name()
                    .map(|n| display_name(&n))
                    .filter(|n| !n.is_empty())
                    .unwrap_or_else(|| id[..12].to_string()),
                id,
                state,
                checking,
                total_bytes: total,
                downloaded_bytes: done,
                uploaded_bytes: stats.uploaded_bytes,
                download_bps,
                upload_bps,
                connected_peers,
                dht_nodes,
                primary_file_path: summary
                    .primary
                    .map(|p| path_string(&handle.output_folder().join(p))),
                file_count: summary.count,
                pending_magnet: None,
                diagnostic_hint: hint(label, connected_peers, download_bps, err.as_deref()),
            });
        }
        pending.retain(|p| out.iter().all(|t| t.id != p.id));
        out.extend(pending);
        out
    }

    /// Clean shutdown to guarantee zero ghost background activity on Android.
    pub fn shutdown(&self) {
        let taken = lock_unpoisoned(&self.inner).take();
        if let Some((runtime, shared)) = taken {
            runtime.block_on(async {
                let _guard = tokio::time::timeout(COMMAND_TIMEOUT, shared.commit.lock()).await;
                for (_, p) in lock_unpoisoned(&shared.pending).drain() {
                    if let PendingStatus::Fetching(task) = p.status {
                        task.abort();
                    }
                }
                let _ = tokio::time::timeout(COMMAND_TIMEOUT, shared.session.stop()).await;
            });
            drop(shared);
            runtime.shutdown_timeout(Duration::from_secs(3));
        }
    }
}

fn path_string(p: &Path) -> String {
    p.to_string_lossy().into_owned()
}

fn is_benign(msg: &str) -> bool {
    msg.contains("already paused")
        || msg.contains("already live")
        || msg.contains("can't pause torrent in error state")
}

fn no_sources(policy: KitePolicy) -> KiteError {
    KiteError::new(
        ErrorKind::TrackerFailed,
        if policy.trackers.block_udp {
            "This magnet link has no HTTP or HTTPS tracker, and UDP trackers and DHT are off while a proxy is set. Use a .torrent file or turn off the proxy."
        } else {
            "This magnet link has no usable tracker. Turn on DHT or extra public trackers in Settings."
        },
    )
}

#[cfg(test)]
mod tests;
