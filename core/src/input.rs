use std::collections::BTreeSet;
use std::net::SocketAddr;
use std::str::FromStr;

use librqbit::Id20;
use librqbit::kite::{MAX_FILES, MAX_METADATA_BYTES, is_hidden_char};
use url::Url;

use crate::KiteError;

pub const MAX_MAGNET_URI_LEN: usize = 16 * 1024;
const MAX_INPUT_LEN: usize = 64 * 1024;
const MAX_TRACKERS: usize = 50;
const MAX_PEERS: usize = 20;
const MAX_NAME_CHARS: usize = 255;

/// What the user is about to add, shown before anything is downloaded.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TorrentPreview {
    pub id: String,
    pub name: String,
    /// Unknown (None) for magnet links until metadata arrives.
    pub total_bytes: Option<u64>,
    pub file_count: Option<u32>,
    pub is_private: bool,
    /// Canonical magnet link; None for .torrent files.
    pub magnet_uri: Option<String>,
}

#[derive(Debug, Clone)]
pub struct ParsedMagnet {
    pub id: Id20,
    pub name: Option<String>,
    pub trackers: Vec<Url>,
    pub peers: Vec<SocketAddr>,
    pub select_only: Vec<usize>,
}

impl ParsedMagnet {
    /// Canonical form. `so` and `x.pe` are passed separately so librqbit never parses them.
    pub fn to_uri(&self, with_extras: bool) -> String {
        let mut q = url::form_urlencoded::Serializer::new(String::new());
        if let Some(name) = &self.name {
            q.append_pair("dn", name);
        }
        for t in &self.trackers {
            q.append_pair("tr", t.as_str());
        }
        if with_extras {
            for p in &self.peers {
                q.append_pair("x.pe", &p.to_string());
            }
            if !self.select_only.is_empty() {
                let so: Vec<String> = self.select_only.iter().map(|i| i.to_string()).collect();
                q.append_pair("so", &so.join(","));
            }
        }
        let rest = q.finish();
        let sep = if rest.is_empty() { "" } else { "&" };
        format!("magnet:?xt=urn:btih:{}{sep}{rest}", self.id.as_string())
    }

    pub fn preview(&self) -> TorrentPreview {
        let id = self.id.as_string();
        TorrentPreview {
            name: self.name.clone().unwrap_or_else(|| id[..12].to_string()),
            id,
            total_bytes: None,
            file_count: None,
            is_private: false,
            magnet_uri: Some(self.to_uri(true)),
        }
    }
}

pub fn display_name(raw: &str) -> String {
    raw.chars()
        .filter(|c| !is_hidden_char(*c))
        .take(MAX_NAME_CHARS)
        .collect::<String>()
        .trim()
        .to_string()
}

fn parse_hash(raw: &str) -> Option<Id20> {
    match raw.len() {
        40 => Id20::from_str(raw).ok(),
        32 => Id20::from_str(&raw.to_ascii_uppercase()).ok(),
        _ => None,
    }
}

fn parse_select_only(value: &str, out: &mut BTreeSet<usize>) -> Result<(), KiteError> {
    let too_many = || KiteError::invalid_input("This magnet link selects too many files");
    for part in value.split(',') {
        let (start, end) = part.split_once('-').unwrap_or((part, part));
        let (Ok(start), Ok(end)) = (start.trim().parse::<usize>(), end.trim().parse::<usize>())
        else {
            continue;
        };
        if end < start {
            continue;
        }
        if end >= MAX_FILES {
            return Err(too_many());
        }
        out.extend(start..=end);
    }
    Ok(())
}

/// Accepts magnet links in any case, links embedded in surrounding text, and bare info hashes.
pub fn parse_magnet(raw: &str) -> Result<ParsedMagnet, KiteError> {
    let trimmed = raw.trim();
    if trimmed.len() > MAX_INPUT_LEN {
        return Err(KiteError::invalid_input("Magnet link is too long"));
    }
    if let Some(id) = parse_hash(trimmed) {
        return Ok(ParsedMagnet {
            id,
            name: None,
            trackers: Vec::new(),
            peers: Vec::new(),
            select_only: Vec::new(),
        });
    }

    let start = trimmed
        .to_ascii_lowercase()
        .find("magnet:?")
        .ok_or_else(|| {
            KiteError::invalid_input("Enter a magnet link or a 40-character info hash")
        })?;
    let link = trimmed[start + 8..]
        .split(|c: char| c.is_whitespace() || matches!(c, '"' | '<' | '>'))
        .next()
        .unwrap_or_default();
    if link.len() > MAX_MAGNET_URI_LEN {
        return Err(KiteError::invalid_input(
            "Magnet link exceeds the 16 KB limit",
        ));
    }

    let mut id = None;
    let mut has_v2 = false;
    let mut name = None;
    let mut trackers = Vec::new();
    let mut peers = Vec::new();
    let mut select_only = BTreeSet::new();
    let link = link.replace("&amp;", "&");
    for (key, value) in url::form_urlencoded::parse(link.as_bytes()) {
        let key = key.to_ascii_lowercase();
        let key = match key.split_once('.') {
            Some((base @ ("xt" | "tr"), n)) if n.bytes().all(|b| b.is_ascii_digit()) => base,
            _ => key.as_str(),
        };
        let value = value.trim();
        match key {
            "xt" => {
                let lower = value.to_ascii_lowercase();
                if lower.starts_with("urn:btih:") {
                    let hash = value.get(9..).and_then(parse_hash).ok_or_else(|| {
                        KiteError::invalid_input("This magnet link has an invalid info hash")
                    })?;
                    id.get_or_insert(hash);
                } else if lower.starts_with("urn:btmh:") {
                    has_v2 = true;
                }
            }
            "dn" if name.is_none() => name = Some(display_name(value)).filter(|n| !n.is_empty()),
            "tr" if trackers.len() < MAX_TRACKERS => {
                if let Ok(url) = Url::parse(value)
                    && matches!(url.scheme(), "http" | "https" | "udp")
                    && !trackers.contains(&url)
                {
                    trackers.push(url);
                }
            }
            "x.pe" if peers.len() < MAX_PEERS => {
                if let Ok(addr) = value.parse::<SocketAddr>()
                    && !peers.contains(&addr)
                {
                    peers.push(addr);
                }
            }
            "so" => parse_select_only(value, &mut select_only)?,
            _ => {}
        }
    }

    let id = id.ok_or_else(|| {
        KiteError::invalid_input(if has_v2 {
            "BitTorrent v2-only links are not supported yet"
        } else {
            "This magnet link has no info hash"
        })
    })?;
    Ok(ParsedMagnet {
        id,
        name,
        trackers,
        peers,
        select_only: select_only.into_iter().collect(),
    })
}

pub struct ParsedTorrent {
    pub id: Id20,
    pub meta: librqbit::TorrentMetadata,
}

pub fn parse_torrent(data: &[u8]) -> Result<ParsedTorrent, KiteError> {
    if data.is_empty() {
        return Err(KiteError::invalid_input("This .torrent file is empty"));
    }
    if data.len() > MAX_METADATA_BYTES {
        return Err(KiteError::invalid_input(
            "This .torrent file exceeds the 10 MB limit",
        ));
    }
    let invalid = |e: String| {
        let has = |needle: &[u8]| data.windows(needle.len()).any(|w| w == needle);
        if has(b"12:meta versioni2e") && !has(b"6:pieces") {
            KiteError::invalid_input("BitTorrent v2-only torrents are not supported yet")
        } else {
            KiteError::invalid_input(format!("Invalid .torrent file: {e}"))
        }
    };
    let (id, meta) = librqbit::kite::parse_torrent(data).map_err(|e| invalid(e.to_string()))?;
    Ok(ParsedTorrent { id, meta })
}

/// Accepts socks5:// and socks5h:// and always returns socks5h:// so DNS goes through the proxy.
/// Errors never echo the input because it may hold a password.
pub fn normalize_proxy(raw: &str) -> Result<Option<String>, KiteError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    let parsed = Url::parse(trimmed)
        .map_err(|_| KiteError::invalid_input("Invalid proxy address. Use socks5://host:port"))?;
    if !matches!(parsed.scheme(), "socks5" | "socks5h") {
        return Err(KiteError::invalid_input(
            "Proxy address must start with socks5:// or socks5h://",
        ));
    }
    if parsed.host_str().is_none_or(str::is_empty) {
        return Err(KiteError::invalid_input(
            "Proxy address must include a host",
        ));
    }
    if parsed.port().is_none_or(|p| p == 0) {
        return Err(KiteError::invalid_input(
            "Proxy address must include a port, for example :1080",
        ));
    }
    if !matches!(parsed.path(), "" | "/") || parsed.query().is_some() || parsed.fragment().is_some()
    {
        return Err(KiteError::invalid_input(
            "Proxy address must be only socks5://host:port",
        ));
    }
    if !parsed.username().is_empty() && parsed.password().is_none() {
        return Err(KiteError::invalid_input(
            "Add the proxy password too: socks5://user:password@host:port",
        ));
    }
    let rest = parsed
        .as_str()
        .split_once("://")
        .map(|(_, r)| r)
        .unwrap_or("");
    Ok(Some(format!("socks5h://{}", rest.trim_end_matches('/'))))
}
