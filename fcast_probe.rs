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
    let pipeline = gst::Pipeline::new();
    let errors = common::bus_errors(&pipeline);
    let counts = Arc::new(parking_lot::Mutex::new([0u64; 4]));
    pipeline.connect_deep_element_added(|_, _, element| {
        for option in ["request-keyframe", "wait-for-keyframe"] {
            if element.has_property_with_type(option, bool::static_type()) {
                element.set_property(option, true);
            }
        }
    });
    pipeline.add(&src).unwrap();
    let weak = pipeline.downgrade();
    let totals = counts.clone();
    src.connect_pad_added(move |_, pad| {
        let Some(pipeline) = weak.upgrade() else { return };
        let video = pad.name().starts_with("video");
        let decoder = if video {
            "queue ! vp8dec ! videoconvert ! video/x-raw,format=RGB ! appsink name=out sync=false"
        } else {
            "queue ! opusdec ! audioconvert ! audio/x-raw,format=S16LE,channels=1,rate=48000 ! appsink name=out sync=false"
        };
        let bin = gst::parse::bin_from_description(decoder, true).unwrap();
        let sink = bin.by_name("out").unwrap().downcast::<gst_app::AppSink>().unwrap();
        let totals = totals.clone();
        sink.set_callbacks(gst_app::AppSinkCallbacks::builder().new_sample(move |sink| {
            let sample = sink.pull_sample().map_err(|_| gst::FlowError::Eos)?;
            let buf = sample.buffer().ok_or(gst::FlowError::Error)?;
            let map = buf.map_readable().map_err(|_| gst::FlowError::Error)?;
            let mut n = totals.lock();
            if video {
                n[0] += 1;
                if let Some([r,g,b]) = map.get(48..51) {
                    if *g > 160 && *r < 90 && *b < 90 { n[1] += 1; }
                }
            } else {
                n[2] += 1;
                let power = |hz:f64| {
                    let step = hz * std::f64::consts::TAU / 48000.;
                    let (mut x,mut y) = (0.,0.);
                    for (i,pair) in map.chunks_exact(2).enumerate() {
                        let value = i16::from_le_bytes([pair[0],pair[1]]) as f64;
                        let (sin,cos) = (step*i as f64).sin_cos();
                        x += value*cos;
                        y += value*sin;
                    }
                    x.hypot(y) / (map.len() as f64 / 2.)
                };
                let selected = power(440.);
                if selected > 100. && selected > 10. * power(1200.) { n[3] += 1; }
            }
            Ok(gst::FlowSuccess::Ok)
        }).build());
        pipeline.add(&bin).unwrap();
        pad.link(&bin.static_pad("sink").unwrap()).unwrap();
        bin.sync_state_with_parent().unwrap();
    });
    pipeline.set_state(gst::State::Playing).unwrap();
    let mut tick = 0;
    send.send(offer).unwrap();
    let start = Instant::now();
    loop {
        if let Ok(error) = errors.try_recv() {
            let _ = pipeline.set_state(gst::State::Null);
            panic!("receiver error {error}");
        }
        if let Ok(InternalMessage::Answer { sdp }) = answers.try_recv() {
            let mut out = std::io::stdout().lock();
            write!(out, "ANSWER {}\n{}", sdp.len(), sdp).unwrap();
            out.flush().unwrap();
        }
        if start.elapsed().as_secs() > tick {
            tick += 1;
            eprintln!("t={tick} {:?}", *counts.lock());
        }
        if start.elapsed()
            >= Duration::from_secs(if std::env::var_os("LONG_TEST").is_some() {
                23
            } else {
                8
            })
        {
            break;
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    pipeline.set_state(gst::State::Null).unwrap();
    let [frames, green, audio, tone] = *counts.lock();
    assert!(frames > 15 && audio > 15 && green * 10 >= frames * 9 && tone * 10 >= audio * 9);
}
