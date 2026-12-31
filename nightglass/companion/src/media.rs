#[path = "matroska.rs"]
mod matroska;

use anyhow::{Result, ensure};
use openssl::memcmp;
use serde_json::Value;
use std::collections::VecDeque;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

pub use matroska::supported;

pub type Active = Arc<Mutex<Option<Arc<Cast>>>>;

const MAX_BLOCKS: usize = 1024;
const MAX_BYTES: usize = 24 * 1024 * 1024;
const IDLE_TIMEOUT: Duration = Duration::from_secs(90);

type Chunk = Arc<Vec<u8>>;

#[derive(Default)]
struct Buffer {
    init: Option<Chunk>,
    first: u64,
    next: u64,
    blocks: VecDeque<Chunk>,
    bytes: usize,
    closed: bool,
    position: u64,
    rendered: u64,
}

impl Buffer {
    fn oldest(&self) -> u64 {
        self.next - self.blocks.len() as u64
    }

    fn ready(&self) -> bool {
        !self.closed && self.init.is_some() && self.first >= self.oldest()
    }

    fn push(&mut self, block: Vec<u8>) {
        self.bytes += block.len();
        self.blocks.push_back(Arc::new(block));
        self.next += 1;
        while self.blocks.len() > MAX_BLOCKS || self.bytes > MAX_BYTES {
            self.bytes -= self.blocks.pop_front().unwrap().len();
        }
    }
}

pub struct Cast {
    spec: Value,
    buffer: Mutex<Buffer>,
    changed: Condvar,
}

impl Cast {
    pub fn new(spec: Value) -> Self {
        Self {
            spec,
            buffer: Mutex::default(),
            changed: Condvar::new(),
        }
    }

    pub fn add(&self, kind: u8, key: bool, pts: u64, data: &[u8]) -> Result<()> {
        if !(kind == 1 && key) && self.buffer.lock().unwrap().init.is_none() {
            return Ok(());
        }
        let (init, block) = matroska::sample(&self.spec, kind, key, pts, data)?;
        let mut buffer = self.buffer.lock().unwrap();
        ensure!(!buffer.closed, "cast closed");
        if let Some(init) = init {
            buffer.init = Some(Arc::new(init));
            buffer.first = buffer.next;
        }
        if kind == 1 {
            buffer.position = pts;
            buffer.rendered += 1;
        }
        buffer.push(block);
        self.changed.notify_all();
        Ok(())
    }

    pub fn close(&self) {
        self.buffer.lock().unwrap().closed = true;
        self.changed.notify_all();
    }

    pub fn stats(&self) -> (bool, bool, u64, u64) {
        let buffer = self.buffer.lock().unwrap();
        (
            buffer.closed,
            buffer.ready(),
            buffer.position,
            buffer.rendered,
        )
    }

    fn start(&self) -> Option<(u64, Chunk)> {
        let buffer = self.buffer.lock().unwrap();
        buffer
            .ready()
            .then(|| (buffer.first, buffer.init.clone().unwrap()))
    }

    fn block(&self, cursor: u64, timeout: Duration) -> Option<Chunk> {
        let (buffer, _) = self
            .changed
            .wait_timeout_while(self.buffer.lock().unwrap(), timeout, |buffer| {
                !buffer.closed && cursor == buffer.next
            })
            .unwrap();
        let index = cursor.checked_sub(buffer.oldest())?;
        buffer.blocks.get(index as usize).cloned()
    }
}

enum Route {
    Unauthorized,
    Status,
    Live,
    Missing,
}

fn request(socket: &mut TcpStream, key: &str) -> Result<Route> {
    let deadline = Instant::now() + Duration::from_secs(8);
    let mut bytes = [0; 16384];
    let mut used = 0;
    loop {
        socket.set_read_timeout(Some(deadline.saturating_duration_since(Instant::now())))?;
        let n = socket.read(&mut bytes[used..])?;
        ensure!(n > 0, "incomplete HTTP request");
        used += n;
        let mut headers = [httparse::EMPTY_HEADER; 64];
        let mut req = httparse::Request::new(&mut headers);
        if req.parse(&bytes[..used])?.is_partial() {
            ensure!(used < bytes.len(), "HTTP headers too large");
            continue;
        }
        let expected = format!("Bearer {key}");
        let mut auth = req
            .headers
            .iter()
            .filter(|h| h.name.eq_ignore_ascii_case("Authorization"));
        let value = auth.next().map_or(&[][..], |h| h.value);
        if auth.next().is_some()
            || value.len() != expected.len()
            || !memcmp::eq(value, expected.as_bytes())
        {
            return Ok(Route::Unauthorized);
        }
        return Ok(match (req.method, req.path) {
            (Some("GET"), Some("/status")) => Route::Status,
            (Some("GET"), Some("/live.mkv")) => Route::Live,
            _ => Route::Missing,
        });
    }
}

pub fn serve(mut socket: TcpStream, key: &str, active: &Active) -> Result<()> {
    let route = request(&mut socket, key)?;
    let cast = active.lock().unwrap().clone();
    let stream = cast
        .as_ref()
        .and_then(|cast| cast.start().map(|start| (cast, start)));
    let status = match (route, stream) {
        (Route::Unauthorized, _) => "401 Unauthorized",
        (Route::Status, None) => "204 No Content",
        (Route::Status, Some(_)) => "200 OK",
        (Route::Live, Some((cast, (mut cursor, init)))) => {
            socket.write_all(b"HTTP/1.0 200 OK\r\nCache-Control: no-store\r\nContent-Type: video/x-matroska\r\nConnection: close\r\n\r\n")?;
            socket.write_all(&init)?;
            while let Some(block) = cast.block(cursor, IDLE_TIMEOUT) {
                socket.write_all(&block)?;
                cursor += 1;
            }
            return Ok(());
        }
        _ => "404 Not Found",
    };
    let response =
        format!("HTTP/1.0 {status}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n");
    socket.write_all(response.as_bytes())?;
    Ok(())
}

#[cfg(test)]
#[path = "../../test/media.rs"]
mod tests;
