/// Build a plain-English hint so users never stare at a silent `0/0 peers`.
pub fn build_diagnostic_hint(
    state: &str,
    connected_peers: u32,
    download_bps: u64,
    dht_enabled: bool,
    dht_nodes: u32,
    error_message: Option<&str>,
) -> Option<String> {
    if let Some(err) = error_message {
        let lower = err.to_lowercase();
        if lower.contains("permission denied")
            || lower.contains("eacces")
            || lower.contains("code 13")
        {
            return Some(
                "Android blocked access to that folder. KiteTorrent saves inside safe app storage instead."
                    .to_string(),
            );
        }
        if lower.contains("no space") || lower.contains("enospc") || lower.contains("os error 28") {
            return Some("Storage is full. Free up space and resume.".to_string());
        }
        return Some(err.to_string());
    }

    if state == "Initializing" {
        return Some("Checking downloaded data…".to_string());
    }

    if state == "FetchingMetadata" {
        if !dht_enabled {
            return Some("Fetching metadata via trackers (DHT disabled)…".to_string());
        }
        if dht_nodes == 0 {
            return Some("Bootstrapping DHT nodes to look up peers…".to_string());
        }
        return Some(format!(
            "Waiting for metadata ({dht_nodes} DHT nodes active)…"
        ));
    }

    if state == "Downloading" && connected_peers == 0 && download_bps == 0 {
        return Some(
            "No peers connected yet. Check Wi-Fi, VPN/firewall UDP rules, or tracker availability."
                .to_string(),
        );
    }

    None
}

#[cfg(test)]
mod tests {
    use super::build_diagnostic_hint;

    #[test]
    fn translates_eacces_code_13() {
        let hint =
            build_diagnostic_hint("Error", 0, 0, true, 12, Some("Permission denied, code 13"));
        assert!(hint.unwrap().contains("safe app storage"));
    }

    #[test]
    fn translates_enospc() {
        let hint = build_diagnostic_hint(
            "Error",
            0,
            0,
            true,
            12,
            Some("No space left on device (os error 28)"),
        );
        assert!(hint.unwrap().contains("Storage is full"));
    }

    #[test]
    fn respects_disabled_dht() {
        let hint = build_diagnostic_hint("FetchingMetadata", 0, 0, false, 0, None);
        assert!(hint.unwrap().contains("DHT disabled"));
    }
}
