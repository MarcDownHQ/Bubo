use nightglass_plugin::http::{Request, Response, send};
use nightglass_plugin::types::*;
use nightglass_plugin::{Guest, export, sharing};

struct Bubo;

const STREAM: &str = "http://127.0.0.1:46982/live.mkv";

fn authorization(config: &Config) -> Result<(String, String), Error> {
    let (_, key) = config
        .iter()
        .find(|(k, _)| k == "key")
        .ok_or_else(|| Error::Setting("key".into()))?;
    let key = key.trim();
    if key.len() != 64 || !key.bytes().all(|c| c.is_ascii_hexdigit()) {
        return Err(Error::Setting("key".into()));
    }
    Ok((
        "Authorization".into(),
        format!("Bearer {}", key.to_ascii_lowercase()),
    ))
}

fn resolve(
    config: Config,
    channel: Channel,
    send: impl FnOnce(&Request) -> Result<Response, Error>,
) -> Result<Playback, Error> {
    if channel.id != "live" || channel.stream != STREAM {
        return Err(Error::BadResponse("Unknown Bubo channel".into()));
    }
    let headers = vec![authorization(&config)?];
    let response = send(&Request {
        url: "http://127.0.0.1:46982/status".into(),
        method: "GET".into(),
        headers: headers.clone(),
        browser: None,
        body: None,
    })
    .map_err(|_| Error::Network("Start bubo-nightglass receive on this computer.".into()))?;
    match response.status {
        200 => Ok(Playback {
            url: STREAM.into(),
            headers,
            relay: Some(Relay {
                browser: None,
                filter: false,
            }),
            tracks: vec![],
            chapters: vec![],
            drm: None,
        }),
        204 => Err(Error::ActionRequired(Prompt {
            message: "Ready to receive. Start casting to Nightglass from Bubo.".into(),
            url: None,
            code: None,
            retry_in: Some(2),
        })),
        401 | 403 => Err(Error::AuthFailed),
        code => Err(Error::Http(code)),
    }
}

impl Guest for Bubo {
    fn describe() -> ProviderInfo {
        ProviderInfo {
            id: "bubo".into(),
            name: "Bubo".into(),
            resolves_streams: true,
            presets: vec![],
            fields: vec![Field {
                key: "key".into(),
                label: "Receiver key".into(),
                kind: FieldKind::Secret,
                required: true,
                placeholder: Some("From bubo-nightglass receive".into()),
                default: None,
            }],
        }
    }

    fn load_catalog(config: Config) -> Result<Catalog, Error> {
        authorization(&config)?;
        Ok(Catalog {
            channels: vec![Channel {
                id: "live".into(),
                name: "Bubo Cast".into(),
                number: None,
                group: None,
                logo: None,
                epg_id: None,
                stream: STREAM.into(),
                headers: vec![],
                catchup_window: None,
                protected: false,
            }],
            movies: vec![],
            series: vec![],
            programmes: vec![],
            epg_url: None,
            account: None,
        })
    }

    fn stream_url(config: Config, channel: Channel) -> Result<Playback, Error> {
        resolve(config, channel, send)
    }

    fn catchup_url(_: Config, _: Channel, _: i64, _: i64) -> Result<Playback, Error> {
        Err(Error::BadResponse("Bubo casts are live.".into()))
    }
    fn episodes(_: Config, _: Series) -> Result<Vec<Episode>, Error> {
        Ok(vec![])
    }
    fn movie_url(_: Config, _: Movie) -> Result<Playback, Error> {
        Err(Error::BadResponse("Bubo casts are live.".into()))
    }
    fn episode_url(_: Config, _: Series, _: Episode) -> Result<Playback, Error> {
        Err(Error::BadResponse("Bubo casts are live.".into()))
    }
}

impl sharing::Guest for Bubo {
    fn shareable(_: Config, _: Channel) -> bool {
        false
    }
}

export!(Bubo, sharing);

#[cfg(test)]
#[path = "../../test/catalog.rs"]
mod catalog;
