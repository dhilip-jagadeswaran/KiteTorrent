use super::*;
use std::io::{Read, Write};
use std::net::{TcpListener, UdpSocket};
use std::time::{Instant, SystemTime, UNIX_EPOCH};

const HASH: &str = "0123456789abcdef0123456789abcdef01234567";
// SHA-1 of b"hello".
const HELLO: [u8; 20] = [
    0xaa, 0xf4, 0xc6, 0x1d, 0xdc, 0xc5, 0xe8, 0xa2, 0xda, 0xbe, 0xde, 0x0f, 0x3b, 0x48, 0x2c, 0xd9,
    0xae, 0xa9, 0x43, 0x4d,
];

struct TempDir(PathBuf);

impl TempDir {
    fn new(tag: &str) -> Self {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("kitetorrent_{tag}_{nanos}"));
        std::fs::create_dir_all(&dir).unwrap();
        Self(dir)
    }

    fn config(&self) -> EngineConfig {
        EngineConfig {
            download_dir: path_string(&self.0.join("dl")),
            state_dir: path_string(&self.0.join("state")),
            offline: false,
            enable_dht: false,
            enable_extra_trackers: false,
            enable_lsd: false,
            enable_upnp: false,
            transport_mode: TransportMode::TcpOnly,
            encryption_mode: EncryptionMode::Auto,
            ipv4_only: true,
            peer_limit: 50,
            download_limit_bps: 0,
            upload_limit_bps: 0,
            proxy_url: None,
        }
    }

    fn engine(&self) -> Arc<KiteEngine> {
        KiteEngine::start(self.config(), true).unwrap()
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn bstr(s: &str) -> String {
    format!("{}:{s}", s.len())
}

fn torrent(
    announce: &str,
    name: &str,
    len: u64,
    piece: u32,
    hashes: &[u8],
    private: bool,
) -> Vec<u8> {
    let mut out = format!(
        "d8:announce{}4:infod6:lengthi{len}e4:name{}12:piece lengthi{piece}e6:pieces{}:",
        bstr(announce),
        bstr(name),
        hashes.len()
    )
    .into_bytes();
    out.extend_from_slice(hashes);
    if private {
        out.extend_from_slice(b"7:privatei1e");
    }
    out.extend_from_slice(b"ee");
    out
}

fn hello(name: &str) -> Vec<u8> {
    torrent("", name, 5, 16384, &HELLO, false)
}

fn multi(files: &[(&str, u64)]) -> Vec<u8> {
    let mut out = b"d4:infod5:filesl".to_vec();
    for (name, len) in files {
        out.extend(format!("d6:lengthi{len}e4:pathl{}ee", bstr(name)).bytes());
    }
    out.extend(b"e4:name5:album12:piece lengthi16384e6:pieces20:");
    out.extend(HELLO);
    out.extend(b"ee");
    out
}

fn wait_for(
    engine: &KiteEngine,
    what: &str,
    ok: impl Fn(&TorrentSnapshot) -> bool,
) -> TorrentSnapshot {
    let deadline = Instant::now() + Duration::from_secs(15);
    loop {
        let snaps = engine.snapshots();
        if let Some(s) = snaps.iter().find(|s| ok(s)) {
            return s.clone();
        }
        assert!(
            Instant::now() < deadline,
            "timed out waiting for {what}: {snaps:?}"
        );
        std::thread::sleep(Duration::from_millis(25));
    }
}

fn kind(err: KiteError) -> ErrorKind {
    let KiteError::Engine { kind, .. } = err;
    kind
}

fn udp_tracker() -> (UdpSocket, String) {
    let sock = UdpSocket::bind("127.0.0.1:0").unwrap();
    sock.set_read_timeout(Some(Duration::from_millis(1500)))
        .unwrap();
    let url = format!("udp://{}/announce", sock.local_addr().unwrap());
    (sock, url)
}

fn received(sock: &UdpSocket) -> bool {
    sock.recv(&mut [0u8; 256]).is_ok()
}

#[test]
fn normalizes_magnet_input() {
    for input in [
        format!("MAGNET:?XT=URN:BTIH:{}", HASH.to_uppercase()),
        format!("look at this <magnet:?xt=urn:btih:{HASH}> ok"),
        format!("  {HASH}\n"),
        format!("magnet:?xt=urn:sha1:abc&xt=urn:btih:{HASH}"),
    ] {
        assert_eq!(inspect_magnet(input).unwrap().id, HASH);
    }
    let b32 =
        inspect_magnet("magnet:?xt=urn:btih:abcdefghijklmnopqrstuvwxyz234567".into()).unwrap();
    assert_eq!(b32.id.len(), 40);

    let m = parse_magnet(&format!(
        "magnet:?xt=urn:btih:{HASH}&dn=a%E2%80%AEb&tr=udp%3A%2F%2Ft.example%3A80&tr=file%3A%2F%2F%2Fx&x.pe=1.2.3.4:6881&so=0,2-3"
    ))
    .unwrap();
    assert_eq!(m.name.as_deref(), Some("ab"));
    assert_eq!(m.trackers.len(), 1);
    assert_eq!(m.peers.len(), 1);
    assert_eq!(m.select_only, vec![0, 2, 3]);
    let again = parse_magnet(&m.to_uri(true)).unwrap();
    assert_eq!(again.to_uri(true), m.to_uri(true));
}

#[test]
fn rejects_bad_input() {
    assert!(inspect_magnet("https://example.com".into()).is_err());
    assert!(inspect_magnet(format!("magnet:?xt=urn:btih:{}", "a".repeat(20000))).is_err());
    assert!(inspect_magnet(format!("magnet:?xt=urn:btih:{HASH}&so=0-999999999999")).is_err());
    let v2 = inspect_magnet(format!("magnet:?xt=urn:btmh:1220{}", "a".repeat(64))).unwrap_err();
    assert!(v2.to_string().contains("v2"));

    assert!(inspect_torrent(Vec::new()).is_err());
    assert!(inspect_torrent(torrent("", "a", 5, 0, &HELLO, false)).is_err());
    assert!(inspect_torrent(torrent("", "a", 1 << 40, 16384, &HELLO, false)).is_err());
    assert!(inspect_torrent(multi(&[("a", u64::MAX), ("b", 2)])).is_err());
    assert!(inspect_torrent(multi(&[("..", 5)])).is_err());
    assert!(
        inspect_torrent(b"d4:infod12:meta versioni2eee".to_vec())
            .unwrap_err()
            .to_string()
            .contains("v2")
    );
    assert_eq!(
        inspect_torrent(hello("hello.txt")).unwrap().total_bytes,
        Some(5)
    );
}

#[test]
fn proxy_validation_forces_remote_dns_and_hides_secrets() {
    assert_eq!(validate_proxy_url("  ".into()).unwrap(), "");
    assert_eq!(
        validate_proxy_url("socks5://127.0.0.1:9050".into()).unwrap(),
        "socks5h://127.0.0.1:9050"
    );
    assert_eq!(
        validate_proxy_url("SOCKS5H://u:p@proxy.example:1080/".into()).unwrap(),
        "socks5h://u:p@proxy.example:1080"
    );
    for bad in [
        "http://127.0.0.1:8080",
        "file:///etc/passwd",
        "socks5://",
        "socks5://u:hunter2@127.0.0.1",
        "socks5://u:hunter2@h:99999",
    ] {
        let err = validate_proxy_url(bad.into()).unwrap_err().to_string();
        assert!(!err.contains("hunter2"));
    }
}

#[test]
fn blocks_local_trackers_and_peers() {
    let policy = KitePolicy {
        trackers: TrackerPolicy {
            block_local: true,
            ..Default::default()
        },
        ..Default::default()
    };
    for bad in [
        "http://127.0.0.1/a",
        "http://localhost/a",
        "http://192.168.1.1/a",
        "http://[::1]/a",
        "http://[::ffff:10.0.0.1]/a",
        "udp://10.0.0.1:80",
        "udp://127.1:80",
        "http://retracker.local/a",
        "http://169.254.169.254/a",
        "udp://router:80",
    ] {
        assert!(!policy.trackers.allows(&Url::parse(bad).unwrap()), "{bad}");
    }
    assert!(
        policy
            .trackers
            .allows(&Url::parse("https://tracker.example.org/a").unwrap())
    );
    assert!(!policy.peer_allowed("127.0.0.1:80".parse().unwrap()));
    assert!(!policy.peer_allowed("192.168.0.2:6881".parse().unwrap()));
    assert!(policy.peer_allowed("1.1.1.1:6881".parse().unwrap()));
    let lan = KitePolicy {
        allow_lan_peers: true,
        ..policy
    };
    assert!(lan.peer_allowed("192.168.0.2:6881".parse().unwrap()));
    assert!(!lan.peer_allowed("127.0.0.1:80".parse().unwrap()));
}

#[test]
fn sanitizes_file_names() {
    let long = format!("{}.iso", "é".repeat(200));
    let safe = librqbit::kite::safe_component(&long);
    assert!(safe.len() <= 200 && safe.ends_with(".iso"));
    assert_eq!(
        librqbit::kite::safe_component("a:b\u{202E}c?.txt"),
        "a_bc_.txt"
    );
    assert_eq!(librqbit::kite::safe_component("."), "_");
}

#[test]
fn proxy_mode_never_contacts_udp_trackers() {
    let dir = TempDir::new("proxy");
    let (sock, url) = udp_tracker();

    // Control: without a proxy the tracker is contacted.
    let engine = dir.engine();
    let id = engine
        .add_torrent_bytes(torrent(&url, "a", 5, 16384, &HELLO, false))
        .unwrap();
    engine.resume(id.clone()).unwrap();
    assert!(received(&sock));
    engine.shutdown();
    while sock.recv(&mut [0u8; 256]).is_ok() {}

    let mut cfg = dir.config();
    cfg.enable_dht = true;
    cfg.enable_extra_trackers = true;
    cfg.proxy_url = Some("socks5://127.0.0.1:9".into());
    let engine = KiteEngine::start(cfg, true).unwrap();
    assert!(!engine.shared().unwrap().enable_dht);
    engine.resume(id).unwrap();
    let err = engine
        .add_magnet(format!("magnet:?xt=urn:btih:{HASH}&tr={url}"), true)
        .unwrap_err();
    assert!(matches!(kind(err), ErrorKind::TrackerFailed));
    assert!(!received(&sock));
    engine.shutdown();
}

#[test]
fn private_torrents_skip_extra_trackers() {
    let dir = TempDir::new("private");
    let rt = Runtime::new().unwrap();
    for private in [true, false] {
        let (sock, url) = udp_tracker();
        let opts = SessionOptions {
            dht: None,
            disable_local_service_discovery: true,
            trackers: [Url::parse(&url).unwrap()].into(),
            ..Default::default()
        };
        let session = rt
            .block_on(Session::new_with_opts(
                dir.0.join(private.to_string()),
                opts,
            ))
            .unwrap();
        let data = torrent("http://127.0.0.1:9/a", "p", 5, 16384, &HELLO, private);
        rt.block_on(session.add_torrent(AddTorrent::from_bytes(data), None))
            .unwrap();
        assert_eq!(received(&sock), !private);
        rt.block_on(session.stop());
    }
}

#[test]
fn pause_resume_during_check_and_restart() {
    let dir = TempDir::new("journey");
    let engine = dir.engine();
    let ids: Vec<String> = (0..8)
        .map(|i| {
            engine
                .add_torrent_bytes(hello(&format!("f{i}.txt")))
                .unwrap()
        })
        .collect();
    assert!(matches!(
        kind(engine.add_torrent_bytes(hello("f0.txt")).unwrap_err()),
        ErrorKind::AlreadyExists
    ));
    for id in &ids {
        engine.resume(id.clone()).unwrap();
        engine.pause(id.clone()).unwrap();
        engine.resume(id.clone()).unwrap();
    }
    for id in &ids {
        wait_for(&engine, "download", |s| {
            &s.id == id && matches!(s.state, TorrentState::Downloading)
        });
    }
    engine.set_rate_limits(2_000_000, 1).unwrap();
    engine.shutdown();
    assert!(engine.snapshots().is_empty());
    assert!(engine.pause(ids[0].clone()).is_err());

    // Restored torrents stay paused until the caller resumes them.
    let engine = dir.engine();
    let snaps = engine.snapshots();
    assert_eq!(snaps.iter().map(|s| s.id.clone()).collect::<Vec<_>>(), ids);
    assert!(
        snaps
            .iter()
            .all(|s| matches!(s.state, TorrentState::Paused))
    );
    for id in &ids {
        engine.resume(id.clone()).unwrap();
    }
    engine.pause(ids[0].clone()).unwrap();
    wait_for(&engine, "paused", |s| {
        s.id == ids[0] && !s.checking && matches!(s.state, TorrentState::Paused)
    });
    wait_for(&engine, "resumed", |s| {
        s.id == ids[1] && matches!(s.state, TorrentState::Downloading)
    });

    let files = engine.list_files(ids[0].clone()).unwrap();
    assert_eq!(files[0].path, "f0.txt");
    engine.remove(ids[0].clone(), true).unwrap();
    assert!(!dir.0.join("dl").join(&ids[0]).exists());
    engine.shutdown();
}

#[test]
fn recovers_from_damaged_state_and_errors() {
    let dir = TempDir::new("recover");
    let engine = dir.engine();
    let a = engine.add_torrent_bytes(hello("a")).unwrap();
    let b = engine.add_torrent_bytes(hello("b")).unwrap();
    wait_for(&engine, "b", |s| s.id == b && !s.checking);
    engine.shutdown();

    let state = dir.0.join("state");
    std::fs::remove_file(state.join(format!("{a}.torrent"))).unwrap();
    std::fs::remove_file(state.join(format!("{b}.bitv"))).unwrap();
    let blocker = state.join(format!("{b}.bitv.tmp"));
    std::fs::create_dir(&blocker).unwrap();

    let engine = dir.engine();
    assert!(engine.startup_warning().is_some());
    wait_for(&engine, "error", |s| {
        matches!(s.state, TorrentState::Error { .. })
    });
    std::fs::remove_dir(&blocker).unwrap();
    engine.resume(b.clone()).unwrap();
    wait_for(&engine, "recovered", |s| {
        matches!(s.state, TorrentState::Downloading)
    });
    engine.shutdown();

    std::fs::write(state.join("session.json"), b"{broken").unwrap();
    let engine = dir.engine();
    assert!(engine.startup_warning().unwrap().contains("damaged"));
    assert!(engine.snapshots().is_empty());
    engine.shutdown();
}

#[test]
fn selection_drives_primary_file() {
    let dir = TempDir::new("select");
    let mut cfg = dir.config();
    cfg.offline = true;
    cfg.proxy_url = Some("garbage".into());
    let engine = KiteEngine::new(cfg).unwrap();
    let id = engine
        .add_torrent_bytes(multi(&[("small.txt", 2), ("big.txt", 3)]))
        .unwrap();
    let snap = wait_for(&engine, "checked", |s| !s.checking);
    assert_eq!(snap.file_count, 2);
    assert!(snap.primary_file_path.unwrap().ends_with("big.txt"));
    assert!(engine.select_files(id.clone(), vec![]).is_err());
    engine.select_files(id.clone(), vec![0]).unwrap();
    let snap = engine.snapshots().remove(0);
    assert_eq!(snap.file_count, 1);
    assert!(snap.primary_file_path.unwrap().ends_with("small.txt"));
    assert!(engine.resume(id).is_err());
    engine.shutdown();
}

#[test]
fn dead_magnet_does_not_block_and_can_be_cancelled() {
    let dir = TempDir::new("dead");
    let engine = dir.engine();
    let uri = format!("magnet:?xt=urn:btih:{HASH}&tr=http://127.0.0.1:9/a");
    let id = engine.add_magnet(uri.clone(), true).unwrap();
    assert!(matches!(
        engine.snapshots()[0].state,
        TorrentState::FetchingMetadata
    ));
    assert!(matches!(
        kind(engine.add_magnet(uri, true).unwrap_err()),
        ErrorKind::AlreadyExists
    ));
    engine.pause(id.clone()).unwrap();
    assert!(matches!(engine.snapshots()[0].state, TorrentState::Paused));
    engine.resume(id.clone()).unwrap();
    engine.remove(id, true).unwrap();
    assert!(engine.snapshots().is_empty());
    engine.shutdown();
}

#[test]
fn unsolicited_metadata_from_peer_is_rejected() {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    let peer = std::thread::spawn(move || {
        let (mut s, _) = listener.accept().unwrap();
        s.set_read_timeout(Some(Duration::from_secs(10))).unwrap();
        let mut hs = [0u8; 68];
        s.read_exact(&mut hs).unwrap();
        assert_eq!(&hs[..20], BT_HEADER);
        hs[48..].fill(b'x');
        s.write_all(&hs).unwrap();
        let mut msg = vec![20, 3];
        msg.extend(b"d8:msg_typei1e5:piecei0e10:total_sizei4eeabcd");
        s.write_all(&(msg.len() as u32).to_be_bytes()).unwrap();
        s.write_all(&msg).unwrap();
        let _ = s.read_to_end(&mut Vec::new());
    });
    let dir = TempDir::new("evil");
    let engine = dir.engine();
    engine
        .add_magnet(format!("magnet:?xt=urn:btih:{HASH}&x.pe={addr}"), true)
        .unwrap();
    // A panic in the fetch task would leave this in FetchingMetadata forever.
    wait_for(&engine, "rejection", |s| {
        matches!(s.state, TorrentState::Error { .. })
    });
    peer.join().unwrap();
    engine.shutdown();
}

#[test]
fn downloads_selected_file_from_magnet() {
    let dir = TempDir::new("e2e");
    let seed = dir.0.join("seed/pack");
    std::fs::create_dir_all(&seed).unwrap();
    std::fs::write(seed.join("small.bin"), vec![7u8; 16384]).unwrap();
    std::fs::write(seed.join("big.bin"), vec![9u8; 65536]).unwrap();
    let rt = Runtime::new().unwrap();
    let opts = SessionOptions {
        dht: None,
        disable_local_service_discovery: true,
        disable_trackers: true,
        listen: Some(ListenerOptions {
            mode: ListenerMode::TcpOnly,
            listen_addr: "127.0.0.1:0".parse().unwrap(),
            ipv4_only: true,
            ..Default::default()
        }),
        ..Default::default()
    };
    let seeder = rt
        .block_on(Session::new_with_opts(dir.0.join("seed"), opts))
        .unwrap();
    let (created, _) = rt
        .block_on(seeder.create_and_serve_torrent(
            &seed,
            librqbit::CreateTorrentOptions {
                piece_length: Some(16384),
                ..Default::default()
            },
        ))
        .unwrap();
    let (_, meta) = librqbit::kite::parse_torrent(&created.as_bytes().unwrap()).unwrap();
    let idx = meta.file_infos.iter().position(|f| f.len == 16384).unwrap();

    let engine = dir.engine();
    let id = engine
        .add_magnet(
            format!(
                "magnet:?xt=urn:btih:{}&so={idx}&x.pe={}",
                created.info_hash().as_string(),
                seeder.listen_addr().unwrap()
            ),
            true,
        )
        .unwrap();
    wait_for(&engine, "metadata", |s| {
        s.pending_magnet.is_none() && !s.checking
    });
    engine.resume(id.clone()).unwrap();
    let snap = wait_for(&engine, "completion", |s| {
        matches!(s.state, TorrentState::Seeding)
    });
    assert_eq!(
        std::fs::read(snap.primary_file_path.unwrap()).unwrap(),
        vec![7u8; 16384]
    );
    let files = engine.list_files(id).unwrap();
    assert_eq!(files.iter().filter(|f| f.selected && f.complete).count(), 1);
    engine.shutdown();
    rt.block_on(seeder.stop());
}

const BT_HEADER: &[u8] = b"\x13BitTorrent protocol";

fn local_session(
    rt: &Runtime,
    dir: PathBuf,
    mode: ListenerMode,
    proxy_url: Option<String>,
    encryption: Encryption,
) -> Arc<Session> {
    let opts = SessionOptions {
        kite: KitePolicy {
            encryption,
            ..Default::default()
        },
        dht: None,
        disable_local_service_discovery: true,
        disable_trackers: true,
        ipv4_only: true,
        listen: Some(ListenerOptions {
            mode,
            listen_addr: "127.0.0.1:0".parse().unwrap(),
            ipv4_only: true,
            ..Default::default()
        }),
        connect: Some(ConnectionOptions {
            enable_tcp: mode.tcp_enabled(),
            proxy_url,
            ..Default::default()
        }),
        ..Default::default()
    };
    rt.block_on(Session::new_with_opts(dir, opts)).unwrap()
}

fn seed_file(rt: &Runtime, seeder: &Arc<Session>, dir: &Path, data: &[u8]) -> (Id20, Vec<u8>) {
    std::fs::create_dir_all(dir).unwrap();
    let path = dir.join("data.bin");
    std::fs::write(&path, data).unwrap();
    let opts = librqbit::CreateTorrentOptions {
        piece_length: Some(65536),
        ..Default::default()
    };
    let (created, _) = rt
        .block_on(seeder.create_and_serve_torrent(&path, opts))
        .unwrap();
    (created.info_hash(), created.as_bytes().unwrap().to_vec())
}

fn add_from(
    rt: &Runtime,
    session: &Arc<Session>,
    torrent: &[u8],
    peer: SocketAddr,
) -> Arc<ManagedTorrent> {
    let opts = AddTorrentOptions {
        initial_peers: Some(vec![peer]),
        overwrite: true,
        ..Default::default()
    };
    rt.block_on(session.add_torrent(AddTorrent::from_bytes(torrent.to_vec()), Some(opts)))
        .unwrap()
        .into_handle()
        .unwrap()
}

fn fetch_from(rt: &Runtime, session: &Arc<Session>, torrent: &[u8], peer: SocketAddr) {
    let handle = add_from(rt, session, torrent, peer);
    rt.block_on(async {
        tokio::time::timeout(Duration::from_secs(30), handle.wait_until_completed())
            .await
            .expect("download timed out")
            .unwrap();
    });
}

/// Relays one connection to `target`, optionally speaking SOCKS5 first, and returns the
/// first bytes the client sent.
fn relay(target: SocketAddr, socks: bool) -> (SocketAddr, std::sync::mpsc::Receiver<Vec<u8>>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        let (mut client, _) = listener.accept().unwrap();
        if socks {
            let mut head = [0u8; 2];
            client.read_exact(&mut head).unwrap();
            client.read_exact(&mut vec![0; head[1] as usize]).unwrap();
            client.write_all(&[5, 0]).unwrap();
            client.read_exact(&mut [0u8; 10]).unwrap();
            client.write_all(&[5, 0, 0, 1, 0, 0, 0, 0, 0, 0]).unwrap();
        }
        let mut first = vec![0u8; 20];
        client.read_exact(&mut first).unwrap();
        let mut server = std::net::TcpStream::connect(target).unwrap();
        server.write_all(&first).unwrap();
        tx.send(first).unwrap();
        let (mut c2, mut s2) = (client.try_clone().unwrap(), server.try_clone().unwrap());
        std::thread::spawn(move || std::io::copy(&mut s2, &mut c2));
        let _ = std::io::copy(&mut client, &mut server);
    });
    (addr, rx)
}

#[test]
fn encrypted_transfers_work_over_every_transport() {
    let rt = Runtime::new().unwrap();
    let data: Vec<u8> = (0..1_000_000u32).map(|i| (i * 31 % 251) as u8).collect();
    for (name, mode) in [
        ("tcp", ListenerMode::TcpOnly),
        ("socks", ListenerMode::TcpOnly),
        ("utp", ListenerMode::UtpOnly),
    ] {
        let dir = TempDir::new(name);
        let seeder = local_session(&rt, dir.0.join("seed"), mode, None, Encryption::Require);
        let (id, torrent) = seed_file(&rt, &seeder, &dir.0.join("seed"), &data);
        let addr = seeder.listen_addr().unwrap();

        let (peer, proxy, wire) = match name {
            "tcp" => {
                let (relay, wire) = relay(addr, false);
                (relay, None, Some(wire))
            }
            "socks" => {
                let (relay, wire) = relay(addr, true);
                (addr, Some(format!("socks5://{relay}")), Some(wire))
            }
            _ => (addr, None, None),
        };
        let client = local_session(&rt, dir.0.join("dl"), mode, proxy, Encryption::Require);
        fetch_from(&rt, &client, &torrent, peer);
        assert!(std::fs::read(dir.0.join("dl/data.bin")).unwrap() == data);
        if let Some(wire) = wire {
            assert_ne!(wire.recv().unwrap(), BT_HEADER, "{name} was not encrypted");
        }

        if name == "tcp" {
            assert!(!plain_handshake_accepted(addr, id));
        }
        rt.block_on(client.stop());
        rt.block_on(seeder.stop());
    }
}

fn plain_handshake_accepted(addr: SocketAddr, id: Id20) -> bool {
    let mut s = std::net::TcpStream::connect(addr).unwrap();
    s.set_read_timeout(Some(Duration::from_secs(10))).unwrap();
    let mut hs = BT_HEADER.to_vec();
    hs.extend([0u8; 8]);
    hs.extend(id.0);
    hs.extend([b'x'; 20]);
    s.write_all(&hs).unwrap();
    s.read_exact(&mut hs).is_ok() && hs[28..48] == id.0
}

/// Relays every connection to `target` and reports whether each one opened encrypted.
fn watch_relay(target: SocketAddr) -> (SocketAddr, std::sync::mpsc::Receiver<bool>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        for client in listener.incoming() {
            let mut client = client.unwrap();
            let mut first = [0u8; 20];
            client.read_exact(&mut first).unwrap();
            let _ = tx.send(first != BT_HEADER);
            let mut server = std::net::TcpStream::connect(target).unwrap();
            server.write_all(&first).unwrap();
            let (mut c2, mut s2) = (client.try_clone().unwrap(), server.try_clone().unwrap());
            std::thread::spawn(move || {
                let _ = std::io::copy(&mut s2, &mut c2);
                let _ = c2.shutdown(std::net::Shutdown::Both);
            });
            std::thread::spawn(move || {
                let _ = std::io::copy(&mut client, &mut server);
                let _ = server.shutdown(std::net::Shutdown::Both);
            });
        }
    });
    (addr, rx)
}

#[test]
fn encryption_modes_choose_the_handshake() {
    use Encryption::{Auto, Off, Require};
    let rt = Runtime::new().unwrap();
    let data = vec![5u8; 100_000];
    let tcp = ListenerMode::TcpOnly;
    for (seed_mode, client_mode, expected) in [
        (Auto, Auto, &[false][..]),
        (Require, Auto, &[false, true]),
        (Off, Auto, &[false]),
        (Auto, Require, &[true]),
        (Auto, Off, &[false]),
    ] {
        let dir = TempDir::new("modes");
        let seeder = local_session(&rt, dir.0.join("seed"), tcp, None, seed_mode);
        let (id, torrent) = seed_file(&rt, &seeder, &dir.0.join("seed"), &data);
        let addr = seeder.listen_addr().unwrap();
        assert_eq!(plain_handshake_accepted(addr, id), seed_mode != Require);

        let (peer, wire) = watch_relay(addr);
        let client = local_session(&rt, dir.0.join("dl"), tcp, None, client_mode);
        fetch_from(&rt, &client, &torrent, peer);
        assert_eq!(wire.try_iter().collect::<Vec<_>>(), expected);
        if seed_mode == Require {
            // The next connection to this peer starts encrypted.
            let (_, again) = seed_file(&rt, &seeder, &dir.0.join("seed2"), &[6u8; 50_000]);
            rt.block_on(client.delete(TorrentIdOrHash::Hash(id), true))
                .unwrap();
            fetch_from(&rt, &client, &again, peer);
            assert_eq!(wire.try_iter().collect::<Vec<_>>(), [true]);
        }
        rt.block_on(client.stop());
        rt.block_on(seeder.stop());
    }

    // Mismatched strict modes make one attempt and give up.
    for (seed_mode, client_mode) in [(Off, Require), (Require, Off)] {
        let dir = TempDir::new("strict");
        let seeder = local_session(&rt, dir.0.join("seed"), tcp, None, seed_mode);
        let (_, torrent) = seed_file(&rt, &seeder, &dir.0.join("seed"), &data);
        let (peer, wire) = watch_relay(seeder.listen_addr().unwrap());
        let client = local_session(&rt, dir.0.join("dl"), tcp, None, client_mode);
        let handle = add_from(&rt, &client, &torrent, peer);
        let first = wire.recv_timeout(Duration::from_secs(10)).unwrap();
        assert_eq!(first, client_mode == Require);
        assert!(wire.recv_timeout(Duration::from_secs(1)).is_err());
        assert_eq!(handle.stats().progress_bytes, 0);
        rt.block_on(client.stop());
        rt.block_on(seeder.stop());
    }
}

/// Hangs up on every connection and logs whether each one opened encrypted.
fn refusing_peer(log: std::sync::mpsc::Sender<bool>) -> SocketAddr {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    std::thread::spawn(move || {
        for client in listener.incoming() {
            let mut client = client.unwrap();
            let mut first = [0u8; 20];
            if client.read_exact(&mut first).is_ok() {
                std::thread::sleep(Duration::from_millis(20));
                if log.send(first != BT_HEADER).is_err() {
                    return;
                }
            }
        }
    });
    addr
}

#[test]
fn auto_mode_limits_retries() {
    let rt = Runtime::new().unwrap();
    let dir = TempDir::new("retries");
    let tcp = ListenerMode::TcpOnly;
    let seeder = local_session(&rt, dir.0.join("seed"), tcp, None, Encryption::Require);
    let (id, torrent) = seed_file(&rt, &seeder, &dir.0.join("seed"), &[5u8; 50_000]);
    let magnet = format!("magnet:?xt=urn:btih:{}", id.as_string());
    let resolve = |client: &Arc<Session>, peers: Vec<SocketAddr>, wait: u64| {
        let opts = AddTorrentOptions {
            list_only: true,
            initial_peers: Some(peers),
            peer_opts: Some(librqbit::PeerConnectionOptions {
                read_write_timeout: Some(Duration::from_secs(wait)),
                ..Default::default()
            }),
            ..Default::default()
        };
        rt.block_on(async {
            let add = client.add_torrent(AddTorrent::from_url(&magnet), Some(opts));
            tokio::time::timeout(Duration::from_secs(15), add)
                .await
                .expect("magnet lookup hung")
                .is_ok()
        })
    };
    let client = local_session(&rt, dir.0.join("dl"), tcp, None, Encryption::Auto);

    // Untried peers are asked before any refusal is retried with encryption.
    let (tx, log) = std::sync::mpsc::channel();
    let peers: Vec<_> = (0..48).map(|_| refusing_peer(tx.clone())).collect();
    assert!(!resolve(&client, peers.clone(), 10));
    let seen: Vec<bool> = log.try_iter().collect();
    assert_eq!(seen.len(), 96);
    assert_eq!(seen.iter().filter(|&&encrypted| encrypted).count(), 48);
    // Lookups run 16 at a time, so the last 16 plain attempts may overlap the first retries.
    assert!(!seen[..32].contains(&true));

    // A peer that refused both ways gets a single plain attempt from then on.
    add_from(&rt, &client, &torrent, peers[0]);
    assert!(!log.recv_timeout(Duration::from_secs(10)).unwrap());
    assert!(log.recv_timeout(Duration::from_millis(500)).is_err());

    // A silent peer is waited on and not retried.
    let silent = TcpListener::bind("127.0.0.1:0").unwrap();
    assert!(!resolve(&client, vec![silent.local_addr().unwrap()], 1));
    silent.accept().unwrap();
    silent.set_nonblocking(true).unwrap();
    assert!(silent.accept().is_err());

    // The deferred retry still reaches a peer that requires encryption.
    assert!(resolve(&client, vec![seeder.listen_addr().unwrap()], 10));
    rt.block_on(client.stop());
    rt.block_on(seeder.stop());
}

/// Manual check against another client. Set KITE_INTEROP_DIR to a folder holding
/// `seed/data.bin` and `data.torrent`. With KITE_INTEROP_PEER set, downloads from that
/// peer; otherwise seeds and writes the listen address to `addr`.
/// KITE_INTEROP_ENCRYPTION picks `require` or `off`; the default is automatic.
#[test]
#[ignore]
fn interop_with_external_client() {
    let dir = PathBuf::from(std::env::var("KITE_INTEROP_DIR").unwrap());
    let mode = if std::env::var("KITE_INTEROP_UTP").is_ok() {
        ListenerMode::UtpOnly
    } else {
        ListenerMode::TcpOnly
    };
    let encryption = match std::env::var("KITE_INTEROP_ENCRYPTION").as_deref() {
        Ok("require") => Encryption::Require,
        Ok("off") => Encryption::Off,
        _ => Encryption::Auto,
    };
    let rt = Runtime::new().unwrap();
    let torrent = std::fs::read(dir.join("data.torrent")).unwrap();
    let data = std::fs::read(dir.join("seed/data.bin")).unwrap();
    if let Ok(peer) = std::env::var("KITE_INTEROP_PEER") {
        let client = local_session(&rt, dir.join("dl"), mode, None, encryption);
        fetch_from(&rt, &client, &torrent, peer.parse().unwrap());
        assert!(std::fs::read(dir.join("dl/data.bin")).unwrap() == data);
    } else {
        let seeder = local_session(&rt, dir.join("seed"), mode, None, encryption);
        let opts = AddTorrentOptions {
            overwrite: true,
            ..Default::default()
        };
        rt.block_on(seeder.add_torrent(AddTorrent::from_bytes(torrent), Some(opts)))
            .unwrap();
        std::fs::write(dir.join("addr"), seeder.listen_addr().unwrap().to_string()).unwrap();
        let deadline = Instant::now() + Duration::from_secs(40);
        while !dir.join("done").exists() && Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(50));
        }
    }
}
