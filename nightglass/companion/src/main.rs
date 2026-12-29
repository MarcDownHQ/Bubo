mod media;
mod receiver;
mod sender;

use anyhow::{Result, ensure};
use mdns_sd::{IfKind, ServiceDaemon, ServiceInfo};
use signal_hook::{
    consts::{SIGINT, SIGTERM},
    iterator::Signals,
};
use socket2::{Domain, Socket, Type};
use std::{
    env, fs,
    io::{self, Write},
    net::{IpAddr, Ipv4Addr, SocketAddrV4, TcpListener, TcpStream},
    os::unix::fs::{DirBuilderExt, OpenOptionsExt},
    path::{Path, PathBuf},
    process::ExitCode,
    sync::Arc,
    thread,
    time::Duration,
};

const PORT: u16 = 46980;
const USAGE: &str = "Usage: bubo-nightglass receive | list | pair <address> | cast <tv>";

fn main() -> ExitCode {
    let args: Vec<_> = env::args().skip(1).collect();
    let result = match args.as_slice() {
        [cmd] if cmd == "receive" => receive(),
        [cmd] if cmd == "list" => sender::list(),
        [cmd, address] if cmd == "pair" => sender::pair(address),
        [cmd, tv] if cmd == "cast" => sender::cast(tv),
        [cmd] if matches!(cmd.as_str(), "-h" | "--help") => {
            println!("{USAGE}");
            return ExitCode::SUCCESS;
        }
        _ => {
            eprintln!("{USAGE}");
            return ExitCode::from(2);
        }
    };
    if result.is_err() {
        eprintln!(
            "Bubo could not complete the request. Check the bridge, receiver and connection."
        );
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

fn config() -> Result<PathBuf> {
    let base = match env::var_os("XDG_CONFIG_HOME").filter(|s| !s.is_empty()) {
        Some(dir) => PathBuf::from(dir),
        None => env::home_dir()
            .ok_or_else(|| anyhow::anyhow!("No home directory"))?
            .join(".config"),
    };
    Ok(base.join("bubo-nightglass"))
}

fn player_key(folder: &Path) -> Result<String> {
    fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(folder)?;
    let path = folder.join("key");
    match fs::OpenOptions::new()
        .create_new(true)
        .write(true)
        .mode(0o600)
        .open(&path)
    {
        Ok(mut file) => {
            let mut secret = [0; 32];
            openssl::rand::rand_bytes(&mut secret)?;
            let key = hex(&secret);
            file.write_all(key.as_bytes())?;
            Ok(key)
        }
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
            let key = fs::read_to_string(path)?.trim().to_owned();
            ensure!(key.len() == 64 && key.bytes().all(|b| b.is_ascii_hexdigit()));
            Ok(key)
        }
        Err(e) => Err(e.into()),
    }
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

fn local(ip: IpAddr) -> bool {
    matches!(ip, IpAddr::V4(v4) if v4.is_private() || v4.is_link_local() || v4.is_loopback())
}

fn advertise(
    addresses: &[IpAddr],
    fingerprint: &[u8; 32],
) -> Result<Option<(ServiceDaemon, String)>> {
    if addresses.is_empty() {
        return Ok(None);
    }
    let id = hex(&fingerprint[..8]);
    let info = ServiceInfo::new(
        "_bubo._tcp.local.",
        "Nightglass",
        &format!("bubo-{id}.local."),
        addresses,
        PORT,
        &[("id", id.as_str())][..],
    )?;
    let name = info.get_fullname().to_owned();
    let daemon = ServiceDaemon::new()?;
    daemon.disable_interface(IfKind::All)?;
    for ip in addresses {
        daemon.enable_interface(IfKind::Addr(*ip))?;
    }
    daemon.register(info)?;
    Ok(Some((daemon, name)))
}

fn bind(addr: Ipv4Addr, port: u16) -> Result<TcpListener> {
    let socket = Socket::new(Domain::IPV4, Type::STREAM, None)?;
    socket.set_reuse_address(true)?;
    socket.bind(&SocketAddrV4::new(addr, port).into())?;
    socket.listen(16)?;
    Ok(socket.into())
}

fn listen(listener: TcpListener, handle: impl Fn(TcpStream) -> Result<()> + Send + Sync + 'static) {
    let handle = Arc::new(handle);
    thread::spawn(move || {
        for socket in listener.incoming().flatten() {
            if Arc::strong_count(&handle) > 16
                || !socket.peer_addr().is_ok_and(|addr| local(addr.ip()))
            {
                continue;
            }
            let handle = handle.clone();
            thread::spawn(move || {
                let timeout = Some(Duration::from_secs(8));
                if socket.set_read_timeout(timeout).is_ok()
                    && socket.set_write_timeout(timeout).is_ok()
                {
                    let _ = handle(socket);
                }
            });
        }
    });
}

fn receive() -> Result<()> {
    let mut signals = Signals::new([SIGINT, SIGTERM])?;
    let listener = bind(Ipv4Addr::UNSPECIFIED, PORT)?;
    let http = bind(Ipv4Addr::LOCALHOST, 46982)?;
    let folder = config()?;
    let key = player_key(&folder)?;
    let active = media::Active::default();
    let receiver = receiver::Receiver::new(&folder, active.clone())?;
    let addresses: Vec<_> = if_addrs::get_if_addrs()?
        .iter()
        .map(|a| a.ip())
        .filter(|ip| local(*ip) && !ip.is_loopback())
        .collect();
    let service = advertise(&addresses, &receiver.fingerprint())?;
    listen(listener, move |socket| receiver.connect(socket));
    let bearer = key.clone();
    listen(http, move |socket| media::serve(socket, &bearer, &active));
    let interfaces = addresses
        .iter()
        .map(ToString::to_string)
        .collect::<Vec<_>>()
        .join(", ");
    println!("Receiver key: {key}");
    println!(
        "Nightglass listening on {}",
        if interfaces.is_empty() {
            "127.0.0.1"
        } else {
            &interfaces
        }
    );
    io::stdout().flush()?;
    signals.forever().next();
    if let Some((daemon, name)) = service {
        daemon
            .unregister(&name)?
            .recv_timeout(Duration::from_secs(1))?;
        daemon.shutdown()?.recv_timeout(Duration::from_secs(1))?;
    }
    Ok(())
}

#[cfg(test)]
#[path = "../../test/main.rs"]
mod tests;
