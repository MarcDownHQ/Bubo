use super::*;
use std::io::Read;
use std::os::unix::fs::PermissionsExt;
use std::sync::mpsc;

#[test]
fn discovery_only_uses_lan_addresses() {
    for ip in [
        "10.0.0.1",
        "172.16.0.1",
        "172.31.255.254",
        "192.168.10.1",
        "127.1.0.2",
        "169.254.1.1",
    ] {
        assert!(local(ip.parse().unwrap()));
    }
    for ip in [
        "172.15.255.255",
        "172.32.0.0",
        "192.0.2.1",
        "0.0.0.0",
        "::1",
        "224.0.0.251",
    ] {
        assert!(!local(ip.parse().unwrap()));
    }
    assert!(advertise(&[], &[0; 32]).unwrap().is_none());
}

#[test]
fn key_is_private_and_persistent() {
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().join("bubo-nightglass");
    let key = player_key(&folder).unwrap();
    assert_eq!(key.len(), 64);
    assert_eq!(key, player_key(&folder).unwrap());
    assert_ne!(key, player_key(dir.path()).unwrap());
    for path in [folder.clone(), folder.join("key")] {
        assert_eq!(path.metadata().unwrap().permissions().mode() & 0o077, 0);
    }
    for invalid in [String::new(), "z".repeat(64), "0".repeat(65)] {
        fs::write(folder.join("key"), &invalid).unwrap();
        assert!(player_key(&folder).is_err());
        assert_eq!(fs::read_to_string(folder.join("key")).unwrap(), invalid);
    }
}

#[test]
fn excess_connections_are_closed() {
    let listener = bind(Ipv4Addr::LOCALHOST, 0).unwrap();
    let address = listener.local_addr().unwrap();
    let (ready, accepted) = mpsc::channel();
    listen(listener, move |mut socket| {
        ready.send(socket.read_timeout()?)?;
        socket.read_exact(&mut [0])?;
        Ok(())
    });
    let _clients: Vec<_> = (0..16)
        .map(|_| {
            let client = TcpStream::connect(address).unwrap();
            assert_eq!(
                accepted.recv_timeout(Duration::from_secs(2)).unwrap(),
                Some(Duration::from_secs(8))
            );
            client
        })
        .collect();
    let mut extra = TcpStream::connect(address).unwrap();
    extra
        .set_read_timeout(Some(Duration::from_secs(2)))
        .unwrap();
    assert_eq!(extra.read(&mut [0]).unwrap(), 0);
}
