import { setImmediate } from 'node:timers/promises'
import { afterEach, expect, it, vi } from 'vitest'
import { capture } from '../lib/capture'

class Track {
  stop = vi.fn()
  controller!: ReadableStreamDefaultController
  readable = new ReadableStream({ start: controller => { this.controller = controller } })
  async push(frame: unknown) {
    this.controller.enqueue(frame)
    await setImmediate()
  }
}

class Frame {
  close = vi.fn()
  constructor(public source: unknown, public timing: { timestamp: number }) {}
}

class Encoder {
  state = 'configured'
  encodeQueueSize = 0
  configure = vi.fn()
  encode = vi.fn()
  close = vi.fn()
  flush = vi.fn(async () => {})
  constructor(public callbacks: { output: (chunk: unknown) => void; error: () => void }) {}
}

function picture(timestamp = 0, displayWidth = 3840, displayHeight = 2160) {
  return { timestamp, displayWidth, displayHeight, close: vi.fn() }
}

function audio(timestamp: number, planes: number[][]) {
  return {
    timestamp, numberOfChannels: planes.length, numberOfFrames: planes[0]!.length, sampleRate: 48000,
    copyTo: (out: Float32Array, { planeIndex }: { planeIndex: number }) => out.set(planes[planeIndex]!),
    close: vi.fn(),
  }
}

function fixture(hasPicture = true, hasAudio = true) {
  const video = new Track(), voice = new Track()
  const supported = vi.fn(async () => ({ supported: true }))
  const output = { send: vi.fn(), fail: vi.fn() }
  let pictures: Encoder, voices: Encoder
  vi.spyOn(performance, 'now').mockReturnValue(120)
  vi.stubGlobal('isSecureContext', true)
  vi.stubGlobal('MediaStreamTrackProcessor', class {
    constructor({ track }: { track: Track }) { return track }
  })
  vi.stubGlobal('VideoEncoder', class extends Encoder {
    static isConfigSupported = supported
    constructor(callbacks: Encoder['callbacks']) { super(callbacks); pictures = this }
  })
  vi.stubGlobal('AudioEncoder', class extends Encoder {
    constructor(callbacks: Encoder['callbacks']) { super(callbacks); voices = this }
  })
  vi.stubGlobal('VideoFrame', Frame)
  vi.stubGlobal('AudioData', class {
    close = vi.fn()
    constructor(init: object) { Object.assign(this, init) }
  })
  const stream = {
    getVideoTracks: () => hasPicture ? [video] : [],
    getAudioTracks: () => hasAudio ? [voice] : [],
    getTracks: () => [...stream.getVideoTracks(), ...stream.getAudioTracks()],
  }
  const element = { paused: false, videoWidth: 3840, videoHeight: 2160, captureStream: vi.fn(() => stream) }
  const start = (steady?: boolean) => capture.start(element as unknown as HTMLVideoElement, output, steady)
  return { element, video, voice, output, start, supported, get pictures() { return pictures }, get voices() { return voices } }
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

it('rejects insecure, protected, blocked and audio-only sources', async () => {
  const blocked = fixture(false)
  await expect(blocked.start()).rejects.toBe('blocked')
  expect(blocked.voice.stop).toHaveBeenCalledOnce()
  blocked.element.captureStream.mockImplementation(() => { throw Error('unavailable') })
  await expect(blocked.start()).rejects.toBe('blocked')
  Object.assign(blocked.element, { mediaKeys: {} })
  await expect(blocked.start()).rejects.toBe('protected')
  vi.stubGlobal('VideoEncoder', undefined)
  await expect(blocked.start()).rejects.toBe('encoder')
  vi.stubGlobal('isSecureContext', false)
  await expect(blocked.start()).rejects.toBe('insecure')
})

it('tries every candidate and releases both tracks when no encoder works', async () => {
  const f = fixture()
  f.supported.mockRejectedValueOnce(Error('hardware')).mockResolvedValue({ supported: false })
  await expect(f.start()).rejects.toBe('encoder')
  expect(f.supported).toHaveBeenCalledTimes(6)
  expect(f.video.stop).toHaveBeenCalledOnce()
  expect(f.voice.stop).toHaveBeenCalledOnce()
})

it('bounds dimensions, timestamps and bitrate and forces keys after resize or recovery', async () => {
  const f = fixture(true, false)
  const session = await f.start()
  const { pictures, video } = f
  expect(session.spec).toEqual({ video: { width: 1920, height: 1080 } })
  expect(pictures.configure).toHaveBeenCalledWith(expect.objectContaining({ bitrate: 8e6, avc: { format: 'annexb' } }))
  const first = picture()
  await video.push(first)
  expect(first.close).toHaveBeenCalledOnce()
  expect(session.now()).toBe(120000)
  expect(pictures.encode).toHaveBeenLastCalledWith(expect.any(Frame), { keyFrame: true })
  await video.push(picture())
  expect(session.now()).toBe(120001)
  expect(pictures.encode).toHaveBeenLastCalledWith(expect.any(Frame), { keyFrame: false })
  session.keyframe()
  await video.push(picture())
  expect(pictures.encode).toHaveBeenLastCalledWith(expect.any(Frame), { keyFrame: true })
  pictures.encodeQueueSize = 3
  await video.push(picture())
  expect(session.stats).toEqual({ captured: 4, skipped: 1, hardware: true })
  pictures.encodeQueueSize = 0
  await video.push(picture(1000, 481, 721))
  expect(pictures.configure).toHaveBeenLastCalledWith(expect.objectContaining({ width: 482, height: 722 }))
  expect(pictures.encode).toHaveBeenLastCalledWith(expect.any(Frame), { keyFrame: true })
  session.quality(false)
  expect(pictures.configure).toHaveBeenLastCalledWith(expect.objectContaining({ bitrate: 4800000 }))
  session.quality(true)
  expect(pictures.configure).toHaveBeenLastCalledWith(expect.objectContaining({ bitrate: 6000000 }))
  const chunk = { type: 'key', timestamp: 100, byteLength: 2, copyTo: (buf: Uint8Array) => buf.set([1, 2]) }
  pictures.callbacks.output(chunk)
  expect(f.output.send).toHaveBeenCalledWith('v', true, 100, new Uint8Array([1, 2]))
  session.stop()
  pictures.callbacks.output(chunk)
  expect(f.output.send).toHaveBeenCalledOnce()
  expect(pictures.close).toHaveBeenCalledOnce()
})

it('downmixes six channels, clips peaks and fills audio gaps with 20 ms silence', async () => {
  const f = fixture()
  const session = await f.start()
  const { voices, voice, video } = f
  const samples = audio(0, [[1], [-1], [0], [1], [1], [-1]])
  await voice.push(samples)
  expect(samples.close).toHaveBeenCalledOnce()
  expect(voices.configure).toHaveBeenCalledWith({ codec: 'opus', sampleRate: 48000, numberOfChannels: 2, bitrate: 160000 })
  const [mix] = voices.encode.mock.calls[0]!
  expect(mix.timestamp).toBe(240000)
  expect(mix.data).toEqual(new Float32Array([1, -1]))
  expect(mix.close).toHaveBeenCalledOnce()
  await voice.push(audio(1000, [[0.5]]))
  expect(voices.encode.mock.lastCall![0].data).toEqual(new Float32Array([0.5, 0.5]))
  await video.push(picture())
  vi.mocked(performance.now).mockReturnValue(1200)
  await video.push(picture(1000000))
  const [silence] = voices.encode.mock.lastCall!
  expect(silence.numberOfFrames).toBe(960)
  expect(silence.data).toEqual(new Float32Array(1920))
  session.hold(true)
  expect(voices.flush).toHaveBeenCalledTimes(2)
  const held = picture(1020000)
  await video.push(held)
  expect(held.close).toHaveBeenCalledOnce()
  expect(session.stats.captured).toBe(2)
  session.hold(false)
  await video.push(picture(1040000))
  expect(session.stats.captured).toBe(3)
  session.stop()
  session.stop()
  expect(voices.close).toHaveBeenCalledOnce()
})

it('reports encoder failure once and releases both streams', async () => {
  const f = fixture()
  await f.start()
  f.voices.callbacks.error()
  f.pictures.callbacks.error()
  await f.video.push(picture())
  expect(f.output.fail).toHaveBeenCalledExactlyOnceWith('encoder')
  expect(f.video.stop).toHaveBeenCalledOnce()
  expect(f.voice.stop).toHaveBeenCalledOnce()
})

it('stops cleanly when either source track fails or runs dry', async () => {
  const f = fixture()
  await f.start()
  f.video.controller.close()
  f.voice.controller.error(Error('lost audio'))
  await setImmediate()
  expect(f.output.fail).toHaveBeenCalledExactlyOnceWith('error')
})

it('reports a format error if a resized frame has no supported encoder', async () => {
  const f = fixture()
  await f.start()
  f.supported.mockResolvedValue({ supported: false })
  const frame = picture(0, 1440, 900)
  await f.video.push(frame)
  expect(frame.close).toHaveBeenCalledOnce()
  expect(f.output.fail).toHaveBeenCalledExactlyOnceWith('encoder')
})

it('keeps a steady picture through pauses and new sizes, and scales the sound', async () => {
  const f = fixture()
  const drawImage = vi.fn(), clearRect = vi.fn()
  vi.stubGlobal('OffscreenCanvas', class {
    getContext = () => ({ canvas: this, drawImage, clearRect })
  })
  const session = await f.start(true)
  const { pictures, video, voices, voice } = f
  session.fill()
  expect(pictures.encode).not.toHaveBeenCalled()
  await video.push(picture())
  expect(session.now()).toBe(120000)
  session.hold(true)
  vi.mocked(performance.now).mockReturnValue(320)
  session.fill()
  expect(pictures.encode).toHaveBeenLastCalledWith(expect.any(Frame), { keyFrame: true })
  expect(session.now()).toBe(320000)
  session.fill()
  expect(session.now()).toBe(320001)
  pictures.encodeQueueSize = 3
  session.fill()
  expect(pictures.encode).toHaveBeenCalledTimes(3)
  pictures.encodeQueueSize = 0
  session.hold(false)
  await video.push(picture(1000, 1000, 1000))
  expect(session.now()).toBe(320002)
  expect(drawImage).toHaveBeenCalledWith(expect.anything(), 420, 0, 1080, 1080)
  expect(pictures.configure).toHaveBeenCalledOnce()
  await voice.push(audio(0, [[1], [-.5]]))
  session.volume(.5)
  await voice.push(audio(1000, [[1], [-.5]]))
  expect(voices.encode.mock.calls.map(([mix]) => [...mix.data])).toEqual([[1, -.5], [.5, -.25]])
  session.stop()
  session.fill()
  expect(pictures.encode).toHaveBeenCalledTimes(4)
})
