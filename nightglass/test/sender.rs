use super::*;
use std::io::Cursor;
use std::net::TcpListener;
use std::os::unix::net::UnixStream;

const TV: &str = "0123456789abcdef";
const PATH: &str = "/abcdef0123456789abcdef0123456789/0.ts";

fn wire(message: Value) -> Vec<u8> {
    let json = serde_json::to_vec(&message).unwrap();
    let mut packet = (json.len() as u32).to_le_bytes().to_vec();
    packet.extend(json);
    packet
}

#[test]
fn accepts_only_local_nightglass_capabilities() {
    let url = format!("http://127.0.0.1:65535{PATH}");
    validate(TV, &url).unwrap();
    validate(TV, &url.replace("0.ts", "123")).unwrap();
    validate(TV, &url.replace("0.ts", "01.m3u8")).unwrap();
    assert!(validate("DEADbeefdeadbeef", &url).is_err());
    for candidate in [
        url.replace("127.0.0.1", "localhost"),
        url.replace("65535", "65536"),
        url.replace("65535", "01234"),
        url.replace("65535", "0"),
        url.replace("65535", "+42"),
        url.replace("abc", "ABC"),
        url.replace("0.ts", "0.ts?token"),
        url.replace("0.ts", "0.ts\nfile /tmp/other"),
        url.replace("0.ts", "0."),
        url.replace("0.ts", ".ts"),
        url.replace("0.ts", "1.abcdef"),
        url.replace("0.ts", "../0.ts"),
        url.replace("0.ts", "abc.ts"),
    ] {
        assert!(validate(TV, &candidate).is_err());
    }
}

#[test]
fn lists_paired_devices_and_forwards_the_pairing_code() {
    let messages = [
        json!({"t":"hello"}),
        json!({"t":"state"}),
        json!({"t":"tvs","tvs":[{"paired":true,"id":TV,"name":"Bedroom","online":false},{"paired":false}]}),
        json!({"t":"hello"}),
        json!({"t":"code"}),
        json!({"t":"confirm"}),
        json!({"t":"paired","id":TV}),
    ];
    let bytes = messages.into_iter().flat_map(wire).collect::<Vec<_>>();
    let mut bridge = Bridge::new(Cursor::new(bytes), Vec::new());
    assert_eq!(
        bridge.devices().unwrap(),
        [json!({"id":TV,"name":"Bedroom"})]
    );
    assert_eq!(
        bridge.pair("10.0.0.1", b" 012345 \n".as_slice()).unwrap(),
        TV
    );
    let mut sent = bridge.output.as_slice();
    assert_eq!(
        read_message(&mut sent).unwrap(),
        json!({"t":"pair","address":"10.0.0.1"})
    );
    assert_eq!(
        read_message(&mut sent).unwrap(),
        json!({"t":"code","code":"012345"})
    );
    assert!(sent.is_empty());
    assert!(bridge.receive(1).is_err());
    assert!(bridge.needs_keyframe().is_err());
}

#[test]
fn rejects_broken_or_stopped_bridge_messages() {
    for mut bytes in [
        vec![],
        vec![0; 4],
        vec![255; 4],
        vec![10, 0, 0, 0, 1],
        vec![1, 0, 0, 0, 0],
        wire(json!({})),
        wire(json!({"t":"stopped"})),
        wire(json!({"t":"failed"})),
    ] {
        assert!(read_message(&mut Cursor::new(&mut bytes)).is_err());
    }
}

fn relay(audio: bool) -> (String, thread::JoinHandle<()>) {
    let mut ffmpeg = Command::new("ffmpeg");
    ffmpeg.args([
        "-v",
        "error",
        "-f",
        "lavfi",
        "-i",
        if audio {
            "testsrc2=s=192x108:r=60"
        } else {
            "testsrc2=s=192x108:r=24"
        },
    ]);
    if audio {
        ffmpeg.args(["-f", "lavfi", "-i", "sine", "-c:a", "aac"]);
    }
    let fixture = ffmpeg
        .args(["-t", "1.3", "-c:v", "mpeg2video", "-f", "mpegts", "pipe:1"])
        .output()
        .unwrap();
    assert!(
        fixture.status.success(),
        "{:?}",
        String::from_utf8_lossy(&fixture.stderr)
    );
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}{PATH}", listener.local_addr().unwrap());
    let server = thread::spawn(move || {
        let (mut client, _) = listener.accept().unwrap();
        let mut lines = BufReader::new(&client).lines();
        assert_eq!(
            lines.next().unwrap().unwrap(),
            format!("GET {PATH} HTTP/1.1")
        );
        while !lines.next().unwrap().unwrap().is_empty() {}
        write!(client, "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nConnection: close\r\nContent-Length: {}\r\n\r\n",fixture.stdout.len()).unwrap();
        client.write_all(&fixture.stdout).unwrap();
    });
    (url, server)
}

fn fake_tv(request_keyframe: bool) -> (Bridge<UnixStream>, thread::JoinHandle<Vec<Value>>) {
    let (client, mut server) = UnixStream::pair().unwrap();
    let bridge = Bridge::new(client.try_clone().unwrap(), client);
    let task = thread::spawn(move || {
        let mut messages = Vec::new();
        let mut requested = false;
        loop {
            let msg = read_message(&mut server).unwrap();
            let kind = msg["t"].as_str().unwrap();
            match kind {
                "start" => {
                    server.write_all(&wire(json!({"t":"hello"}))).unwrap();
                    server.write_all(&wire(json!({"t":"ready"}))).unwrap();
                }
                "v" if request_keyframe && !requested => {
                    server.write_all(&wire(json!({"t":"slow"}))).unwrap();
                    server.write_all(&wire(json!({"t":"keyframe"}))).unwrap();
                    requested = true;
                }
                "stop" => {
                    server.write_all(&wire(json!({"t":"stopped"}))).unwrap();
                    return messages;
                }
                _ => {}
            }
            messages.push(msg);
        }
    });
    (bridge, task)
}

fn transcode(audio: bool) -> Vec<Value> {
    let (url, server) = relay(audio);
    let mut encoder = encoder::start(&url).unwrap();
    #[cfg(target_os = "linux")]
    {
        let args = std::fs::read(format!("/proc/{}/cmdline", encoder.0.id())).unwrap();
        assert!(!String::from_utf8_lossy(&args).contains(PATH));
    }
    let (bridge, receiver) = fake_tv(!audio);
    let mut output = Vec::new();
    let source = BufReader::new(encoder.0.stdout.take().unwrap());
    stream(TV, bridge, source, &mut output).unwrap();
    assert_eq!(output, b"ready\n");
    assert!(encoder.0.wait().unwrap().success());
    server.join().unwrap();
    receiver.join().unwrap()
}

#[test]
fn transcodes_to_paced_annex_b_and_stereo_opus() {
    let messages = transcode(true);
    assert_eq!(
        messages[0],
        json!({"t":"start","tv":TV,"spec":{
            "video":{"width":192,"height":108},"audio":{"rate":48000,"channels":2}
        }})
    );
    let mut video = 0;
    let mut audio = 0;
    let mut pts = 0;
    for msg in &messages[1..] {
        let timestamp = msg["p"].as_u64().unwrap();
        assert!(timestamp >= pts, "{timestamp} vs {pts} type {}", msg["t"]);
        pts = timestamp;
        let data = STANDARD.decode(msg["d"].as_str().unwrap()).unwrap();
        if msg["t"] == "v" {
            if video == 0 {
                assert_eq!(msg["k"], true);
            }
            assert!(data.starts_with(&[0, 0, 0, 1]));
            if msg["k"] == true {
                for kind in [7, 8, 5] {
                    assert!(
                        data.windows(5)
                            .any(|w| w[..4] == [0, 0, 0, 1] && w[4] & 31 == kind)
                    );
                }
            }
            video += 1;
        } else {
            assert_eq!(msg["t"], "a");
            assert!(!data.is_empty());
            audio += 1;
        }
    }
    assert!(pts > 1_000_000);
    assert!((35..=42).contains(&video), "{video}");
    assert!(audio >= 50);
}

#[test]
fn video_only_recovers_after_a_keyframe_request() {
    let messages = transcode(false);
    assert_eq!(
        messages[0]["spec"],
        json!({"video":{"width":192,"height":108}})
    );
    assert!(messages[1..].iter().all(|msg| msg["t"] == "v"));
    let keys = messages[1..].iter().filter(|msg| msg["k"] == true).count();
    assert!(keys >= 2);
    assert!(messages.len() < 20);
    let recovery = messages[2..].iter().find(|msg| msg["k"] == true).unwrap();
    assert!(recovery["p"].as_i64().unwrap() <= 1_100_000);
}

#[test]
fn rejects_malformed_ebml_and_truncated_avc() {
    let mut no_tracks = &[0x1f, 0x43, 0xb6, 0x75, 0x80][..];
    assert!(encoder::tracks(&mut no_tracks).is_err());
    for bytes in [
        &[0u8][..],
        &[0xa3, 0x01, 255, 255, 255, 255, 255, 255, 255],
        &[0xa3, 0x84, 0x81, 0, 0, 0],
        &[0xa3, 0x85, 0x81, 0, 0, 0, 0],
        &[0xa3, 0x88, 0x81, 0, 0, 0, 0, 0, 0, 1],
        &[0xe7, 0x87, 0, 0, 0, 0, 0, 0, 0],
    ] {
        assert!(encoder::next(&mut Cursor::new(bytes), &mut 0).is_err());
    }
}

#[test]
fn time_jump_rebases_and_requires_an_initial_picture() {
    let header = [
        0xb0, 0x81, 160, 0xba, 0x81, 90, 0x1f, 0x43, 0xb6, 0x75, 0x80,
    ];
    let (bridge, remote) = fake_tv(false);
    assert!(stream(TV, bridge, header.as_slice(), Vec::new()).is_err());
    assert_eq!(remote.join().unwrap().len(), 1);
    let (bridge, remote) = fake_tv(false);
    let bytes = [
        header.as_slice(),
        &[
            0xe7, 0x82, 0x27, 0x10, 0xa3, 0x89, 0x81, 0, 0, 0x80, 0, 0, 0, 1, 0x65,
        ],
    ]
    .concat();
    stream(TV, bridge, bytes.as_slice(), Vec::new()).unwrap();
    let messages = remote.join().unwrap();
    assert!(messages[1]["p"].as_i64().unwrap() < 1_000_000);
}
