//! KiteTorrent patch: input validation, network policy and filename hardening.

use std::net::SocketAddr;
use std::path::{Path, PathBuf};

use anyhow::{Context, bail};
use librqbit_core::torrent_metainfo::TorrentMetaV1Info;

pub use tracker_comms::TrackerPolicy;

pub use crate::mse::Encryption;

pub const MAX_METADATA_BYTES: usize = 10 * 1024 * 1024;
pub const MAX_FILES: usize = 20_000;
pub const DAMAGED_SESSION_FILE: &str = "session.json.damaged";
const MAX_PIECE_LENGTH: u32 = 256 * 1024 * 1024;
const MAX_TOTAL_BYTES: u64 = 8 * 1024 * 1024 * 1024 * 1024;
const MAX_PATH_DEPTH: usize = 32;
const MAX_COMPONENT_BYTES: usize = 200;

#[derive(Clone, Copy, Debug, Default)]
pub struct KitePolicy {
    pub trackers: TrackerPolicy,
    /// Allow peers on private LAN ranges (needed for local discovery).
    pub allow_lan_peers: bool,
    /// Restore persisted torrents paused; the embedder decides what runs.
    pub restore_paused: bool,
    pub encryption: Encryption,
}

impl KitePolicy {
    pub fn peer_allowed(&self, addr: SocketAddr) -> bool {
        if !self.trackers.block_local {
            return true;
        }
        addr.port() != 0
            && !tracker_comms::is_never_routable(addr.ip())
            && (self.allow_lan_peers || !tracker_comms::is_private_lan(addr.ip()))
    }
}

/// Checks that upstream `validate()` omits and that would otherwise panic or exhaust memory.
pub fn check_info<B: AsRef<[u8]>>(info: &TorrentMetaV1Info<B>) -> anyhow::Result<()> {
    if info.piece_length == 0 || info.piece_length > MAX_PIECE_LENGTH {
        bail!("invalid piece length {}", info.piece_length);
    }
    let total = match (&info.files, info.length) {
        (Some(files), _) => {
            if files.len() > MAX_FILES {
                bail!("torrent has too many files (limit {MAX_FILES})");
            }
            let mut total = 0u64;
            for f in files {
                if f.path.len() > MAX_PATH_DEPTH {
                    bail!("torrent folders are nested too deeply");
                }
                total = total.checked_add(f.length).context("torrent size overflow")?;
            }
            total
        }
        (None, Some(len)) => len,
        (None, None) => bail!("torrent has no content"),
    };
    if total > MAX_TOTAL_BYTES {
        bail!("torrent is too large");
    }
    let pieces = info.pieces.as_ref();
    let expected = total.div_ceil(info.piece_length as u64);
    // Some generators append one surplus hash; only a shortfall is fatal.
    if pieces.len() % 20 != 0 || ((pieces.len() / 20) as u64) < expected {
        bail!("piece hashes do not match the torrent size");
    }
    Ok(())
}

pub fn parse_torrent(bytes: &[u8]) -> anyhow::Result<(crate::Id20, crate::TorrentMetadata)> {
    if bytes.len() > MAX_METADATA_BYTES {
        bail!(".torrent file is too large");
    }
    use clone_to_owned::CloneToOwned;
    let bytes = bytes::Bytes::copy_from_slice(bytes);
    let meta = librqbit_core::torrent_metainfo::torrent_from_bytes(&bytes)
        .map_err(|e| anyhow::anyhow!("{e}"))?
        .clone_to_owned(Some(&bytes));
    Ok((meta.info_hash, crate::TorrentMetadata::from_untrusted(meta.info.data, bytes, meta.info.raw_bytes.0)?))
}

/// Control and invisible direction characters that can disguise a file name.
pub fn is_hidden_char(c: char) -> bool {
    c.is_control()
        || matches!(c,
            '\u{00AD}' | '\u{061C}' | '\u{200B}' | '\u{200E}' | '\u{200F}'
            | '\u{2028}'..='\u{202E}' | '\u{2060}'..='\u{206F}' | '\u{FEFF}' | '\u{FFF9}'..='\u{FFFB}')
}

fn truncate_keep_ext(name: &str, max: usize) -> String {
    if name.len() <= max {
        return name.to_owned();
    }
    let ext = match name.rfind('.') {
        Some(i) if i > 0 && name.len() - i <= 16 => &name[i..],
        _ => "",
    };
    let mut cut = max - ext.len();
    while !name.is_char_boundary(cut) {
        cut -= 1;
    }
    format!("{}{}", &name[..cut], ext)
}

pub fn safe_component(raw: &str) -> String {
    let cleaned: String = raw
        .chars()
        .filter(|c| !is_hidden_char(*c))
        .map(|c| match c {
            '"' | '*' | '/' | ':' | '<' | '>' | '?' | '\\' | '|' => '_',
            c => c,
        })
        .collect();
    let cleaned = truncate_keep_ext(&cleaned, MAX_COMPONENT_BYTES);
    if cleaned.trim().is_empty() || cleaned.trim().chars().all(|c| c == '.') {
        return "_".to_owned();
    }
    cleaned
}

pub fn safe_relative_path(parts: Vec<String>) -> PathBuf {
    parts.iter().map(|p| safe_component(p)).collect()
}

pub fn dedupe_path(path: &Path, idx: usize) -> PathBuf {
    let name = path
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_default();
    path.with_file_name(format!("{idx}_{name}"))
}

/// Bytes available to this app on the filesystem holding `path`.
pub fn free_space(path: &Path) -> Option<u64> {
    #[cfg(unix)]
    {
        let s = nix::sys::statvfs::statvfs(path).ok()?;
        Some((s.blocks_available() as u64).saturating_mul(s.fragment_size() as u64))
    }
    #[cfg(not(unix))]
    {
        let _ = path;
        None
    }
}

pub(crate) struct PublicOnlyResolver;

impl reqwest::dns::Resolve for PublicOnlyResolver {
    fn resolve(&self, name: reqwest::dns::Name) -> reqwest::dns::Resolving {
        let host = name.as_str().to_owned();
        Box::pin(async move {
            let addrs: Vec<SocketAddr> = tokio::net::lookup_host((host.as_str(), 0))
                .await?
                .filter(|a| tracker_comms::is_public(a.ip()))
                .collect();
            if addrs.is_empty() {
                return Err("tracker resolves to a local address".into());
            }
            Ok(Box::new(addrs.into_iter()) as reqwest::dns::Addrs)
        })
    }
}
