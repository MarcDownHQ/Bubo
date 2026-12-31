use nightglass_core::{Config, Http, IptvError, RelayServer, Sharing};
use nightglass_plugin_host::Host;
use std::io::{self, BufRead, Write};
use std::path::Path;

fn config(address: &str, code: &str) -> Config {
    [("address", address), ("code", code)]
        .map(|(key, value)| (key.to_string(), value.to_string()))
        .into()
}

#[tokio::main]
async fn main() {
    let http = Http::new();
    let host = Host::new(&http).unwrap();
    let plugin = host.load(Path::new("dist/bubo.wasm")).await.unwrap();
    assert_eq!(plugin.info().id, "bubo");
    assert!(plugin.catalog(&Default::default()).await.is_err());
    let mut lines = io::stdin().lock().lines();
    let mut line = || lines.next().unwrap().unwrap();
    let (address, code) = (line(), line());
    let [config, wrong] = [code.as_str(), "00000000"].map(|code| config(&address, code));
    let catalog = plugin.catalog(&config).await.unwrap();
    assert_eq!(catalog.channels.len(), 1);
    let channel = &catalog.channels[0];
    assert!(channel.headers.is_empty());
    assert!(!plugin.shareable(&config, channel).await);
    assert!(matches!(
        plugin.stream_url(&config, channel).await,
        Err(IptvError::ActionRequired(_))
    ));
    let relay = RelayServer::new(http);
    let mut source = nightglass_core::Playback::stored(&line()).unwrap();
    source.headers.insert("X-Test".into(), "fixture".into());
    let outgoing = relay
        .relay(plugin.clone(), config.clone(), source, Sharing::Off)
        .await
        .unwrap();
    println!("{}", outgoing.url);
    io::stdout().flush().unwrap();
    line();
    assert!(matches!(
        plugin.stream_url(&wrong, channel).await,
        Err(IptvError::AuthFailed)
    ));
    let playback = plugin.stream_url(&config, channel).await.unwrap();
    assert!(playback.relay.is_none() && playback.headers.is_empty());
    println!("{}", playback.url);
    io::stdout().flush().unwrap();
    line();
}
