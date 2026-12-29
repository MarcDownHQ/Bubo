use super::*;
use openssl::ssl::{Ssl, SslMethod, SslStream, SslVerifyMode, SslVersion};
use std::{
    fs,
    net::TcpListener,
    os::unix::{fs::PermissionsExt, net::UnixStream},
    thread::{self, JoinHandle},
};
use tempfile::{TempDir, tempdir};

struct Client {
    context: SslContext,
    fingerprint: Fingerprint,
    marker: PathBuf,
}

impl Client {
    fn new(home: &Path, file: &str) -> Self {
        let (identity, fingerprint) = tls::identity(&home.join(file)).unwrap();
        let mut ctx = SslContext::builder(SslMethod::tls_client()).unwrap();
        ctx.set_certificate(identity.certificate().unwrap())
            .unwrap();
        ctx.set_private_key(identity.private_key().unwrap())
            .unwrap();
        ctx.set_verify(SslVerifyMode::PEER);
        ctx.set_ca_file(home.join("receiver.pem")).unwrap();
        let id = fingerprint
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<String>();
        Self {
            context: ctx.build(),
            fingerprint,
            marker: home.join("peers").join(id),
        }
    }

    fn trust(&self) {
        fs::write(&self.marker, []).unwrap();
    }
}

struct Connection {
    stream: SslStream<TcpStream>,
    server: JoinHandle<Result<()>>,
    terminal: UnixStream,
}

impl Connection {
    fn send(&mut self, msg: Value) {
        self.frame(0, &serde_json::to_vec(&msg).unwrap());
    }

    fn frame(&mut self, kind: u8, data: &[u8]) {
        let mut frame = ((data.len() + 1) as u32).to_be_bytes().to_vec();
        frame.push(kind);
        frame.extend(data);
        self.stream.write_all(&frame).unwrap();
    }

    fn expect(&mut self, kind: &str) -> Value {
        let mut header = [0; 5];
        self.stream.read_exact(&mut header).unwrap();
        assert_eq!(header[4], 0);
        let mut body = vec![0; u32::from_be_bytes(header[..4].try_into().unwrap()) as usize - 1];
        self.stream.read_exact(&mut body).unwrap();
        let response: Value = serde_json::from_slice(&body).unwrap();
        assert_eq!(response["t"], kind, "{response}");
        response
    }

    fn hello(&mut self, paired: bool) {
        self.send(json!({"t":"hello", "v":2,"name":"sender\n"}));
        let hello = self.expect("hello");
        assert_eq!(hello["name"], "Nightglass");
        assert_eq!(hello["paired"], paired);
        if paired {
            assert_eq!(
                hello["capabilities"],
                json!({"video":["video/avc"],"audio":["audio/opus","audio/mp4a-latm"]})
            );
        } else {
            assert!(hello.get("capabilities").is_none());
        }
    }

    fn finish(self) -> Result<()> {
        drop(self.stream);
        self.server.join().unwrap()
    }
}

struct Fixture {
    home: TempDir,
    receiver: Arc<Receiver>,
    client: Client,
}

fn sockets() -> (TcpStream, TcpStream) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let client = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
    client
        .set_read_timeout(Some(Duration::from_secs(3)))
        .unwrap();
    client.set_nodelay(true).unwrap();
    (listener.accept().unwrap().0, client)
}

impl Fixture {
    fn new() -> Self {
        let home = tempdir().unwrap();
        let receiver = Arc::new(Receiver::new(home.path(), Active::default()).unwrap());
        let client = Client::new(home.path(), "sender.pem");
        Self {
            home,
            receiver,
            client,
        }
    }

    fn dial(&self, client: &Client) -> Connection {
        let receiver = self.receiver.clone();
        let (socket, remote) = sockets();
        let (input, terminal) = UnixStream::pair().unwrap();
        let server = thread::spawn(move || receiver.handle(socket, input));
        let stream = Ssl::new(&client.context).unwrap().connect(remote).unwrap();
        assert_eq!(stream.ssl().version_str(), "TLSv1.3");
        Connection {
            stream,
            server,
            terminal,
        }
    }

    fn connect(&self) -> Connection {
        self.dial(&self.client)
    }

    fn start(&self) -> (Connection, Value) {
        self.client.trust();
        let mut control = self.connect();
        control.hello(true);
        control.send(json!({"t":"start","spec":spec()}));
        let token = control.expect("ready")["session"].take();
        assert_eq!(decode(&token).unwrap().len(), 32);
        assert_eq!(control.expect("state")["state"], "buffering");
        assert!(self.receiver.active.lock().unwrap().is_some());
        (control, token)
    }

    fn attach(&self, token: &Value) -> Connection {
        let mut media = self.connect();
        media.send(json!({"t":"hello","v":2,"media":token}));
        assert_eq!(media.expect("hello")["paired"], true);
        media
    }
}

fn spec() -> Value {
    json!({"live":true,"video":{"mime":"video/avc","width":160,"height":90}})
}

#[test]
fn persisted_identity_and_invalid_credentials() {
    let f = Fixture::new();
    let pem = f.home.path().join("receiver.pem");
    assert_eq!(
        fs::metadata(&pem).unwrap().permissions().mode() & 0o777,
        0o600
    );
    let load = || Receiver::new(f.home.path(), Active::default());
    assert_eq!(load().unwrap().fingerprint(), f.receiver.fingerprint());
    fs::write(&pem, b"bad").unwrap();
    assert!(load().is_err());
    assert_eq!(fs::read(pem).unwrap(), b"bad");
}

#[test]
fn tls_requires_client_certificate_and_version_13() {
    let f = Fixture::new();
    for legacy in [true, false] {
        let mut ctx = SslContext::builder(SslMethod::tls_client()).unwrap();
        if legacy {
            ctx.set_max_proto_version(Some(SslVersion::TLS1_2)).unwrap();
            ctx.set_certificate(f.client.context.certificate().unwrap())
                .unwrap();
            ctx.set_private_key(f.client.context.private_key().unwrap())
                .unwrap();
        }
        let receiver = f.receiver.clone();
        let (server, client) = sockets();
        let worker = thread::spawn(move || receiver.connect(server));
        let result = Ssl::new(&ctx.build()).unwrap().connect(client);
        if legacy {
            assert!(result.is_err());
        }
        assert!(worker.join().unwrap().is_err());
    }
}

#[test]
fn approval_requires_exact_code_and_bounded_input() {
    for (text, valid) in [
        ("allow 123456\n", true),
        ("allow 012345", false),
        ("yes\n", false),
        ("", false),
        (&"x".repeat(128), false),
    ] {
        let (input, mut output) = UnixStream::pair().unwrap();
        output.write_all(text.as_bytes()).unwrap();
        drop(output);
        assert_eq!(approval(input, "123456").unwrap(), valid);
    }
    let (a, _b) = UnixStream::pair().unwrap();
    assert!(!tls::wait(&a, libc::POLLIN, Instant::now()).unwrap());
}

#[test]
fn pairing_binds_both_certificates_and_nonces_to_an_explicit_confirmation() {
    let f = Fixture::new();
    let remote = [11u8; 32];
    for allow in [false, true] {
        let mut connection = f.connect();
        connection.hello(false);
        connection.send(json!({"t":"pair","commit":STANDARD.encode(sha256(&remote))}));
        let nonce = decode(&connection.expect("nonce")["nonce"]).unwrap();
        let data = [
            b"bubo pairing 1".as_slice(),
            &f.client.fingerprint,
            &f.receiver.fingerprint(),
            &remote,
            &nonce,
        ]
        .concat();
        let code = u32::from_be_bytes(sha256(&data)[..4].try_into().unwrap()) % 1_000_000;

        connection.send(json!({"t":"reveal","nonce":STANDARD.encode(remote)}));
        assert!(!f.client.marker.exists());
        connection.send(json!({"t":"confirm"}));
        if allow {
            writeln!(connection.terminal, "allow {code:06}").unwrap();
            connection.expect("paired");
        } else {
            writeln!(connection.terminal, "no").unwrap();
            assert_eq!(connection.expect("stopped")["reason"], "refused");
        }
        connection.finish().unwrap();
        assert_eq!(f.client.marker.is_file(), allow);
    }
}

#[test]
fn busy_and_mismatched_pairings_never_persist() {
    let f = Fixture::new();
    let mut first = f.connect();
    first.hello(false);
    let pair = json!({"t":"pair","commit":STANDARD.encode([1;32])});
    first.send(pair.clone());
    first.expect("nonce");
    let mut second = f.connect();
    second.hello(false);
    second.send(pair);
    assert_eq!(second.expect("stopped")["reason"], "busy");
    second.finish().unwrap();
    first.send(json!({"t":"reveal","nonce":STANDARD.encode([2;32])}));
    assert!(first.finish().is_err());
    assert!(!f.client.marker.exists());
    assert!(f.receiver.pairing.try_lock().is_ok());
}

#[test]
fn rejects_bad_headers_before_payload_and_invalid_control_messages() {
    let f = Fixture::new();
    for (size, kind) in [(0u32, 0), (262146, 0), (11, 1), (8_388_619, 2), (11, 3)] {
        let mut c = f.connect();
        c.stream
            .write_all(&[size.to_be_bytes().as_slice(), &[kind]].concat())
            .unwrap();
        assert!(
            c.server
                .join()
                .unwrap()
                .unwrap_err()
                .to_string()
                .contains("header")
        );
    }
    for body in [
        "[]",
        r#"{"t":1}"#,
        &"[".repeat(65),
        r#"{"t":"hello","v":1}"#,
        r#"{"t":"start"}"#,
        "?",
    ] {
        let mut c = f.connect();
        c.frame(0, body.as_bytes());
        assert!(c.finish().is_err());
    }
    for invalid in [
        json!(false),
        json!("AAAA"),
        json!("=".repeat(44)),
        json!("A".repeat(44)),
    ] {
        assert!(decode(&invalid).is_err());
    }
    let mut c = f.connect();
    for part in b"\0\0\0\x14\0{\"t\":\"hello\",\"v\":2}".chunks(2) {
        c.stream.write_all(part).unwrap();
    }
    assert_eq!(c.expect("hello")["paired"], false);
    assert!(c.finish().is_err());
}

#[test]
fn only_one_supported_cast_and_approved_media_owner() {
    let f = Fixture::new();
    let mut untrusted = f.connect();
    untrusted.send(json!({"t":"hello","v":2,"media":STANDARD.encode([1;32])}));
    assert!(untrusted.finish().is_err());

    f.client.trust();
    let mut bad = f.connect();
    bad.hello(true);
    bad.send(json!({"t":"start","spec":{"live":false}}));
    assert_eq!(bad.expect("stopped")["reason"], "unsupported");
    bad.finish().unwrap();

    let (mut control, token) = f.start();
    let mut busy = f.connect();
    busy.hello(true);
    busy.send(json!({"t":"start","spec":spec()}));
    assert_eq!(busy.expect("stopped")["reason"], "busy");
    busy.finish().unwrap();

    let other = Client::new(f.home.path(), "other.pem");
    let mut pair = f.dial(&other);
    pair.hello(false);
    pair.send(json!({"t":"pair","commit":STANDARD.encode([0;32])}));
    assert_eq!(pair.expect("stopped")["reason"], "busy");
    pair.finish().unwrap();

    other.trust();
    let mut impostor = f.dial(&other);
    impostor.send(json!({"t":"hello","v":2,"media":token}));
    assert!(impostor.finish().is_err());
    let mut wrong = f.connect();
    wrong.send(json!({"t":"hello","v":2,"media":STANDARD.encode([0;32])}));
    assert!(wrong.finish().is_err());

    let mut media = f.attach(&token);
    let mut again = f.connect();
    again.send(json!({"t":"hello","v":2,"media":token}));
    assert!(again.finish().is_err());
    control.send(json!({"t":"stop"}));
    control.finish().unwrap();
    assert!(f.receiver.active.lock().unwrap().is_none());
    assert!(media.stream.read_exact(&mut [0]).is_err());
    let _ = media.server.join().unwrap();
    let mut expired = f.connect();
    expired.send(json!({"t":"hello","v":2,"media":token}));
    assert!(expired.finish().is_err());
}

#[test]
fn control_tracks_media_and_releases_the_cast_at_end() {
    let f = Fixture::new();
    let (mut control, token) = f.start();
    let mut media = f.attach(&token);
    media.send(json!({"t":"ping"}));
    let frame = [
        &[1u8][..],
        &9000i64.to_be_bytes(),
        b"\0\0\x01\x67\x42\x01\x1e\0\0\x01\x68\x01\0\0\x01\x65\x02",
    ]
    .concat();
    media.frame(1, &frame);
    control.send(json!({"t":"ping"}));
    for (command, state) in [("pause", "paused"), ("resume", "playing")] {
        control.send(json!({"t":command}));
        let mut reply = control.expect("state");
        for _ in 0..4 {
            if reply["state"] == state && reply["rendered"] == 1 {
                break;
            }
            reply = control.expect("state");
        }
        assert_eq!(reply["state"], state);
        assert_eq!(reply["rendered"], 1);
        assert_eq!(reply["position"], 9000);
    }
    media.send(json!({"t":"end"}));
    media.finish().unwrap();
    control.server.join().unwrap().unwrap();
    assert!(f.receiver.active.lock().unwrap().is_none());
}

#[test]
fn malformed_media_ends_only_its_session() {
    let f = Fixture::new();
    for (kind, body) in [
        (0, br#"{"t":"start"}"#.as_slice()),
        (1, b"x"),
        (2, &[0; 10]),
        (1, &[2; 10]),
        (1, b"\x00\xff\xff\xff\xff\xff\xff\xff\xffx"),
    ] {
        let (control, token) = f.start();
        let mut media = f.attach(&token);
        media.frame(kind, body);
        assert!(media.finish().is_err());
        control.server.join().unwrap().unwrap();
        assert!(f.receiver.active.lock().unwrap().is_none());
    }
}

#[test]
fn incomplete_frame_expires_on_its_deadline() {
    let f = Fixture::new();
    let (server, client) = sockets();
    let receiver = f.receiver.clone();
    let worker = thread::spawn(move || {
        let mut wire = Wire::accept(server, &receiver.tls).unwrap();
        wire.message(Instant::now() + Duration::from_millis(100))
    });
    let mut tls = Ssl::new(&f.client.context)
        .unwrap()
        .connect(client)
        .unwrap();
    tls.write_all(b"\x00\x00\x00\x14\x00{").unwrap();
    assert_eq!(
        worker.join().unwrap().unwrap_err().to_string(),
        "TLS timeout"
    );
}

#[test]
fn bulk_tls_write_survives_backpressure() {
    let f = Fixture::new();
    let (server, client) = sockets();
    socket2::SockRef::from(&server)
        .set_send_buffer_size(4096)
        .unwrap();
    let receiver = f.receiver.clone();
    let worker = thread::spawn(move || {
        let mut wire = Wire::accept(server, &receiver.tls)?;
        wire.send(json!({"t":"test","data":"x".repeat(220_000)}))
    });
    let mut tls = Ssl::new(&f.client.context)
        .unwrap()
        .connect(client)
        .unwrap();
    let mut header = [0; 5];
    tls.read_exact(&mut header).unwrap();
    let mut body = vec![0; u32::from_be_bytes(header[..4].try_into().unwrap()) as usize - 1];
    tls.read_exact(&mut body).unwrap();
    let msg: Value = serde_json::from_slice(&body).unwrap();
    assert_eq!(msg["data"], "x".repeat(220_000));
    worker.join().unwrap().unwrap();
}
