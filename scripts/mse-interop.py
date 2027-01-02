#!/usr/bin/env python3
"""Checks peer encryption against libtorrent (needs python3-libtorrent).

Usage: scripts/mse-interop.py
"""
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import libtorrent as lt

CORE = Path(__file__).resolve().parent.parent / "core"
# libtorrent: policy 0 = forced, 1 = enabled, 2 = disabled; level 1 = plaintext, 2 = RC4.
MODES = {"rc4": (0, 2), "handshake-only": (0, 1), "off": (2, 3), "either": (1, 3)}
# (KiteTorrent mode, libtorrent mode, expected result)
CASES = [
    ("auto", "rc4", "rc4"),
    ("auto", "handshake-only", "handshake-only"),
    ("auto", "off", "off"),
    ("require", "either", "rc4"),
    ("off", "either", "off"),
]


def wait(cond, what, timeout=30):
    end = time.time() + timeout
    while not cond():
        if time.time() > end:
            raise RuntimeError(f"timed out waiting for {what}")
        time.sleep(0.02)


def peer_flags(handle, seen):
    for p in handle.get_peer_info():
        if p.flags & (lt.peer_info.handshake | lt.peer_info.connecting):
            continue
        if p.flags & lt.peer_info.rc4_encrypted:
            seen.add("rc4")
        elif p.flags & lt.peer_info.plaintext_encrypted:
            seen.add("handshake-only")
        else:
            seen.add("off")


def run(work, kite_mode, mode, expected, transport, kite_downloads):
    policy, level = MODES[mode]
    utp = transport == "utp"
    ses = lt.session({
        "listen_interfaces": "127.0.0.1:0",
        "enable_dht": False, "enable_lsd": False,
        "enable_upnp": False, "enable_natpmp": False,
        "enable_incoming_tcp": not utp, "enable_outgoing_tcp": not utp,
        "enable_incoming_utp": utp, "enable_outgoing_utp": utp,
        "out_enc_policy": policy, "in_enc_policy": policy,
        "allowed_enc_level": level, "prefer_rc4": True,
        "allow_multiple_connections_per_ip": True,
        # Slow enough to observe the negotiated encryption.
        "upload_rate_limit": 4_000_000, "download_rate_limit": 4_000_000,
    })
    # Local peers are exempt from rate limits unless moved to the global class.
    classes = lt.ip_filter()
    classes.add_rule("0.0.0.0", "255.255.255.255", 1 << lt.session.global_peer_class_id)
    ses.set_peer_class_filter(classes)

    seed = work / "seed"
    seed.mkdir()
    data = os.urandom(3_000_000)
    (seed / "data.bin").write_bytes(data)
    fs = lt.file_storage()
    lt.add_files(fs, str(seed / "data.bin"))
    ct = lt.create_torrent(fs, 65536, lt.create_torrent.v1_only)
    lt.set_piece_hashes(ct, str(seed))
    (work / "data.torrent").write_bytes(lt.bencode(ct.generate()))

    params = lt.add_torrent_params()
    params.ti = lt.torrent_info(str(work / "data.torrent"))
    params.save_path = str(seed if kite_downloads else work / "lt")
    params.flags &= ~(lt.torrent_flags.auto_managed | lt.torrent_flags.paused)
    handle = ses.add_torrent(params)

    env = dict(os.environ, KITE_INTEROP_DIR=str(work), KITE_INTEROP_ENCRYPTION=kite_mode)
    if utp:
        env["KITE_INTEROP_UTP"] = "1"
    if kite_downloads:
        wait(lambda: handle.status().is_seeding, "libtorrent seed")
        env["KITE_INTEROP_PEER"] = f"127.0.0.1:{ses.listen_port()}"

    kite = subprocess.Popen(
        ["cargo", "test", "-q", "--lib", "interop_with_external_client", "--", "--ignored"],
        cwd=CORE, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    seen = set()
    try:
        if kite_downloads:
            wait(lambda: (peer_flags(handle, seen), kite.poll())[1] is not None, "download", 60)
        else:
            addr = work / "addr"
            wait(lambda: addr.exists() and addr.read_text(), "KiteTorrent seed", 60)
            host, port = addr.read_text().split(":")
            handle.connect_peer((host, int(port)))
            wait(lambda: (peer_flags(handle, seen), handle.status().is_seeding)[1], "upload")
            handle.flush_cache()
            out = work / "lt" / "data.bin"
            wait(lambda: out.exists() and out.read_bytes() == data, "data on disk")
            (work / "done").touch()
        output, _ = kite.communicate(timeout=60)
    finally:
        kite.kill()
        kite.wait()
    if kite.returncode or seen != {expected}:
        raise RuntimeError(f"exit {kite.returncode}, negotiated {seen}\n{output}")


def main():
    subprocess.run(["cargo", "test", "-q", "--lib", "--no-run"], cwd=CORE, check=True)
    failed = 0
    for transport in ("tcp", "utp"):
        for kite_mode, mode, expected in CASES:
            for kite_downloads in (True, False):
                name = f"{transport} {kite_mode}/{mode} {'outgoing' if kite_downloads else 'incoming'}"
                with tempfile.TemporaryDirectory() as tmp:
                    try:
                        run(Path(tmp), kite_mode, mode, expected, transport, kite_downloads)
                        print("ok  ", name, flush=True)
                    except Exception as e:
                        failed += 1
                        print("FAIL", name, e, flush=True)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
