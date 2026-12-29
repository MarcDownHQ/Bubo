mod tls;

use std::{
    fs::{DirBuilder, File, OpenOptions},
    io::{self, Read, Write},
    net::{Shutdown, TcpStream},
    os::{
        fd::AsFd,
        unix::fs::{DirBuilderExt, OpenOptionsExt},
    },
    path::{Path, PathBuf},
    sync::{Arc, Mutex, OnceLock},
    time::{Duration, Instant},
};

use anyhow::{Context, Result, bail, ensure};
use base64::{Engine, engine::general_purpose::STANDARD};
use openssl::{
    memcmp,
    rand::rand_bytes,
    sha::{Sha256, sha256},
    ssl::SslContext,
};
use serde_json::{Value, json};

use crate::media::{Active, Cast, supported};
use tls::{Fingerprint, Frame, Wire};

const IDLE: Duration = Duration::from_secs(10);
const ATTACH: Duration = Duration::from_secs(8);
const REPORT: Duration = Duration::from_millis(300);

pub struct Receiver {
    tls: SslContext,
    fingerprint: Fingerprint,
    peers: PathBuf,
    pairing: Mutex<()>,
    session: Mutex<Option<Arc<Session>>>,
    active: Active,
}

struct Session {
    owner: Fingerprint,
    token: [u8; 32],
    media: OnceLock<TcpStream>,
    audio: bool,
    cast: Arc<Cast>,
}

fn decode(field: &Value) -> Result<[u8; 32]> {
    let encoded = field.as_str().context("missing base64 field")?;
    ensure!(encoded.len() == 44, "invalid field length");
    STANDARD
        .decode(encoded)?
        .try_into()
        .ok()
        .context("expected 32 bytes")
}

fn approval(input: impl AsFd, code: &str) -> Result<bool> {
    let mut input = File::from(input.as_fd().try_clone_to_owned()?);
    let deadline = Instant::now() + Duration::from_secs(90);
    let mut line = Vec::new();
    let mut byte = [0];
    while line.len() < 128 && tls::wait(&input, libc::POLLIN, deadline)? {
        if input.read(&mut byte)? == 0 || byte[0] == b'\n' {
            return Ok(line.trim_ascii() == format!("allow {code}").as_bytes());
        }
        line.push(byte[0]);
    }
    Ok(false)
}

impl Receiver {
    pub fn new(folder: &Path, active: Active) -> Result<Self> {
        let peers = folder.join("peers");
        DirBuilder::new()
            .recursive(true)
            .mode(0o700)
            .create(&peers)?;
        let (tls, fingerprint) = tls::identity(&folder.join("receiver.pem"))?;
        Ok(Self {
            tls,
            fingerprint,
            peers,
            pairing: Mutex::new(()),
            session: Mutex::new(None),
            active,
        })
    }

    pub fn fingerprint(&self) -> Fingerprint {
        self.fingerprint
    }

    pub fn connect(&self, socket: TcpStream) -> Result<()> {
        self.handle(socket, io::stdin())
    }

    fn handle(&self, socket: TcpStream, input: impl AsFd) -> Result<()> {
        let mut wire = Wire::accept(socket, &self.tls)?;
        let hello = wire.expect("hello", 10)?;
        ensure!(hello["v"] == 2, "unsupported protocol version");
        let id: String = wire.peer.iter().map(|b| format!("{b:02x}")).collect();
        let peer = self.peers.join(id);
        let paired = peer.is_file();
        if let Some(media) = hello.get("media") {
            ensure!(paired, "unpaired media");
            return self.attach(&mut wire, decode(media)?);
        }
        let mut reply = json!({"t":"hello", "v":2, "name":"Nightglass", "paired":paired});
        if paired {
            reply["capabilities"] =
                json!({"video":["video/avc"], "audio":["audio/opus","audio/mp4a-latm"]});
        }
        wire.send(reply)?;
        if !paired {
            let name = hello["name"].as_str().unwrap_or("?");
            return self.pair(&mut wire, &peer, name, input);
        }
        let spec = wire.expect("start", 10)?["spec"].take();
        if !supported(&spec) {
            return wire.send(json!({"t":"stopped", "reason":"unsupported"}));
        }
        let mut token = [0; 32];
        rand_bytes(&mut token)?;
        let session = Arc::new(Session {
            owner: wire.peer,
            token,
            media: OnceLock::new(),
            audio: !spec["audio"].is_null(),
            cast: Arc::new(Cast::new(spec)),
        });
        {
            let mut slot = self.session.lock().unwrap();
            if slot.is_some() {
                drop(slot);
                return wire.send(json!({"t":"stopped", "reason":"busy"}));
            }
            *slot = Some(session.clone());
            *self.active.lock().unwrap() = Some(session.cast.clone());
        }

        let result = session.control(&mut wire);
        let mut slot = self.session.lock().unwrap();
        session.cast.close();
        if let Some(media) = session.media.get() {
            let _ = media.shutdown(Shutdown::Both);
        }
        *self.active.lock().unwrap() = None;
        *slot = None;
        result
    }

    fn pair(&self, wire: &mut Wire, peer: &Path, name: &str, input: impl AsFd) -> Result<()> {
        let commit = decode(&wire.expect("pair", 10)?["commit"])?;
        let Ok(_pairing) = self.pairing.try_lock() else {
            return wire.send(json!({"t":"stopped", "reason":"busy"}));
        };
        if self.session.lock().unwrap().is_some() {
            return wire.send(json!({"t":"stopped", "reason":"busy"}));
        }
        let mut own = [0; 32];
        rand_bytes(&mut own)?;
        wire.send(json!({"t":"nonce", "nonce":STANDARD.encode(own)}))?;
        let remote = decode(&wire.expect("reveal", 10)?["nonce"])?;
        ensure!(
            memcmp::eq(&sha256(&remote), &commit),
            "pairing commitment mismatch"
        );
        let mut proof = Sha256::new();
        proof.update(b"bubo pairing 1");
        proof.update(&wire.peer);
        proof.update(&self.fingerprint);
        proof.update(&remote);
        proof.update(&own);
        let number = u32::from_be_bytes(proof.finish()[..4].try_into()?) % 1_000_000;
        let code = format!("{number:06}");
        let name: String = name
            .chars()
            .take(40)
            .flat_map(char::escape_default)
            .collect();
        println!("Pair '{name}' with code {code}");
        io::stdout().flush()?;
        wire.expect("confirm", 100)?;
        println!("Allow '{name}'? Type allow {code} to approve.");
        io::stdout().flush()?;
        if approval(input, &code)? && self.session.lock().unwrap().is_none() {
            OpenOptions::new()
                .create_new(true)
                .write(true)
                .mode(0o600)
                .open(peer)?;
            wire.send(json!({"t":"paired"}))?;
            println!("Paired.");
            Ok(())
        } else {
            wire.send(json!({"t":"stopped", "reason":"refused"}))
        }
    }

    fn attach(&self, wire: &mut Wire, token: [u8; 32]) -> Result<()> {
        let session = {
            let slot = self.session.lock().unwrap();
            let session = slot.as_ref().context("no active cast")?;
            ensure!(
                session.owner == wire.peer && memcmp::eq(&token, &session.token),
                "unauthorized media"
            );
            ensure!(
                session.media.set(wire.socket().try_clone()?).is_ok(),
                "media already attached"
            );
            session.clone()
        };
        let result = session.stream(wire);
        session.cast.close();
        result
    }
}

impl Session {
    fn stream(&self, wire: &mut Wire) -> Result<()> {
        wire.send(json!({"t":"hello", "v":2, "paired":true}))?;
        while !self.cast.stats().0 {
            match wire.media(Instant::now() + IDLE)? {
                Frame::Message(msg) if msg["t"] == "ping" => continue,
                Frame::Message(msg) if msg["t"] == "end" => break,
                Frame::Message(_) => bail!("unexpected media command"),
                Frame::Packet(kind, body) => {
                    ensure!(kind == 1 || self.audio, "undeclared audio");
                    ensure!(body[0] <= 1, "invalid key flag");
                    let pts = i64::from_be_bytes(body[1..9].try_into()?);
                    self.cast
                        .add(kind, body[0] == 1, pts.try_into()?, &body[9..])?;
                }
            }
        }
        Ok(())
    }

    fn control(&self, wire: &mut Wire) -> Result<()> {
        wire.send(json!({"t":"ready", "session":STANDARD.encode(self.token)}))?;
        let began = Instant::now();
        let mut last = began;
        let mut report = began;
        let mut paused = false;
        loop {
            let (closed, ready, position, rendered) = self.cast.stats();
            let now = Instant::now();
            let deadline = if self.media.get().is_none() {
                began + ATTACH
            } else {
                last + IDLE
            };
            if closed || now >= deadline {
                return Ok(());
            }
            if now >= report {
                let state = if paused {
                    "paused"
                } else if ready {
                    "playing"
                } else {
                    "buffering"
                };
                wire.send(json!({
                    "t":"state", "state":state, "position":position, "rendered":rendered,
                    "buffer":0, "dropped":0, "volume":1
                }))?;
                report = now + REPORT;
            }
            if wire.readable(report.min(deadline))? {
                let message = wire.message(deadline)?;
                match message["t"].as_str() {
                    Some("stop") => return Ok(()),
                    Some("pause") => paused = true,
                    Some("resume") => paused = false,
                    _ => {}
                }
                last = Instant::now();
            }
        }
    }
}

#[cfg(test)]
#[path = "../../test/receiver.rs"]
mod tests;
