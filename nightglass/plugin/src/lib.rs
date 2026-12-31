use std::time::{SystemTime, UNIX_EPOCH};

use nightglass_plugin::http::{Request, Response, send};
use nightglass_plugin::types::*;
use nightglass_plugin::{Guest, export, sharing};

struct Bubo;

const STREAM: &str = "http://bubo.invalid/live";
const PORT: &str = "46984";

fn setting<'a>(config: &'a Config, name: &str) -> Result<&'a str, Error> {
    config
        .iter()
        .find(|(key, _)| key == name)
        .map(|(_, value)| value.trim())
        .filter(|value| !value.is_empty())
        .ok_or_else(|| Error::Setting(name.into()))
}

fn base(config: &Config) -> Result<String, Error> {
    let address = setting(config, "address")?;
    let (host, port) = address.split_once(':').unwrap_or((address, PORT));
    let valid = host.parse::<std::net::Ipv4Addr>().is_ok()
        && port
            .parse::<std::num::NonZeroU16>()
            .is_ok_and(|number| number.to_string() == port);
    if !valid {
        return Err(Error::Setting("address".into()));
    }
    Ok(format!("http://{host}:{port}"))
}

fn authorization(config: &Config) -> Result<(String, String), Error> {
    let code: String = setting(config, "code")?
        .chars()
        .filter(|c| !c.is_whitespace())
        .collect();
    if code.len() != 8 || !code.bytes().all(|c| c.is_ascii_digit()) {
        return Err(Error::Setting("code".into()));
    }
    Ok(("Authorization".into(), format!("Bearer {code}")))
}

fn resolve(
    config: &Config,
    channel: &Channel,
    now: u128,
    send: impl FnOnce(&Request) -> Result<Response, Error>,
) -> Result<Playback, Error> {
    if channel.id != "live" {
        return Err(Error::BadResponse("Unknown Bubo channel".into()));
    }
    let base = base(config)?;
    let waiting = Error::ActionRequired(Prompt {
        message: "Choose Nightglass in Bubo on your phone and start casting. Already casting? Check the address in Sources.".into(),
        url: None,
        code: None,
        retry_in: Some(2),
    });
    let request = Request {
        url: format!("{base}/status"),
        method: "GET".into(),
        headers: vec![
            authorization(config)?,
            ("X-Bubo-Time".into(), now.to_string()),
        ],
        browser: None,
        body: None,
    };
    let Ok(response) = send(&request) else {
        return Err(waiting);
    };
    match response.status {
        200 => {}
        401 | 403 => return Err(Error::AuthFailed),
        code => return Err(Error::Http(code)),
    }
    let path = String::from_utf8(response.body)
        .ok()
        .filter(|path| path.starts_with('/') && path.ends_with("/live.m3u8"))
        .ok_or_else(|| Error::BadResponse("Not a Bubo cast".into()))?;
    Ok(Playback {
        url: format!("{base}{path}"),
        headers: vec![],
        relay: None,
        tracks: vec![],
        chapters: vec![],
        drm: None,
    })
}

fn field(key: &str, label: &str, placeholder: &str) -> Field {
    Field {
        key: key.into(),
        label: label.into(),
        kind: FieldKind::Text,
        required: true,
        placeholder: Some(placeholder.into()),
        default: None,
    }
}

impl Guest for Bubo {
    fn describe() -> ProviderInfo {
        ProviderInfo {
            id: "bubo".into(),
            name: "Bubo".into(),
            resolves_streams: true,
            presets: vec![],
            fields: vec![
                field("address", "Address shown in Bubo", "192.168.1.20"),
                field("code", "Code shown in Bubo", "12345678"),
            ],
        }
    }

    fn load_catalog(config: Config) -> Result<Catalog, Error> {
        base(&config)?;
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
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_or(0, |time| time.as_millis());
        resolve(&config, &channel, now, send)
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
