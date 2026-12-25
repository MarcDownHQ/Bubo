globalThis.elementCastCapture = (() => {
  const CODECS = ['avc1.64002A', 'avc1.4D402A', 'avc1.42E02A']
  const LONGEST = 1920, SHORTEST = 1088, KEYFRAME_US = 2e6, QUEUE = 3
  const MOST_BITS = 8e6, LEAST_BITS = 1e6, SILENCE_US = 600e3, MOST_DELAY_US = 500e3

  // Picture timestamps have their own origin, so they are moved onto the arrival clock.
  // Sound is stamped with the page clock minus the output delay it still has to go through before it is heard.
  function aligner(sound) {
    let least = Infinity, first, last = -Infinity
    return us => {
      const now = performance.now() * 1000
      first ??= now
      if (now - first < 1e6) least = Math.min(least, now - us)
      const delay = sound && least > 0 && least < MOST_DELAY_US ? least : 0
      return last = Math.max(last + 1, Math.round(us + least + delay))
    }
  }

  const even = value => Math.max(2, Math.round(value / 2) * 2)

  function fit(width, height) {
    const scale = Math.min(1, LONGEST / Math.max(width, height), SHORTEST / Math.min(width, height))
    return [even(width * scale), even(height * scale)]
  }

  async function videoConfig(width, height, bitrate) {
    for (const hardwareAcceleration of ['prefer-hardware', 'no-preference']) for (const codec of CODECS) {
      const config = {codec, width, height, bitrate, framerate:30, latencyMode:'realtime', hardwareAcceleration, avc:{format:'annexb'}}
      if ((await VideoEncoder.isConfigSupported(config).catch(() => ({}))).supported) return config
    }
    throw 'encoder'
  }

  function stereo(data) {
    const channels = Math.min(data.numberOfChannels, 6), frames = data.numberOfFrames
    const planes = Array.from({length:channels}, (_, planeIndex) => {
      const plane = new Float32Array(frames)
      data.copyTo(plane, {planeIndex, format:'f32-planar'})
      return plane
    })
    const mixed = new Float32Array(frames * 2)
    for (let i = 0; i < frames; i++) {
      const middle = channels === 6 ? .7 * planes[2][i] : 0
      const back = channels >= 4 ? channels === 6 ? 4 : 2 : -1
      const left = planes[0][i] + middle + (back < 0 ? 0 : .7 * planes[back][i])
      const right = planes[channels > 1 ? 1 : 0][i] + middle + (back < 0 ? 0 : .7 * planes[back + 1][i])
      mixed[i] = Math.max(-1, Math.min(1, left))
      mixed[frames + i] = Math.max(-1, Math.min(1, right))
    }
    return mixed
  }

  const sound = (data, sampleRate, timestamp) =>
    new AudioData({format:'f32-planar', sampleRate, numberOfChannels:2, numberOfFrames:data.length / 2, timestamp, data})

  /** Encodes one element's own tracks. send(kind, key, us, bytes) gets each frame, fail(reason) at most one call. */
  async function start(video, {send, fail}) {
    if (!globalThis.VideoEncoder || !globalThis.MediaStreamTrackProcessor) throw isSecureContext ? 'encoder' : 'insecure'
    if (video.mediaKeys) throw 'protected'
    let stream
    try { stream = video.captureStream() } catch { throw 'blocked' }
    const [picture] = stream.getVideoTracks(), [voice] = stream.getAudioTracks()
    const drop = () => stream.getTracks().forEach(track => track.stop())
    if (!picture) {
      drop()
      throw 'blocked'
    }

    const {videoWidth, videoHeight} = video
    let config
    try { config = await videoConfig(...fit(videoWidth, videoHeight), MOST_BITS) } catch (reason) {
      drop()
      throw reason
    }
    const stats = {captured:0, skipped:0, hardware:config.hardwareAcceleration === 'prefer-hardware'}
    const alignPicture = aligner(), alignSound = aligner(true)
    let running = true, held = video.paused, wantKey = true, lastKey = -Infinity, videoTime = 0, soundTime = 0, encodedTime = 0, rate = 0, size = [videoWidth, videoHeight].join()
    const stop = () => {
      if (!running) return
      running = false
      drop()
      for (const encoder of [pictures, voices]) if (encoder && encoder.state !== 'closed') encoder.close()
    }
    const broken = reason => { if (running) { stop(); fail(reason) } }
    const output = kind => chunk => {
      if (!running) return
      const bytes = new Uint8Array(chunk.byteLength)
      chunk.copyTo(bytes)
      send(kind, chunk.type === 'key', chunk.timestamp, bytes)
    }
    const pictures = new VideoEncoder({output:output('v'), error:() => broken('encoder')})
    pictures.configure(config)
    const voices = voice && new AudioEncoder({output:output('a'), error:() => broken('encoder')})

    const each = async (track, use) => {
      const reader = new MediaStreamTrackProcessor({track}).readable.getReader()
      while (running) {
        const {value, done} = await reader.read()
        if (done) break
        try { if (running && !held) await use(value) } finally { value.close() }
      }
      reader.cancel().catch(() => {})
    }

    const speak = data => {
      if (rate !== data.sampleRate) {
        rate = data.sampleRate
        voices.configure({codec:'opus', sampleRate:rate, numberOfChannels:2, bitrate:160000})
      }
      // The encoder dates its output by counting samples, so it only notices a gap after a flush.
      if (Math.abs(data.timestamp - encodedTime) > 10000) {
        voices.flush().catch(() => {})
        encodedTime = data.timestamp
      }
      encodedTime += data.numberOfFrames * 1e6 / data.sampleRate
      voices.encode(data)
      data.close()
    }

    each(picture, async frame => {
      stats.captured++
      const timestamp = videoTime = alignPicture(frame.timestamp)
      const now = [frame.displayWidth, frame.displayHeight].join()
      if (now !== size) {
        size = now
        config = await videoConfig(...fit(frame.displayWidth, frame.displayHeight), config.bitrate)
        if (!running) return
        pictures.configure(config)
        wantKey = true
      }
      if (pictures.encodeQueueSize >= QUEUE) return void stats.skipped++
      const keyFrame = wantKey || timestamp - lastKey >= KEYFRAME_US
      if (keyFrame) lastKey = timestamp
      wantKey = false
      const moved = new VideoFrame(frame, {timestamp})
      pictures.encode(moved, {keyFrame})
      moved.close()
      while (voices && rate && soundTime && timestamp - soundTime > SILENCE_US) {
        const frames = Math.round(rate / 50)
        speak(sound(new Float32Array(frames * 2), rate, soundTime))
        soundTime += 20000
      }
    }).catch(reason => broken(typeof reason === 'string' ? reason : 'error'))

    if (voices) each(voice, data => {
      const timestamp = Math.max(soundTime, alignSound(data.timestamp))
      soundTime = timestamp + data.numberOfFrames * 1e6 / data.sampleRate
      speak(sound(stereo(data), data.sampleRate, timestamp))
    }).catch(() => broken('error'))

    const [width, height] = fit(videoWidth, videoHeight)
    return {
      spec:{video:{width, height}, ...voice && {audio:{rate:48000, channels:2}}},
      stats, stop,
      keyframe() { wantKey = true },
      hold(paused) {
        held = paused
        wantKey = true
        soundTime = 0
        if (paused && voices) voices.flush().catch(() => {})
      },
      now:() => videoTime,
      quality(better) {
        const bitrate = Math.round(Math.max(LEAST_BITS, Math.min(MOST_BITS, config.bitrate * (better ? 1.25 : .6))))
        if (!running || bitrate === config.bitrate) return
        config = {...config, bitrate}
        pictures.configure(config)
        wantKey = true
      }
    }
  }

  return {start}
})()
