//! KiteTorrent patch: Message Stream Encryption / Protocol Encryption (MSE/PE).
//! Obfuscates peer traffic; it is not strong privacy (RC4, unauthenticated DH).

use std::{
    collections::HashMap,
    io::IoSliceMut,
    net::SocketAddr,
    pin::Pin,
    task::{Context, Poll},
};

use anyhow::{Context as _, bail};
use librqbit_core::Id20;
use num_bigint::BigUint;
use parking_lot::Mutex;
use sha1w::{ISha1, Sha1};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, ReadBuf};

use crate::{
    type_aliases::{BoxAsyncReadVectored, BoxAsyncWrite},
    vectored_traits::AsyncReadVectored,
};

const PRIME: &[u8] = b"FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74\
020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245\
E485B576625E7EC6F44C42E9A63A36210000000000090563";
const KEY_LEN: usize = 96;
const MAX_PAD: usize = 512;
const VC: [u8; 8] = [0; 8];
const CRYPTO_PLAINTEXT: u32 = 1;
const CRYPTO_RC4: u32 = 2;
const WRITE_CHUNK: usize = 16 * 1024;
const MAX_REMEMBERED_PEERS: usize = 4096;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Encryption {
    /// Connect in plaintext and use encryption when a peer needs it.
    #[default]
    Auto,
    /// Only fully encrypted connections.
    Require,
    Off,
}

/// Encryption policy for one session, plus what it learned about peers.
#[derive(Debug, Default)]
pub(crate) struct Policy {
    pub mode: Encryption,
    // true: the peer needed encryption. false: it refused both handshakes.
    peers: Mutex<HashMap<SocketAddr, bool>>,
}

impl Policy {
    pub fn new(mode: Encryption) -> Self {
        Policy {
            mode,
            ..Default::default()
        }
    }

    /// Whether to encrypt the first attempt to `addr`, and whether to retry the other way.
    pub fn plan(&self, addr: SocketAddr) -> (bool, bool) {
        match self.mode {
            Encryption::Auto => match self.peers.lock().get(&addr) {
                Some(&encrypted) => (encrypted, encrypted),
                None => (false, true),
            },
            Encryption::Require => (true, false),
            Encryption::Off => (false, false),
        }
    }

    pub fn remember(&self, addr: SocketAddr, encrypted: bool) {
        if self.mode != Encryption::Auto {
            return;
        }
        if encrypted {
            self.store(addr, true);
        } else {
            self.peers.lock().remove(&addr);
        }
    }

    /// Most peers that refuse both handshakes are unusable, so stop retrying them.
    pub fn remember_refused(&self, addr: SocketAddr) {
        self.store(addr, false);
    }

    fn store(&self, addr: SocketAddr, encrypted: bool) {
        let mut peers = self.peers.lock();
        if peers.len() >= MAX_REMEMBERED_PEERS {
            peers.clear();
        }
        peers.insert(addr, encrypted);
    }
}

fn allowed(mode: Encryption) -> u32 {
    match mode {
        Encryption::Auto => CRYPTO_PLAINTEXT | CRYPTO_RC4,
        Encryption::Require => CRYPTO_RC4,
        Encryption::Off => 0,
    }
}

#[derive(Clone)]
struct Rc4 {
    s: [u8; 256],
    i: u8,
    j: u8,
}

impl Rc4 {
    fn new(key: &[u8]) -> Self {
        let mut s: [u8; 256] = std::array::from_fn(|i| i as u8);
        let mut j = 0u8;
        for i in 0..256 {
            j = j.wrapping_add(s[i]).wrapping_add(key[i % key.len()]);
            s.swap(i, j as usize);
        }
        Rc4 { s, i: 0, j: 0 }
    }

    fn apply(&mut self, data: &mut [u8]) {
        // Locals and explicit swaps compile to much faster code under opt-level "s".
        let s = &mut self.s;
        let (mut i, mut j) = (self.i, self.j);
        for byte in data {
            i = i.wrapping_add(1);
            let a = s[i as usize];
            j = j.wrapping_add(a);
            let b = s[j as usize];
            s[i as usize] = b;
            s[j as usize] = a;
            *byte ^= s[a.wrapping_add(b) as usize];
        }
        (self.i, self.j) = (i, j);
    }
}

struct Reader {
    inner: BoxAsyncReadVectored,
    // Bytes already read and decrypted, served before the socket.
    prefix: Vec<u8>,
    cipher: Option<Rc4>,
}

impl AsyncRead for Reader {
    fn poll_read(
        self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &mut ReadBuf<'_>,
    ) -> Poll<std::io::Result<()>> {
        let this = self.get_mut();
        if !this.prefix.is_empty() {
            let n = this.prefix.len().min(buf.remaining());
            buf.put_slice(&this.prefix[..n]);
            this.prefix.drain(..n);
            return Poll::Ready(Ok(()));
        }
        let start = buf.filled().len();
        let res = Pin::new(&mut this.inner).poll_read(cx, buf);
        if let (Poll::Ready(Ok(())), Some(cipher)) = (&res, this.cipher.as_mut()) {
            cipher.apply(&mut buf.filled_mut()[start..]);
        }
        res
    }
}

impl AsyncReadVectored for Reader {
    fn poll_read_vectored(
        self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        vec: &mut [IoSliceMut<'_>],
    ) -> Poll<std::io::Result<usize>> {
        let this = self.get_mut();
        if !this.prefix.is_empty() {
            let mut n = 0;
            for slice in vec.iter_mut() {
                let len = slice.len().min(this.prefix.len() - n);
                slice[..len].copy_from_slice(&this.prefix[n..n + len]);
                n += len;
            }
            this.prefix.drain(..n);
            return Poll::Ready(Ok(n));
        }
        let Some(cipher) = this.cipher.as_mut() else {
            return Pin::new(&mut this.inner).poll_read_vectored(cx, vec);
        };
        // uTP advances the slices it fills, which would hide the bytes from decryption.
        let Some(slice) = vec.iter_mut().find(|s| !s.is_empty()) else {
            return Poll::Ready(Ok(0));
        };
        let mut buf = ReadBuf::new(slice);
        std::task::ready!(Pin::new(&mut this.inner).poll_read(cx, &mut buf))?;
        cipher.apply(buf.filled_mut());
        Poll::Ready(Ok(buf.filled().len()))
    }
}

struct Writer {
    inner: BoxAsyncWrite,
    cipher: Rc4,
    buf: Vec<u8>,
}

impl AsyncWrite for Writer {
    fn poll_write(
        self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        data: &[u8],
    ) -> Poll<std::io::Result<usize>> {
        let this = self.get_mut();
        this.buf.clear();
        this.buf
            .extend_from_slice(&data[..data.len().min(WRITE_CHUNK)]);
        let mut next = this.cipher.clone();
        next.apply(&mut this.buf);
        let res = Pin::new(&mut this.inner).poll_write(cx, &this.buf);
        // The key stream must advance only by what the socket accepted.
        if let Poll::Ready(Ok(n)) = res {
            if n == this.buf.len() {
                this.cipher = next;
            } else {
                this.cipher.apply(&mut this.buf[..n]);
            }
        }
        res
    }

    fn poll_flush(self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
        Pin::new(&mut self.get_mut().inner).poll_flush(cx)
    }

    fn poll_shutdown(self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
        Pin::new(&mut self.get_mut().inner).poll_shutdown(cx)
    }
}

fn hash(parts: &[&[u8]]) -> [u8; 20] {
    let mut h = Sha1::new();
    for part in parts {
        h.update(part);
    }
    h.finish()
}

fn cipher(name: &[u8], secret: &[u8], info_hash: Id20) -> Rc4 {
    let mut rc4 = Rc4::new(&hash(&[name, secret, &info_hash.0]));
    rc4.apply(&mut [0u8; 1024]);
    rc4
}

fn random_pad() -> Vec<u8> {
    let len = rand::random::<u16>() as usize % (MAX_PAD + 1);
    (0..len).map(|_| rand::random()).collect()
}

struct Dh {
    private: BigUint,
    prime: BigUint,
}

impl Dh {
    fn new() -> anyhow::Result<Self> {
        Ok(Dh {
            private: BigUint::from_bytes_be(&rand::random::<[u8; 20]>()),
            prime: BigUint::parse_bytes(PRIME, 16).context("invalid prime")?,
        })
    }

    fn pow(&self, base: &BigUint) -> [u8; KEY_LEN] {
        let bytes = base.modpow(&self.private, &self.prime).to_bytes_be();
        let mut out = [0u8; KEY_LEN];
        out[KEY_LEN - bytes.len()..].copy_from_slice(&bytes);
        out
    }

    async fn send_public(&self, write: &mut BoxAsyncWrite) -> anyhow::Result<()> {
        let mut msg = self.pow(&BigUint::from(2u8)).to_vec();
        msg.extend(random_pad());
        write.write_all(&msg).await?;
        Ok(())
    }

    fn secret(&self, peer_public: &[u8]) -> [u8; KEY_LEN] {
        self.pow(&BigUint::from_bytes_be(peer_public))
    }
}

async fn read_decrypt(
    read: &mut BoxAsyncReadVectored,
    rc4: &mut Rc4,
    len: usize,
) -> anyhow::Result<Vec<u8>> {
    let mut buf = vec![0; len];
    read.read_exact(&mut buf).await?;
    rc4.apply(&mut buf);
    Ok(buf)
}

// Skips the peer's random padding, consuming everything up to and including `marker`.
async fn sync_to(read: &mut BoxAsyncReadVectored, marker: &[u8]) -> anyhow::Result<()> {
    let mut window = vec![0; marker.len()];
    read.read_exact(&mut window).await?;
    for _ in 0..=MAX_PAD {
        if window == marker {
            return Ok(());
        }
        window.rotate_left(1);
        window[marker.len() - 1] = read.read_u8().await?;
    }
    bail!("MSE synchronization marker not found")
}

fn wrap(
    read: BoxAsyncReadVectored,
    write: BoxAsyncWrite,
    ciphers: Option<(Rc4, Rc4)>,
    prefix: Vec<u8>,
) -> (BoxAsyncReadVectored, BoxAsyncWrite) {
    let (decrypt, write): (_, BoxAsyncWrite) = match ciphers {
        Some((decrypt, encrypt)) => (
            Some(decrypt),
            Box::new(Writer {
                inner: write,
                cipher: encrypt,
                buf: Vec::new(),
            }),
        ),
        None => (None, write),
    };
    let read = Reader {
        inner: read,
        prefix,
        cipher: decrypt,
    };
    (Box::new(read), write)
}

/// Encrypted handshake for a connection we opened. `initial` is sent inside it.
pub(crate) async fn initiate(
    mut read: BoxAsyncReadVectored,
    mut write: BoxAsyncWrite,
    info_hash: Id20,
    initial: &[u8],
    mode: Encryption,
) -> anyhow::Result<(BoxAsyncReadVectored, BoxAsyncWrite)> {
    let dh = Dh::new()?;
    dh.send_public(&mut write).await?;
    let mut peer_public = [0u8; KEY_LEN];
    read.read_exact(&mut peer_public).await?;
    let secret = dh.secret(&peer_public);

    let mut encrypt = cipher(b"keyA", &secret, info_hash);
    let mut decrypt = cipher(b"keyB", &secret, info_hash);

    let mut req = hash(&[b"req2", &info_hash.0]);
    for (a, b) in req.iter_mut().zip(hash(&[b"req3", &secret])) {
        *a ^= b;
    }
    let offer = allowed(mode);
    let mut body = VC.to_vec();
    body.extend(offer.to_be_bytes());
    body.extend(0u16.to_be_bytes());
    body.extend(u16::try_from(initial.len())?.to_be_bytes());
    body.extend(initial);
    encrypt.apply(&mut body);
    let mut msg = hash(&[b"req1", &secret]).to_vec();
    msg.extend(req);
    msg.extend(body);
    write.write_all(&msg).await?;

    let mut marker = VC;
    decrypt.apply(&mut marker);
    sync_to(&mut read, &marker).await?;
    let head = read_decrypt(&mut read, &mut decrypt, 6).await?;
    let select = u32::from_be_bytes([head[0], head[1], head[2], head[3]]);
    let pad_len = u16::from_be_bytes([head[4], head[5]]) as usize;
    if pad_len > MAX_PAD {
        bail!("MSE padding too long");
    }
    read_decrypt(&mut read, &mut decrypt, pad_len).await?;

    let ciphers = match select & offer {
        CRYPTO_RC4 => Some((decrypt, encrypt)),
        CRYPTO_PLAINTEXT => None,
        other => bail!("peer selected unknown crypto method {other}"),
    };
    Ok(wrap(read, write, ciphers, Vec::new()))
}

/// Accepts either a plaintext or an encrypted incoming connection. The returned reader
/// starts at the BitTorrent handshake; the info hash is set if the peer used encryption.
pub(crate) async fn accept(
    mut read: BoxAsyncReadVectored,
    mut write: BoxAsyncWrite,
    info_hashes: Vec<Id20>,
    mode: Encryption,
) -> anyhow::Result<(BoxAsyncReadVectored, BoxAsyncWrite, Option<Id20>)> {
    let mut start = [0u8; 20];
    read.read_exact(&mut start).await?;
    if &start == b"\x13BitTorrent protocol" {
        if mode == Encryption::Require {
            bail!("encryption is required");
        }
        let (read, write) = wrap(read, write, None, start.to_vec());
        return Ok((read, write, None));
    }
    if info_hashes.is_empty() {
        bail!("no torrents for encrypted connection");
    }

    let mut peer_public = [0u8; KEY_LEN];
    peer_public[..20].copy_from_slice(&start);
    read.read_exact(&mut peer_public[20..]).await?;
    let dh = Dh::new()?;
    let secret = dh.secret(&peer_public);
    dh.send_public(&mut write).await?;

    sync_to(&mut read, &hash(&[b"req1", &secret])).await?;
    let mut req = [0u8; 20];
    read.read_exact(&mut req).await?;
    for (a, b) in req.iter_mut().zip(hash(&[b"req3", &secret])) {
        *a ^= b;
    }
    let info_hash = info_hashes
        .into_iter()
        .find(|h| hash(&[b"req2", &h.0]) == req)
        .context("didn't find a matching torrent for encrypted connection")?;

    let mut decrypt = cipher(b"keyA", &secret, info_hash);
    let mut encrypt = cipher(b"keyB", &secret, info_hash);
    let head = read_decrypt(&mut read, &mut decrypt, 14).await?;
    if head[..8] != VC {
        bail!("MSE verification constant mismatch");
    }
    let provide = u32::from_be_bytes([head[8], head[9], head[10], head[11]]);
    let pad_len = u16::from_be_bytes([head[12], head[13]]) as usize;
    if pad_len > MAX_PAD {
        bail!("MSE padding too long");
    }
    read_decrypt(&mut read, &mut decrypt, pad_len).await?;
    let len = read_decrypt(&mut read, &mut decrypt, 2).await?;
    let initial_len = u16::from_be_bytes([len[0], len[1]]) as usize;
    let initial = read_decrypt(&mut read, &mut decrypt, initial_len).await?;

    // Like libtorrent, save the CPU cost of RC4 unless the peer insists on it.
    let usable = provide & allowed(mode);
    let select = if usable & CRYPTO_PLAINTEXT != 0 {
        CRYPTO_PLAINTEXT
    } else if usable & CRYPTO_RC4 != 0 {
        CRYPTO_RC4
    } else {
        bail!("peer offered no supported crypto method");
    };
    let mut reply = VC.to_vec();
    reply.extend(select.to_be_bytes());
    reply.extend(0u16.to_be_bytes());
    encrypt.apply(&mut reply);
    write.write_all(&reply).await?;

    let ciphers = (select == CRYPTO_RC4).then_some((decrypt, encrypt));
    let (read, write) = wrap(read, write, ciphers, initial);
    Ok((read, write, Some(info_hash)))
}
