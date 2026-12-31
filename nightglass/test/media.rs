use super::*;
use base64::{Engine, engine::general_purpose::STANDARD};
use serde_json::json;
use std::net::{Shutdown, TcpListener};
use std::process::{Command, Stdio};
use std::thread;

const KEY: &[u8] = b"\0\0\0\x01\x67\x64\x00\x1f\0\0\x01\x68\x01\0\0\x01\x65\xaa";
const DELTA: &[u8] = b"\0\0\x01\x41\xbb";
const AUTH: &str = "authorization: Bearer abc";
const OK: &str = "HTTP/1.0 200 OK\r\nCache-Control: no-store\r\n";

fn video() -> Value {
    json!({"live": true, "video": {"mime":"video/avc", "width":160, "height":90}})
}

fn with_audio(mime: &str) -> Value {
    let mut spec = video();
    spec["audio"] = json!({"mime":mime, "rate":48000, "channels":2, "csd":["EZA="]});
    spec
}

#[test]
fn accepts_only_live_avc_and_valid_opus_or_aac() {
    assert!(supported(&video()));
    assert!(!supported(&Value::Null));
    let mut spec = video();
    spec["live"] = json!(false);
    assert!(!supported(&spec));
    spec = video();
    spec["video"]["mime"] = json!("video/vp9");
    assert!(!supported(&spec));
    spec = video();
    for width in [json!(true), json!(-1), json!(0), json!(16385), json!(4.5)] {
        spec["video"]["width"] = width;
        assert!(!supported(&spec));
    }
    spec["video"]["width"] = json!(16384);
    assert!(supported(&spec));

    assert!(!supported(&with_audio("audio/flac")));
    let mut spec = with_audio("audio/opus");
    assert!(supported(&spec));
    spec["audio"]["channels"] = json!(3);
    assert!(!supported(&spec));
    spec["audio"]["channels"] = json!(1);
    assert!(supported(&spec));
    spec["audio"]["rate"] = json!(44100);
    assert!(!supported(&spec));

    let mut spec = with_audio("audio/mp4a-latm");
    assert!(supported(&spec));
    for csd in [
        json!(null),
        json!(["?"]),
        json!(["AA=="]),
        json!([STANDARD.encode([1; 65])]),
    ] {
        spec["audio"]["csd"] = csd;
        assert!(!supported(&spec));
    }
}

#[test]
fn validates_annex_b_and_parameter_set_lengths() {
    let cast = Cast::new(video());
    for bytes in [
        b"raw".to_vec(),
        b"\0\0\x01".to_vec(),
        b"\0\0\x01x".repeat(1025),
        DELTA.to_vec(),
        b"\0\0\x01gabc".to_vec(),
        b"\0\0\x01g\0\0\x01h".to_vec(),
        [b"\0\0\x01g".as_slice(), &vec![2; 65535], b"\0\0\x01h"].concat(),
    ] {
        assert!(cast.add(1, true, 0, &bytes).is_err());
    }
    assert_eq!(cast.stats(), (false, false, 0, 0));
}

#[test]
fn exact_matroska_framing_and_timestamps() {
    let (init, frame) = matroska::sample(&video(), 1, true, 1_000_999, KEY).unwrap();
    let expected = STANDARD
        .decode(concat!(
            "GkXfo5NCgohtYXRyb3NrYUKHgQRChYECGFOAZwH/////////FUmpZpUq17GDD0JATYCEQnVib1dBhEJ1",
            "Ym8WVK5rua6314EBc8WBAYOBAYaPVl9NUEVHNC9JU08vQVZDY6KRAWQAH//hAARnZAAfAQACaAHghrCB",
            "oLqBWh9DtnWe54ID6KOYgQAAgAAAAARnZAAfAAAAAmgBAAAAAmWq"
        ))
        .unwrap();
    assert_eq!([init.unwrap(), frame].concat(), expected);
    let (init, frame) = matroska::sample(&video(), 1, false, 0, DELTA).unwrap();
    assert!(init.is_none());
    assert!(frame.ends_with(&[0x81, 0, 0, 0, 0, 0, 0, 2, 0x41, 0xbb]));
}

fn encode(args: &[&str]) -> Vec<u8> {
    let output = Command::new("ffmpeg")
        .args(["-v", "error", "-f", "lavfi", "-i"])
        .args(args)
        .arg("pipe:1")
        .output()
        .unwrap();
    assert!(
        output.status.success(),
        "{}",
        String::from_utf8_lossy(&output.stderr)
    );
    output.stdout
}

#[test]
fn ffmpeg_decodes_avc_with_aac_and_opus() {
    let video = encode(&[
        "color=size=160x90",
        "-frames:v",
        "1",
        "-c:v",
        "libx264",
        "-f",
        "h264",
    ]);
    let aac = encode(&[
        "anullsrc=r=48000:cl=stereo",
        "-frames:a",
        "1",
        "-c:a",
        "aac",
        "-f",
        "adts",
    ]);
    for (codec, packet) in [
        ("audio/opus", &[0xf8, 0xff, 0xfe][..]),
        ("audio/mp4a-latm", &aac[7..]),
    ] {
        let spec = with_audio(codec);
        let (header, frame) = matroska::sample(&spec, 1, true, 0, &video).unwrap();
        let (_, audio) = matroska::sample(&spec, 2, false, 0, packet).unwrap();
        let mut decoder = Command::new("ffmpeg")
            .args([
                "-v", "error", "-xerror", "-i", "pipe:0", "-map", "0:v", "-map", "0:a", "-f",
                "null", "-",
            ])
            .stdin(Stdio::piped())
            .spawn()
            .unwrap();
        decoder
            .stdin
            .take()
            .unwrap()
            .write_all(&[header.unwrap(), frame, audio].concat())
            .unwrap();
        assert!(decoder.wait().unwrap().success());
    }
}

#[test]
fn keyframe_controls_join_and_playback_position() {
    let cast = Cast::new(with_audio("audio/opus"));
    cast.add(2, false, 90, b"early").unwrap();
    cast.add(1, false, 900, DELTA).unwrap();
    assert!(cast.start().is_none());
    cast.add(1, true, 9000, KEY).unwrap();
    let (cursor, _) = cast.start().unwrap();
    assert_eq!(cursor, 0);
    cast.add(1, false, 9100, DELTA).unwrap();
    cast.add(2, false, 9200, b"audio").unwrap();
    assert_eq!(cast.stats(), (false, true, 9100, 2));
    assert!(cast.block(2, Duration::ZERO).unwrap().ends_with(b"audio"));
    assert!(cast.block(3, Duration::from_millis(1)).is_none());
    cast.add(1, true, 9500, KEY).unwrap();
    assert_eq!(cast.start().unwrap().0, 3);
    cast.close();
    assert_eq!(cast.stats(), (true, false, 9500, 3));
    assert!(cast.start().is_none());
    assert!(cast.block(3, IDLE_TIMEOUT).is_some());
    assert!(cast.block(4, IDLE_TIMEOUT).is_none());
    assert!(cast.add(1, false, 9600, DELTA).is_err());
}

#[test]
fn evicts_by_count_and_bytes_and_rejects_lagging_viewers() {
    let cast = Cast::new(video());
    cast.add(1, true, 0, KEY).unwrap();
    for i in 1..=MAX_BLOCKS {
        cast.add(1, false, i as u64, DELTA).unwrap();
    }
    assert!(cast.start().is_none());
    assert!(cast.block(0, Duration::ZERO).is_none());
    assert!(cast.block(1, Duration::ZERO).is_some());
    cast.add(1, true, 3000, KEY).unwrap();
    let (cursor, _) = cast.start().unwrap();
    assert_eq!(cursor, MAX_BLOCKS as u64 + 1);
    let mut buffer = cast.buffer.lock().unwrap();
    for _ in 0..4 {
        buffer.push(vec![0; MAX_BYTES / 4]);
    }
    assert_eq!(buffer.bytes, MAX_BYTES);
    assert!(!buffer.ready());
}

fn connection(active: &Active) -> (TcpStream, thread::JoinHandle<Result<()>>) {
    let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
    let client = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
    client
        .set_read_timeout(Some(Duration::from_secs(3)))
        .unwrap();
    let (server, _) = listener.accept().unwrap();
    let active = active.clone();
    (client, thread::spawn(move || serve(server, "abc", &active)))
}

fn get(active: &Active, path: &str, auth: &str) -> String {
    let (mut client, server) = connection(active);
    write!(client, "GET {path} HTTP/1.1\r\n{auth}\r\n\r\n").unwrap();
    let mut response = String::new();
    client.read_to_string(&mut response).unwrap();
    server.join().unwrap().unwrap();
    response
}

#[test]
fn http_auth_and_readiness() {
    let active = Active::default();
    for auth in [
        "",
        "Authorization: Bearer abd",
        "authorization: Bearer abc\r\nAuthorization: Bearer abc",
    ] {
        assert!(get(&active, "/status", auth).starts_with("HTTP/1.0 401"));
    }
    assert!(get(&active, "/status", AUTH).starts_with("HTTP/1.0 204"));
    assert!(get(&active, "/live.mkv", AUTH).starts_with("HTTP/1.0 404"));
    let cast = Arc::new(Cast::new(video()));
    *active.lock().unwrap() = Some(cast.clone());
    assert!(get(&active, "/status", AUTH).starts_with("HTTP/1.0 204"));
    cast.add(1, true, 0, KEY).unwrap();
    assert!(get(&active, "/status", AUTH).starts_with(OK));
    assert!(get(&active, "/other", AUTH).starts_with("HTTP/1.0 404"));
    assert!(get(&active, "/live.mkv", "Authorization: Bearer bad").starts_with("HTTP/1.0 401"));
    cast.close();
    assert!(get(&active, "/status", AUTH).starts_with("HTTP/1.0 204"));
}

#[test]
fn rejects_partial_invalid_and_oversized_http_requests() {
    for invalid in [
        "GET /status HTTP/1.1\r\n".to_string(),
        "GET /status HTTP/nonsense\r\n\r\n".to_string(),
        format!(
            "GET /status HTTP/1.1\r\nAuthorization: {}",
            "x".repeat(16384)
        ),
    ] {
        let (mut client, server) = connection(&Active::default());
        client.write_all(invalid.as_bytes()).unwrap();
        client.shutdown(Shutdown::Write).unwrap();
        assert!(server.join().unwrap().is_err());
    }
}

#[test]
fn http_live_joins_most_recent_keyframe_then_follows_until_close() {
    let cast = Arc::new(Cast::new(video()));
    let active = Arc::new(Mutex::new(Some(cast.clone())));
    cast.add(1, true, 0, KEY).unwrap();
    cast.add(1, false, 1500, DELTA).unwrap();
    cast.add(1, true, 9000, KEY).unwrap();
    let (mut client, server) = connection(&active);
    write!(client, "GET /live.mkv HTTP/1.1\r\n{AUTH}\r\n\r\n").unwrap();
    let (header, block) = matroska::sample(&video(), 1, true, 9000, KEY).unwrap();
    let response = format!("{OK}Content-Type: video/x-matroska\r\nConnection: close\r\n\r\n");
    let expected = [response.into_bytes(), header.unwrap(), block].concat();
    let mut bytes = vec![0; expected.len()];
    client.read_exact(&mut bytes).unwrap();
    assert_eq!(bytes, expected);
    cast.add(1, false, 10000, DELTA).unwrap();
    cast.close();
    let mut rest = Vec::new();
    client.read_to_end(&mut rest).unwrap();
    assert_eq!(
        rest,
        matroska::sample(&video(), 1, false, 10000, DELTA)
            .unwrap()
            .1
    );
    server.join().unwrap().unwrap();
}
