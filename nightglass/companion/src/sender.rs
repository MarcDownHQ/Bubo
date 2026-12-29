mod encoder;

use anyhow::{Context, Result, ensure};
use base64::{Engine, engine::general_purpose::STANDARD};
use serde_json::{Value, json};
use std::io::{self, BufRead, BufReader, Read, Write};
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::mpsc::{self, Receiver, TryRecvError};
use std::thread;
use std::time::{Duration, Instant};

const ORIGIN: &str = "chrome-extension://lnbekcaficdfkghlnghbbboehooncfgl/";
const CLOSED: &str = "Bubo connection closed";
const INVALID: &str = "Invalid Nightglass request";

struct Process(Child);

impl Drop for Process {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

fn read_message(input: &mut impl Read) -> Result<Value> {
    let mut header = [0; 4];
    input.read_exact(&mut header)?;
    let len = u32::from_le_bytes(header) as usize;
    ensure!((1..=1024 * 1024).contains(&len), CLOSED);
    let mut data = vec![0; len];
    input.read_exact(&mut data)?;
    let msg: Value = serde_json::from_slice(&data)?;
    ensure!(
        !matches!(msg["t"].as_str(), None | Some("failed" | "stopped")),
        CLOSED
    );
    Ok(msg)
}

struct Bridge<W = ChildStdin> {
    output: W,
    messages: Receiver<Value>,
}

fn bridge() -> Result<(Process, Bridge)> {
    let binary = std::env::current_exe()?.with_file_name("bubo-bridge");
    let mut process = Process(
        Command::new(binary)
            .arg(ORIGIN)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .spawn()
            .context("Install the Bubo bridge first")?,
    );
    let output = process.0.stdin.take().unwrap();
    let input = process.0.stdout.take().unwrap();
    Ok((process, Bridge::new(input, output)))
}

impl<W: Write> Bridge<W> {
    fn new(mut input: impl Read + Send + 'static, output: W) -> Self {
        let (tx, messages) = mpsc::sync_channel(64);
        thread::spawn(move || {
            while let Ok(msg) = read_message(&mut input) {
                if msg["t"] != "state" && tx.send(msg).is_err() {
                    break;
                }
            }
        });
        Self { output, messages }
    }

    fn send(&mut self, msg: Value) -> Result<()> {
        let data = serde_json::to_vec(&msg)?;
        self.output.write_all(&(data.len() as u32).to_le_bytes())?;
        self.output.write_all(&data)?;
        self.output.flush()?;
        Ok(())
    }

    fn receive(&self, seconds: u64) -> Result<Value> {
        self.messages
            .recv_timeout(Duration::from_secs(seconds))
            .context(CLOSED)
    }

    fn devices(&self) -> Result<Vec<Value>> {
        loop {
            let msg = self.receive(12)?;
            if msg["t"] == "tvs" {
                return msg["tvs"]
                    .as_array()
                    .context(CLOSED)?
                    .iter()
                    .filter(|tv| tv["paired"] == true)
                    .map(|tv| {
                        let id = tv["id"].as_str().context(CLOSED)?;
                        let name = tv["name"].as_str().context(CLOSED)?;
                        Ok(json!({"id": id, "name": name}))
                    })
                    .collect();
            }
        }
    }

    fn pair(&mut self, address: &str, mut input: impl BufRead) -> Result<String> {
        self.send(json!({"t":"pair", "address":address}))?;
        loop {
            let msg = self.receive(100)?;
            match msg["t"].as_str() {
                Some("code") => {
                    eprintln!("Enter the code on the receiver:");
                    let mut code = String::new();
                    ensure!(input.by_ref().take(128).read_line(&mut code)? > 0, INVALID);
                    self.send(json!({"t":"code", "code":code.trim()}))?;
                }
                Some("confirm") => eprintln!("Approve on the receiver."),
                Some("paired") => return Ok(msg["id"].as_str().context(CLOSED)?.to_owned()),
                _ => {}
            }
        }
    }

    fn start(&mut self, tv: &str, spec: Value) -> Result<()> {
        self.send(json!({"t":"start","tv":tv,"spec":spec}))?;
        while self.receive(12)?["t"] != "ready" {}
        Ok(())
    }

    fn needs_keyframe(&self) -> Result<bool> {
        let mut force = false;
        loop {
            match self.messages.try_recv() {
                Ok(msg) => force |= matches!(msg["t"].as_str(), Some("slow" | "keyframe")),
                Err(TryRecvError::Disconnected) => anyhow::bail!(CLOSED),
                Err(TryRecvError::Empty) => return Ok(force),
            }
        }
    }
}

pub fn list() -> Result<()> {
    let (_process, bridge) = bridge()?;
    writeln!(io::stdout(), "{}", Value::Array(bridge.devices()?))?;
    Ok(())
}

pub fn pair(address: &str) -> Result<()> {
    let (_process, mut bridge) = bridge()?;
    let id = bridge.pair(address, io::stdin().lock())?;
    writeln!(io::stdout(), "{id}")?;
    Ok(())
}

fn hex(value: &str, len: usize) -> bool {
    value.len() == len
        && value
            .bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}

fn validate(tv: &str, url: &str) -> Result<()> {
    let path = url.strip_prefix("http://127.0.0.1:").context(INVALID)?;
    let (port, path) = path.split_once('/').context(INVALID)?;
    ensure!(
        port.parse::<u16>()
            .is_ok_and(|n| n > 0 && n.to_string() == port),
        INVALID
    );
    let (token, file) = path.split_once('/').context(INVALID)?;
    ensure!(hex(tv, 16) && hex(token, 32), INVALID);
    let id = if let Some((id, extension)) = file.split_once('.') {
        ensure!(
            (1..=5).contains(&extension.len())
                && extension.bytes().all(|b| b.is_ascii_alphanumeric()),
            INVALID
        );
        id
    } else {
        file
    };
    ensure!(
        !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()),
        INVALID
    );
    Ok(())
}

fn stream(
    tv: &str,
    mut bridge: Bridge<impl Write>,
    mut source: impl BufRead,
    mut output: impl Write,
) -> Result<()> {
    let (spec, opus_delay) = encoder::tracks(&mut source)?;
    bridge.start(tv, spec)?;
    let mut announced = false;
    let mut need_key = true;
    let mut cluster = 0;
    let mut offset = 0;
    let start = Instant::now();
    while let Some(frame) = encoder::next(&mut source, &mut cluster)? {
        let now = start.elapsed().as_micros() as i64;
        if (frame.pts - offset - now).abs() > 3_000_000 {
            offset = frame.pts - now;
            need_key = true;
        }
        let pts = frame.pts - offset - if frame.video { 0 } else { opus_delay };
        if pts > now {
            thread::sleep(Duration::from_micros((pts - now) as u64));
        }
        need_key |= bridge.needs_keyframe()?;
        if pts < 0 || (need_key && !frame.key) {
            continue;
        }
        need_key = false;
        let data = STANDARD.encode(frame.data);
        if frame.video {
            bridge.send(json!({"t":"v","p":pts,"k":frame.key,"d":data}))?;
            if !announced {
                writeln!(output, "ready")?;
                output.flush()?;
                announced = true;
            }
        } else {
            bridge.send(json!({"t":"a","p":pts,"d":data}))?;
        }
    }
    bridge.send(json!({"t":"stop"}))?;
    let _ = bridge.receive(2);
    ensure!(announced, "No video frames");
    Ok(())
}

pub fn cast(tv: &str) -> Result<()> {
    let mut url = String::new();
    let len = io::stdin().lock().take(2048).read_line(&mut url)?;
    ensure!(len < 2048, INVALID);
    let url = url.strip_suffix('\n').unwrap_or(&url);
    validate(tv, url)?;
    let (_bridge, bridge) = bridge()?;
    let mut encoder = encoder::start(url)?;
    let source = BufReader::new(encoder.0.stdout.take().unwrap());
    let tv = tv.to_owned();
    let (closed, done) = mpsc::channel();
    let finished = closed.clone();
    thread::spawn(move || {
        let _ = io::stdin().read(&mut [0]);
        let _ = closed.send(Ok(false));
    });
    thread::spawn(move || {
        let _ = finished.send(stream(&tv, bridge, source, io::stdout()).map(|()| true));
    });
    if done.recv()?? {
        ensure!(encoder.0.wait()?.success(), "Transcoding failed");
    }
    Ok(())
}

#[cfg(test)]
#[path = "../../test/sender.rs"]
mod tests;
