mod common;
use fcast_webrtc::{InternalMessage, MirroringOfferRx, SignallingChannel};
use gst::prelude::*;
use std::io::{Read, Write};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::mpsc::unbounded_channel;

#[test]
fn browser_media() {
    common::init();
    let mut offer = String::new();
    std::io::stdin().read_to_string(&mut offer).unwrap();
    let (tx, mut answers) = unbounded_channel();
    let (send, offers) = unbounded_channel();
    let src = gst::ElementFactory::make("fwebrtcsrc").build().unwrap();
    src.set_property(
        "signalling-channel",
        SignallingChannel {
            tx,
            offer_rx: MirroringOfferRx(Arc::new(parking_lot::Mutex::new(Some(offers)))),
        },
    );
    let receiver = common::Receiver::new(src);
    receiver.play();
    send.send(offer).unwrap();
    let start = Instant::now();
    loop {
        if let Ok(error) = receiver.errors.try_recv() {
            panic!("receiver error {error}");
        }
        if let Ok(InternalMessage::Answer { sdp }) = answers.try_recv() {
            let mut out = std::io::stdout().lock();
            write!(out, "ANSWER {}\n{}", sdp.len(), sdp).unwrap();
            out.flush().unwrap();
        }
        if let Ok((name, caps)) = receiver.pads.try_recv() {
            eprintln!("Pad {name} {}", caps.structure(0).unwrap().name());
        }
        if start.elapsed() >= Duration::from_secs(8) {
            break;
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    receiver.pipeline.set_state(gst::State::Null).unwrap();
    let samples = receiver.samples.lock().unwrap();
    eprintln!("Received {samples:?}");
    for kind in ["audio", "video"] {
        assert!(
            samples
                .iter()
                .any(|(name, n)| name.starts_with(kind) && *n > 15)
        );
    }
}
