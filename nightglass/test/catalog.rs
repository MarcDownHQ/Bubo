use super::*;

const NOW: u128 = 1_798_675_200_000;

fn with(address: &str, code: &str) -> Config {
    vec![
        ("address".into(), address.into()),
        ("code".into(), code.into()),
    ]
}

fn config() -> Config {
    with(" 192.168.1.20 ", " 1234 5678 ")
}

fn channel() -> Channel {
    Bubo::load_catalog(config()).unwrap().channels.remove(0)
}

fn ask(
    config: &Config,
    channel: &Channel,
    reply: Result<(u16, &[u8]), Error>,
) -> Result<Playback, Error> {
    resolve(config, channel, NOW, |request| {
        assert!(request.url.ends_with("/status"));
        assert_eq!(request.method, "GET");
        assert!(request.body.is_none() && request.browser.is_none());
        assert_eq!(
            request.headers,
            [
                ("Authorization".into(), "Bearer 12345678".into()),
                ("X-Bubo-Time".into(), NOW.to_string()),
            ]
        );
        reply.map(|(status, body)| Response {
            status,
            headers: vec![],
            body: body.into(),
        })
    })
}

fn answer(status: u16, body: &[u8]) -> Result<Playback, Error> {
    ask(&config(), &channel(), Ok((status, body)))
}

fn rejects(config: Config, name: &str) {
    for result in [
        Bubo::load_catalog(config.clone()).map(|_| ()),
        Bubo::stream_url(config.clone(), channel()).map(|_| ()),
    ] {
        assert!(
            matches!(&result, Err(Error::Setting(setting)) if setting == name),
            "{config:?}"
        );
    }
}

#[test]
fn describes_one_live_channel_that_cannot_be_shared() {
    let provider = Bubo::describe();
    assert_eq!(provider.id, "bubo");
    assert!(provider.resolves_streams);
    let keys: Vec<_> = provider.fields.iter().map(|f| f.key.as_str()).collect();
    assert_eq!(keys, ["address", "code"]);
    for field in &provider.fields {
        assert!(field.required && matches!(field.kind, FieldKind::Text));
    }
    let catalog = Bubo::load_catalog(config()).unwrap();
    assert_eq!(catalog.channels.len(), 1);
    let channel = &catalog.channels[0];
    assert_eq!(channel.name, "Bubo Cast");
    assert_eq!(channel.stream, STREAM);
    assert!(channel.headers.is_empty());
    assert!(!<Bubo as sharing::Guest>::shareable(
        config(),
        channel.clone()
    ));
}

#[test]
fn requires_an_ipv4_address_with_an_optional_port() {
    rejects(vec![("code".into(), "12345678".into())], "address");
    for address in [
        "",
        " ",
        "phone.local",
        "192.168.1",
        "192.168.1.256",
        "::1",
        "http://192.168.1.20",
        "192.168.1.20/status",
        "192.168.1.20:",
        "192.168.1.20:65536",
        "192.168.1.20:0",
        "192.168.1.20:+80",
        "192.168.1.20:1:2",
        "user@192.168.1.20",
    ] {
        rejects(with(address, "12345678"), "address");
    }
}

#[test]
fn requires_an_eight_digit_code() {
    rejects(vec![("address".into(), "192.168.1.20".into())], "code");
    for code in ["", " ", "1234567", "123456789", "1234567a", "123456é"] {
        rejects(with("192.168.1.20", code), "code");
    }
}

#[test]
fn plays_the_playlist_of_the_phone_directly() {
    for (address, base) in [
        (" 192.168.1.20 ", "http://192.168.1.20:46984"),
        ("192.168.1.20:8080", "http://192.168.1.20:8080"),
    ] {
        let config = with(address, "1234 5678");
        let playback = ask(&config, &channel(), Ok((200, b"/secret/live.m3u8"))).unwrap();
        assert_eq!(playback.url, format!("{base}/secret/live.m3u8"));
        assert!(playback.headers.is_empty() && playback.relay.is_none());
    }
}

#[test]
fn asks_to_start_a_cast_when_the_phone_does_not_answer() {
    let result = ask(&config(), &channel(), Err(Error::Network("offline".into())));
    let Err(Error::ActionRequired(prompt)) = result else {
        panic!("An idle phone should prompt the user");
    };
    assert_eq!(prompt.retry_in, Some(2));
    assert!(prompt.message.contains("Bubo"));
}

#[test]
fn separates_a_refused_code_from_a_bad_answer() {
    for status in [401, 403] {
        assert!(matches!(answer(status, b""), Err(Error::AuthFailed)));
    }
    assert!(matches!(answer(500, b""), Err(Error::Http(500))));
    for body in [
        &b""[..],
        b"\xff/live.m3u8",
        b"secret/live.m3u8",
        b"/secret/live.mkv",
        b"http://192.0.2.1/live.m3u8",
    ] {
        assert!(matches!(answer(200, body), Err(Error::BadResponse(_))));
    }
}

#[test]
fn rejects_other_channels_replay_and_on_demand_media() {
    let mut other = channel();
    other.id = "replay".into();
    let series = Series {
        id: "series".into(),
        name: "Series".into(),
        group: None,
        poster: None,
        rating: None,
        plot: None,
    };
    let movie = Movie {
        id: "movie".into(),
        name: "Movie".into(),
        group: None,
        poster: None,
        stream: STREAM.into(),
        rating: None,
        plot: None,
        duration: None,
        available_until: None,
        protected: false,
    };
    let episode = Episode {
        id: "episode".into(),
        title: "Episode".into(),
        season: None,
        number: None,
        stream: STREAM.into(),
        plot: None,
        aired: None,
        duration: None,
        thumbnail: None,
        available_until: None,
        protected: false,
    };
    assert!(Bubo::episodes(config(), series.clone()).unwrap().is_empty());
    for result in [
        ask(&config(), &other, Ok((200, b"/secret/live.m3u8"))),
        Bubo::stream_url(config(), other),
        Bubo::catchup_url(config(), channel(), 0, 60),
        Bubo::movie_url(config(), movie),
        Bubo::episode_url(config(), series, episode),
    ] {
        assert!(matches!(result, Err(Error::BadResponse(_))));
    }
}
