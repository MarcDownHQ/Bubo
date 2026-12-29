use super::Process;
use anyhow::{Context, Result, ensure};
use serde_json::{Value, json};
use std::io::{BufRead, Read, Write};
use std::process::{Command, Stdio};

const SEGMENT: u64 = 0x18538067;
const TRACKS: u64 = 0x1654ae6b;
const TRACK_ENTRY: u64 = 0xae;
const VIDEO: u64 = 0xe0;
const PIXEL_WIDTH: u64 = 0xb0;
const PIXEL_HEIGHT: u64 = 0xba;
const AUDIO: u64 = 0xe1;
const CODEC_DELAY: u64 = 0x56aa;
const CLUSTER: u64 = 0x1f43b675;
const TIMESTAMP: u64 = 0xe7;
const SIMPLE_BLOCK: u64 = 0xa3;
const BLOCK_GROUP: u64 = 0xa0;
const BLOCK: u64 = 0xa1;
const MALFORMED: &str = "Invalid encoder output";

pub(super) fn start(url: &str) -> Result<Process> {
    let mut child = Process(
        Command::new("ffmpeg")
            .args(["-nostdin", "-v", "error", "-f", "concat", "-safe", "0"])
            .args(["-protocol_whitelist", "pipe,tcp,http,crypto", "-i", "pipe:0"])
            .args(["-map", "0:v:0", "-map", "0:a:0?", "-map_metadata", "-1"])
            .args(["-vf", "scale=w='min(iw,1920)':h='min(ih,1080)':force_original_aspect_ratio=decrease:force_divisible_by=2"])
            .args(["-enc_time_base:v", "1:30", "-fps_mode", "vfr", "-pix_fmt", "yuv420p"])
            .args(["-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency", "-crf", "22"])
            .args(["-force_key_frames", "expr:if(isnan(prev_forced_t),1,gte(t,prev_forced_t+1))"])
            .args(["-x264-params", "keyint=30:repeat-headers=1:annexb=1:vbv-maxrate=6000:vbv-bufsize=3000"])
            .args(["-c:a", "libopus", "-ar", "48000", "-ac", "2", "-b:a", "128k"])
            .args(["-max_interleave_delta", "400000", "-f", "matroska", "-live", "1"])
            .args(["-cluster_time_limit", "50", "-cluster_size_limit", "500000", "pipe:1"])
            .env_remove("FFREPORT")
            .env("no_proxy", "127.0.0.1")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .spawn()?,
    );
    let mut input = child.0.stdin.take().unwrap();
    writeln!(
        input,
        "ffconcat version 1.0\nfile {url}\noption protocol_whitelist tcp,http,crypto\noption rw_timeout 10000000"
    )?;
    Ok(child)
}

fn vint(input: &mut impl Read, id: bool) -> Result<u64> {
    let mut bytes = [0u8; 8];
    input.read_exact(&mut bytes[..1])?;
    let extra = bytes[0].leading_zeros() as usize;
    ensure!(extra < 8, MALFORMED);
    if !id {
        bytes[0] ^= 0x80 >> extra;
    }
    input.read_exact(&mut bytes[1..=extra])?;
    Ok(number(&bytes[..=extra]))
}

fn number(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0, |n, &b| (n << 8) | u64::from(b))
}

// Only the streaming Matroska subset produced by our fixed FFmpeg mapping.
fn element(input: &mut impl Read) -> Result<(u64, Vec<u8>)> {
    let id = vint(input, true)?;
    let len = vint(input, false)?;
    if matches!(
        id,
        SEGMENT | TRACKS | TRACK_ENTRY | VIDEO | CLUSTER | BLOCK_GROUP
    ) {
        return Ok((id, Vec::new()));
    }
    ensure!(len <= 8 * 1024 * 1024 + 4, MALFORMED);
    let mut data = vec![0; len as usize];
    input.read_exact(&mut data)?;
    Ok((id, data))
}

pub(super) fn tracks(input: &mut impl Read) -> Result<(Value, i64)> {
    let mut opus_delay = 0;
    let (mut width, mut height, mut audio) = (0, 0, false);
    loop {
        let (id, data) = element(input)?;
        match id {
            PIXEL_WIDTH => width = number(&data),
            PIXEL_HEIGHT => height = number(&data),
            AUDIO => audio = true,
            CODEC_DELAY => opus_delay = (number(&data).div_ceil(1_000_000) * 1000) as i64,
            CLUSTER => break,
            _ => {}
        }
    }
    ensure!(
        (1..=1920).contains(&width) && (1..=1080).contains(&height),
        MALFORMED
    );
    let mut spec = json!({"video":{"width":width,"height":height}});
    if audio {
        spec["audio"] = json!({"rate":48000,"channels":2});
    }
    Ok((spec, opus_delay))
}

pub(super) struct Frame {
    pub pts: i64,
    pub video: bool,
    pub key: bool,
    pub data: Vec<u8>,
}

fn annex_b(mut data: &mut [u8]) -> Result<bool> {
    let mut idr = false;
    while !data.is_empty() {
        let size = data.get(..4).context(MALFORMED)?;
        let len = number(size) as usize;
        ensure!(len > 0 && len <= data.len() - 4, MALFORMED);
        idr |= data[4] & 31 == 5;
        data[..4].copy_from_slice(&[0, 0, 0, 1]);
        data = &mut data[4 + len..];
    }
    Ok(idr)
}

pub(super) fn next(input: &mut impl BufRead, cluster: &mut i64) -> Result<Option<Frame>> {
    while !input.fill_buf()?.is_empty() {
        let (id, mut data) = element(input)?;
        match id {
            TIMESTAMP => {
                ensure!(data.len() <= 6, MALFORMED);
                *cluster = number(&data) as i64;
            }
            SIMPLE_BLOCK | BLOCK => {
                ensure!(data.len() > 4 && matches!(data[0], 0x81 | 0x82), MALFORMED);
                let video = data[0] == 0x81;
                let relative = i16::from_be_bytes([data[1], data[2]]);
                let pts = (*cluster + i64::from(relative)) * 1000;
                data.drain(..4);
                let key = video && annex_b(&mut data)?;
                return Ok(Some(Frame {
                    pts,
                    video,
                    key,
                    data,
                }));
            }
            _ => {}
        }
    }
    Ok(None)
}
