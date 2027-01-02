//! KiteTorrent patch: address filtering for trackers and peers.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

#[derive(Clone, Copy, Debug, Default)]
pub struct TrackerPolicy {
    /// Refuse trackers on loopback, private and other non-public addresses.
    pub block_local: bool,
    /// Refuse UDP trackers (they cannot go through a SOCKS5 proxy).
    pub block_udp: bool,
    /// Refuse HTTPS trackers (platform TLS verifier unavailable).
    pub block_https: bool,
}

pub const MAX_TRACKERS: usize = 50;

fn canonical(ip: IpAddr) -> IpAddr {
    match ip {
        IpAddr::V6(v6) => {
            if let Some(v4) = v6.to_ipv4_mapped() {
                return IpAddr::V4(v4);
            }
            let s = v6.segments();
            // NAT64 well-known prefix 64:ff9b::/96
            if s[..6] == [0x64, 0xff9b, 0, 0, 0, 0] {
                let o = v6.octets();
                return IpAddr::V4(Ipv4Addr::new(o[12], o[13], o[14], o[15]));
            }
            ip
        }
        v4 => v4,
    }
}

/// Loopback, unspecified, link-local, multicast and other never-routable addresses.
pub fn is_never_routable(ip: IpAddr) -> bool {
    match canonical(ip) {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            v4.is_loopback()
                || v4.is_link_local()
                || v4.is_multicast()
                || v4.is_broadcast()
                || o[0] == 0
                || o[0] >= 240
                || (o[0] == 192 && o[1] == 0 && o[2] == 0)
        }
        IpAddr::V6(v6) => {
            let s = v6.segments();
            v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || (s[0] & 0xffc0) == 0xfe80
                || s[..6] == [0, 0, 0, 0, 0, 0]
        }
    }
}

/// Private LAN and carrier-grade NAT ranges.
pub fn is_private_lan(ip: IpAddr) -> bool {
    match canonical(ip) {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            v4.is_private()
                || (o[0] == 100 && (o[1] & 0xc0) == 64)
                || (o[0] == 198 && (o[1] & 0xfe) == 18)
        }
        IpAddr::V6(v6) => {
            let s = v6.segments();
            (s[0] & 0xfe00) == 0xfc00 || (s[0] & 0xffc0) == 0xfec0
        }
    }
}

pub fn is_public(ip: IpAddr) -> bool {
    !is_never_routable(ip) && !is_private_lan(ip)
}

fn host_is_public(url: &url::Url) -> bool {
    let Some(host) = url.host() else {
        return false;
    };
    match host {
        url::Host::Ipv4(v4) => is_public(v4.into()),
        url::Host::Ipv6(v6) => is_public(v6.into()),
        url::Host::Domain(d) => {
            let d = d.trim_end_matches('.').to_ascii_lowercase();
            if let Ok(ip) = d.parse::<IpAddr>() {
                return is_public(ip);
            }
            if let Ok(ip) = d.trim_matches(['[', ']']).parse::<Ipv6Addr>() {
                return is_public(ip.into());
            }
            // Reject shorthand numeric forms such as "127.1" or "0x7f.1".
            let last = d.rsplit('.').next().unwrap_or("");
            if last.starts_with("0x") || last.bytes().all(|b| b.is_ascii_digit()) {
                return false;
            }
            d.contains('.')
                && ![".localhost", ".local", ".internal", ".lan", ".home.arpa"]
                    .iter()
                    .any(|suffix| d.ends_with(suffix))
        }
    }
}

impl TrackerPolicy {
    pub fn allows(&self, url: &url::Url) -> bool {
        let scheme_ok = match url.scheme() {
            "http" => true,
            "https" => !self.block_https,
            "udp" => !self.block_udp && url.port().is_some(),
            _ => false,
        };
        scheme_ok && url.has_host() && (!self.block_local || host_is_public(url))
    }
}
