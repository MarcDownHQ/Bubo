use nightglass_core::{Http, RelayServer, Sharing};
use nightglass_plugin_host::Host;
use std::io::{self, BufRead, Write};
use std::path::Path;

#[tokio::main]
async fn main() {
    let http = Http::new();
    let host = Host::new(&http).unwrap();
    let plugin = host.load(Path::new("dist/bubo.wasm")).await.unwrap();
    assert_eq!(plugin.info().id, "bubo");
    assert!(plugin.catalog(&Default::default()).await.is_err());
    let mut lines = io::stdin().lock().lines();
    let key = lines.next().unwrap().unwrap();
    let config = [("key".to_string(), key)].into_iter().collect();
    let catalog = plugin.catalog(&config).await.unwrap();
    assert_eq!(catalog.channels.len(), 1);
    let channel = &catalog.channels[0];
    assert!(channel.headers.is_empty());
    assert!(!plugin.shareable(&config, channel).await);
    assert!(matches!(
        plugin.stream_url(&config, channel).await,
        Err(nightglass_core::IptvError::ActionRequired(_))
    ));
    let relay = RelayServer::new(http);
    let mut source = nightglass_core::Playback::stored(&lines.next().unwrap().unwrap()).unwrap();
    source.headers.insert("X-Test".into(), "fixture".into());
    let outgoing = relay
        .relay(plugin.clone(), config.clone(), source, Sharing::Off)
        .await
        .unwrap();
    println!("{}", outgoing.url);
    io::stdout().flush().unwrap();
    lines.next().unwrap().unwrap();
    let playback = plugin.stream_url(&config, channel).await.unwrap();
    assert!(playback.relay.is_some());

    let local = relay
        .relay(plugin, config, playback, Sharing::Off)
        .await
        .unwrap();
    assert!(local.headers.is_empty());
    println!("{}", local.url);
    io::stdout().flush().unwrap();
    lines.next();
}
