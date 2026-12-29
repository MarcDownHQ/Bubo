use anyhow::{Context, Result, ensure};
use base64::{Engine, engine::general_purpose::STANDARD};
use serde_json::Value;

pub fn supported(spec: &Value) -> bool {
    let video = &spec["video"];
    let audio = &spec["audio"];
    spec["live"] == true
        && video["mime"] == "video/avc"
        && ["width", "height"]
            .iter()
            .all(|field| matches!(video[*field].as_u64(), Some(1..=16384)))
        && (audio.is_null() || audio_config(audio).is_some())
}

fn audio_config(audio: &Value) -> Option<(&'static [u8], Vec<u8>)> {
    let channels = audio["channels"].as_u64()?;
    if !matches!(channels, 1 | 2) || audio["rate"] != 48000 {
        return None;
    }
    match audio["mime"].as_str()? {
        "audio/opus" => {
            let mut private = b"OpusHead".to_vec();
            private.extend([1, channels as u8, 0, 0]);
            private.extend(48000_u32.to_le_bytes());
            private.extend([0; 3]);
            Some((b"A_OPUS", private))
        }
        "audio/mp4a-latm" => {
            let private = STANDARD.decode(audio["csd"][0].as_str()?).ok()?;
            (2..=64)
                .contains(&private.len())
                .then_some((b"A_AAC", private))
        }
        _ => None,
    }
}

fn prefix(dst: &mut Vec<u8>, tag: u32, length: usize) {
    dst.extend(&tag.to_be_bytes()[tag.leading_zeros() as usize / 8..]);
    let size = length as u64;
    let width = (64 - (size + 1).leading_zeros()).div_ceil(7);
    let encoded = size | (1 << (7 * width));
    dst.extend(&encoded.to_be_bytes()[8 - width as usize..]);
}

fn element(tag: u32, data: &[u8]) -> Vec<u8> {
    let mut dst = Vec::with_capacity(data.len() + 12);
    prefix(&mut dst, tag, data.len());
    dst.extend(data);
    dst
}

fn uint(tag: u32, value: u64) -> Vec<u8> {
    element(
        tag,
        &value.to_be_bytes()[(value.leading_zeros() as usize / 8).min(7)..],
    )
}

fn track(number: u64, codec: &[u8], private: &[u8], params: Vec<u8>) -> Vec<u8> {
    element(
        0xae,
        &[
            uint(0xd7, number),
            uint(0x73c5, number),
            uint(0x83, number),
            element(0x86, codec),
            element(0x63a2, private),
            params,
        ]
        .concat(),
    )
}

fn avc_config(nals: &[&[u8]]) -> Result<Vec<u8>> {
    let sps = nals
        .iter()
        .find(|nal| nal[0] & 31 == 7)
        .context("missing SPS")?;
    let pps = nals
        .iter()
        .find(|nal| nal[0] & 31 == 8)
        .context("missing PPS")?;
    ensure!(sps.len() >= 4, "truncated SPS");
    let mut config = vec![1, sps[1], sps[2], sps[3], 0xff, 0xe1];
    config.extend(u16::try_from(sps.len())?.to_be_bytes());
    config.extend_from_slice(sps);
    config.push(1);
    config.extend(u16::try_from(pps.len())?.to_be_bytes());
    config.extend_from_slice(pps);
    Ok(config)
}

fn header(spec: &Value, nals: &[&[u8]]) -> Result<Vec<u8>> {
    let ebml = element(
        0x1a45dfa3,
        &[
            element(0x4282, b"matroska"),
            uint(0x4287, 4),
            uint(0x4285, 2),
        ]
        .concat(),
    );
    let segment = [0x18, 0x53, 0x80, 0x67, 1, 255, 255, 255, 255, 255, 255, 255];
    let info = element(
        0x1549a966,
        &[
            uint(0x2ad7b1, 1_000_000),
            element(0x4d80, b"Bubo"),
            element(0x5741, b"Bubo"),
        ]
        .concat(),
    );
    let video = &spec["video"];
    let mut tracks = track(
        1,
        b"V_MPEG4/ISO/AVC",
        &avc_config(nals)?,
        element(
            0xe0,
            &[
                uint(0xb0, video["width"].as_u64().context("missing width")?),
                uint(0xba, video["height"].as_u64().context("missing height")?),
            ]
            .concat(),
        ),
    );
    let audio = &spec["audio"];
    if !audio.is_null() {
        let (codec, private) = audio_config(audio).context("invalid audio")?;
        tracks.extend(track(
            2,
            codec,
            &private,
            element(
                0xe1,
                &[
                    element(0xb5, &48000_f64.to_be_bytes()),
                    uint(0x9f, audio["channels"].as_u64().unwrap()),
                ]
                .concat(),
            ),
        ));
    }
    Ok([ebml, segment.to_vec(), info, element(0x1654ae6b, &tracks)].concat())
}

fn annex_b(data: &[u8]) -> Result<Vec<&[u8]>> {
    let mut nals = Vec::new();
    let mut start = None;
    let mut zeros = 0;
    let mut count = 0;
    for (i, &byte) in data.iter().enumerate() {
        if byte == 0 {
            zeros += 1;
            continue;
        }
        if byte == 1 && zeros >= 2 {
            count += 1;
            ensure!(count <= 1024, "too many Annex B units");
            let end = i - zeros.min(3);
            if let Some(from) = start
                && from < end
            {
                nals.push(&data[from..end]);
            }
            start = Some(i + 1);
        }
        zeros = 0;
    }
    if let Some(from) = start
        && from < data.len()
    {
        nals.push(&data[from..]);
    }
    ensure!(!nals.is_empty(), "invalid Annex B sample");
    Ok(nals)
}

pub(super) fn sample(
    spec: &Value,
    kind: u8,
    key: bool,
    pts: u64,
    data: &[u8],
) -> Result<(Option<Vec<u8>>, Vec<u8>)> {
    let nals = if kind == 1 {
        Some(annex_b(data)?)
    } else {
        None
    };
    let init = if let Some(ref nals) = nals
        && key
    {
        Some(header(spec, nals)?)
    } else {
        None
    };
    let size = nals.as_ref().map_or(data.len(), |units| {
        units.iter().map(|unit| 4 + unit.len()).sum()
    });
    let mut cluster = uint(0xe7, pts / 1000);
    prefix(&mut cluster, 0xa3, 4 + size);
    cluster.extend([0x80 | kind, 0, 0, if key || kind == 2 { 0x80 } else { 0 }]);
    let mut out = Vec::with_capacity(12 + cluster.len() + size);
    prefix(&mut out, 0x1f43b675, cluster.len() + size);
    out.extend(cluster);
    if let Some(nals) = nals {
        for nal in nals {
            out.extend((nal.len() as u32).to_be_bytes());
            out.extend_from_slice(nal);
        }
    } else {
        out.extend_from_slice(data);
    }
    Ok((init, out))
}
