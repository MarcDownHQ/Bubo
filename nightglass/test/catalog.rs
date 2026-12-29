use super::*;

#[test]
fn catalog_requires_a_receiver_key() {
    for key in ["".into(), "0".repeat(63), "g".repeat(64)] {
        let config = vec![("key".into(), key)];
        assert!(matches!(Bubo::load_catalog(config), Err(Error::Setting(_))));
    }
    let config = vec![("key".into(), "A".repeat(64))];
    let catalog = Bubo::load_catalog(config).unwrap();
    assert_eq!(catalog.channels.len(), 1);
    let channel = &catalog.channels[0];
    assert_eq!(channel.stream, STREAM);
    assert!(channel.headers.is_empty());
}

fn config() -> Config {
    vec![("key".into(), format!(" {} ", "A".repeat(64)))]
}

fn channel() -> Channel {
    Bubo::load_catalog(config()).unwrap().channels.remove(0)
}

fn status(code: u16) -> Result<Playback, Error> {
    resolve(config(), channel(), |request| {
        assert_eq!(request.url, "http://127.0.0.1:46982/status");
        assert_eq!(request.method, "GET");
        assert!(request.body.is_none() && request.browser.is_none());
        assert_eq!(
            request.headers,
            [("Authorization".into(), format!("Bearer {}", "a".repeat(64)))]
        );
        Ok(Response {
            status: code,
            headers: vec![],
            body: vec![],
        })
    })
}

#[test]
fn receiver_requires_a_secret_and_cannot_recast() {
    let provider = Bubo::describe();
    assert_eq!(provider.id, "bubo");
    assert!(provider.resolves_streams);
    assert_eq!(provider.fields.len(), 1);
    let key = &provider.fields[0];
    assert!(key.required && matches!(key.kind, FieldKind::Secret));
    assert_eq!(key.key, "key");
    assert!(matches!(Bubo::load_catalog(vec![]), Err(Error::Setting(_))));
    assert!(!<Bubo as sharing::Guest>::shareable(config(), channel()));
}

#[test]
fn only_the_local_live_stream_can_receive_credentials() {
    let mut invalid = channel();
    invalid.stream = "https://example.invalid/stream".into();
    assert!(matches!(
        Bubo::stream_url(config(), invalid),
        Err(Error::BadResponse(_))
    ));
    let mut other = channel();
    other.id = "replay".into();
    assert!(matches!(
        Bubo::stream_url(config(), other),
        Err(Error::BadResponse(_))
    ));
    assert!(matches!(
        Bubo::stream_url(vec![], channel()),
        Err(Error::Setting(_))
    ));
    let playback = status(200).unwrap();
    assert_eq!(playback.url, STREAM);
    assert_eq!(playback.headers, [authorization(&config()).unwrap()]);
    assert!(!playback.relay.unwrap().filter);
}

#[test]
fn idle_auth_and_network_states_remain_distinct() {
    let Err(Error::ActionRequired(prompt)) = status(204) else {
        panic!("Idle receiver should prompt the user");
    };
    assert_eq!(prompt.retry_in, Some(2));
    assert!(prompt.message.contains("Bubo"));
    for code in [401, 403] {
        assert!(matches!(status(code), Err(Error::AuthFailed)));
    }
    assert!(matches!(status(500), Err(Error::Http(500))));
    let offline = resolve(config(), channel(), |_| {
        Err(Error::Network("offline".into()))
    });
    assert!(
        matches!(offline, Err(Error::Network(message)) if message.contains("bubo-nightglass receive"))
    );
}

#[test]
fn receiver_rejects_replay_and_on_demand_media() {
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
        Bubo::catchup_url(config(), channel(), 0, 60),
        Bubo::movie_url(config(), movie),
        Bubo::episode_url(config(), series, episode),
    ] {
        assert!(matches!(result, Err(Error::BadResponse(_))));
    }
}
