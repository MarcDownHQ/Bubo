use std::{
    fs::{self, OpenOptions},
    io::{self, Write},
    net::TcpStream,
    os::{fd::AsRawFd, unix::fs::OpenOptionsExt},
    path::Path,
    time::{Duration, Instant},
};

use anyhow::{Context, Result, ensure};
use openssl::{
    asn1::Asn1Time,
    bn::{BigNum, MsbOption},
    ec::{EcGroup, EcKey},
    hash::MessageDigest,
    nid::Nid,
    pkey::PKey,
    sha::sha256,
    ssl::{
        Error, ErrorCode, Ssl, SslContext, SslMethod, SslOptions, SslSessionCacheMode, SslStream,
        SslVerifyMode, SslVersion,
    },
    x509::{X509, X509Name},
};
use serde_json::Value;

pub(super) type Fingerprint = [u8; 32];

fn generate_pem() -> Result<Vec<u8>> {
    let group = EcGroup::from_curve_name(Nid::X9_62_PRIME256V1)?;
    let key = PKey::from_ec_key(EcKey::generate(&group)?)?;
    let mut name = X509Name::builder()?;
    name.append_entry_by_text("CN", "Bubo Nightglass")?;
    let name = name.build();
    let mut serial = BigNum::new()?;
    serial.rand(128, MsbOption::ONE, false)?;
    let mut cert = X509::builder()?;
    cert.set_version(2)?;
    cert.set_serial_number(serial.to_asn1_integer()?.as_ref())?;
    cert.set_issuer_name(&name)?;
    cert.set_subject_name(&name)?;
    cert.set_pubkey(&key)?;
    cert.set_not_before(Asn1Time::days_from_now(0)?.as_ref())?;
    cert.set_not_after(Asn1Time::days_from_now(3650)?.as_ref())?;
    cert.sign(&key, MessageDigest::sha256())?;
    let mut pem = key.private_key_to_pem_pkcs8()?;
    pem.extend(cert.build().to_pem()?);
    Ok(pem)
}

pub(super) fn identity(path: &Path) -> Result<(SslContext, Fingerprint)> {
    if !path.try_exists()? {
        let pem = generate_pem()?;
        OpenOptions::new()
            .create_new(true)
            .write(true)
            .mode(0o600)
            .open(path)?
            .write_all(&pem)?;
    }
    let pem = fs::read(path)?;
    let cert = X509::from_pem(&pem)?;
    let key = PKey::private_key_from_pem(&pem)?;
    let mut ctx = SslContext::builder(SslMethod::tls_server())?;
    ctx.set_min_proto_version(Some(SslVersion::TLS1_3))?;
    ctx.set_options(SslOptions::NO_TICKET);
    ctx.set_session_cache_mode(SslSessionCacheMode::OFF);
    ctx.set_num_tickets(0)?;
    ctx.set_certificate(&cert)?;
    ctx.set_private_key(&key)?;
    ctx.check_private_key()?;
    ctx.set_verify_callback(
        SslVerifyMode::PEER | SslVerifyMode::FAIL_IF_NO_PEER_CERT,
        |_, chain| chain.error_depth() == 0,
    );
    Ok((ctx.build(), sha256(&cert.to_der()?)))
}

pub(super) fn wait(fd: &impl AsRawFd, events: i16, deadline: Instant) -> io::Result<bool> {
    let mut poll = libc::pollfd {
        fd: fd.as_raw_fd(),
        events,
        revents: 0,
    };
    loop {
        let left = deadline.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Ok(false);
        }
        let count = unsafe { libc::poll(&mut poll, 1, left.as_millis() as i32 + 1) };
        if count >= 0 {
            return Ok(count != 0);
        }
        let error = io::Error::last_os_error();
        if error.kind() != io::ErrorKind::Interrupted {
            return Err(error);
        }
    }
}

pub(super) enum Frame {
    Message(Value),
    Packet(u8, Vec<u8>),
}

pub(super) struct Wire {
    tls: SslStream<TcpStream>,
    pub peer: Fingerprint,
}

impl Wire {
    pub fn accept(socket: TcpStream, ctx: &SslContext) -> Result<Self> {
        socket.set_nonblocking(true)?;
        let mut tls = SslStream::new(Ssl::new(ctx)?, socket)?;
        Self::transfer(
            &mut tls,
            Instant::now() + Duration::from_secs(8),
            SslStream::accept,
        )?;
        let cert = tls
            .ssl()
            .peer_certificate()
            .context("missing client certificate")?;
        Ok(Self {
            tls,
            peer: sha256(&cert.to_der()?),
        })
    }

    pub fn socket(&self) -> &TcpStream {
        self.tls.get_ref()
    }

    pub fn readable(&self, deadline: Instant) -> io::Result<bool> {
        Ok(self.tls.ssl().pending() > 0 || wait(self.socket(), libc::POLLIN, deadline)?)
    }

    fn transfer<T>(
        tls: &mut SslStream<TcpStream>,
        deadline: Instant,
        mut op: impl FnMut(&mut SslStream<TcpStream>) -> Result<T, Error>,
    ) -> Result<T> {
        loop {
            let events = match op(tls) {
                Ok(value) => return Ok(value),
                Err(e) if e.code() == ErrorCode::WANT_READ => libc::POLLIN,
                Err(e) if e.code() == ErrorCode::WANT_WRITE => libc::POLLOUT,
                Err(e) => return Err(e.into()),
            };
            ensure!(wait(tls.get_ref(), events, deadline)?, "TLS timeout");
        }
    }

    pub fn send(&mut self, message: Value) -> Result<()> {
        let mut packet = vec![0; 5];
        serde_json::to_writer(&mut packet, &message)?;
        let size = (packet.len() - 4) as u32;
        packet[..4].copy_from_slice(&size.to_be_bytes());
        let deadline = Instant::now() + Duration::from_secs(4);
        let mut remaining = packet.as_slice();
        while !remaining.is_empty() {
            let n = Self::transfer(&mut self.tls, deadline, |tls| tls.ssl_write(remaining))?;
            ensure!(n > 0, "TLS closed");
            remaining = &remaining[n..];
        }
        Ok(())
    }

    fn read(&mut self, mut buf: &mut [u8], deadline: Instant) -> Result<()> {
        while !buf.is_empty() {
            let n = Self::transfer(&mut self.tls, deadline, |tls| tls.ssl_read(buf))?;
            ensure!(n > 0, "TLS closed");
            buf = &mut buf[n..];
        }
        Ok(())
    }

    fn read_frame(&mut self, media: bool, deadline: Instant) -> Result<(u8, Vec<u8>)> {
        let mut header = [0; 5];
        self.read(&mut header, deadline)?;
        let size = u32::from_be_bytes(header[..4].try_into()?) as usize;
        let kind = header[4];
        let valid = match kind {
            0 => (2..=262_145).contains(&size),
            1 | 2 => media && (11..=8_388_618).contains(&size),
            _ => false,
        };
        ensure!(valid, "invalid frame header");
        let mut body = vec![0; size - 1];
        self.read(&mut body, deadline)?;
        Ok((kind, body))
    }

    fn json(body: &[u8]) -> Result<Value> {
        ensure!(
            body.iter().filter(|&&b| matches!(b, b'[' | b'{')).count() <= 64,
            "complex message"
        );
        let message: Value = serde_json::from_slice(body)?;
        ensure!(message["t"].is_string(), "missing message type");
        Ok(message)
    }

    pub fn media(&mut self, deadline: Instant) -> Result<Frame> {
        match self.read_frame(true, deadline)? {
            (0, body) => Ok(Frame::Message(Self::json(&body)?)),
            (kind, body) => Ok(Frame::Packet(kind, body)),
        }
    }

    pub fn message(&mut self, deadline: Instant) -> Result<Value> {
        let (_, body) = self.read_frame(false, deadline)?;
        Self::json(&body)
    }

    pub fn expect(&mut self, kind: &str, seconds: u64) -> Result<Value> {
        let msg = self.message(Instant::now() + Duration::from_secs(seconds))?;
        ensure!(msg["t"] == kind, "unexpected message");
        Ok(msg)
    }
}
