const TYPES = ['avc3.42E028,mp4a.40.2', 'avc3.42E028,opus', 'vp9,opus']
  .map(pair => 'video/mp4;codecs=' + pair)
const MAX_PENDING = 4 * 1024 ** 2
let panel, cast

function playing() {
  const area = video => {
    const {width, height} = video.getBoundingClientRect()
    return width * height
  }
  return [...document.querySelectorAll('video')]
    .filter(video => !video.paused && video.readyState > 1)
    .sort((a, b) => area(b) - area(a))[0]
}

function show(text, ...actions) {
  panel?.remove()
  panel = document.createElement('div')
  panel.popover = 'manual'
  panel.style.cssText = 'position:fixed;inset:auto 0 16px 0;margin:auto;padding:0;border:0;background:none'
  const root = panel.attachShadow({mode:'closed'})
  const box = document.createElement('div')
  box.style.cssText = 'font:18px system-ui;color:#fff;background:#222;border-radius:12px;padding:16px;display:grid;gap:12px'
  box.append(text)
  for (const [label, run] of actions) {
    const button = document.createElement('button')
    button.textContent = label
    button.style.cssText = 'font:inherit;padding:12px'
    button.onclick = event => event.isTrusted && run()
    box.append(button)
  }
  root.append(box)
  document.documentElement.append(panel)
  panel.showPopover()
}

const hide = () => { panel?.remove(); panel = null }

function encode(buffer) {
  const bytes = new Uint8Array(buffer)
  let text = ''
  for (let i = 0; i < bytes.length; i += 32768) text += String.fromCharCode(...bytes.subarray(i, i + 32768))
  return btoa(text)
}

function start(video) {
  if (video.mediaKeys) return show('This video is protected and cannot be cast.', ['Close', hide])
  let stream
  try { stream = video.captureStream() } catch {
    return show('This site does not allow its video to be captured.', ['Close', hide])
  }
  const tracks = stream.getTracks()
  const mimeType = TYPES.find(type => MediaRecorder.isTypeSupported(type))
  if (!stream.getVideoTracks().length || !stream.getAudioTracks().length || !mimeType) {
    tracks.forEach(track => track.stop())
    return show('This video has no picture and sound to cast yet. Start it and try again.', ['Close', hide])
  }

  const port = chrome.runtime.connect({name:'cast'})
  const recorder = new MediaRecorder(stream, {mimeType, videoBitsPerSecond:6500000, videoKeyFrameIntervalDuration:500})
  const {width, height} = stream.getVideoTracks()[0].getSettings()
  const muted = video.muted
  const began = performance.now()
  const report = {mimeType, width, height, audio:stream.getAudioTracks().length, bytes:0, chunks:0}
  let pending = 0, reason, queue = Promise.resolve()

  const finish = why => {
    reason ??= why
    if (recorder.state !== 'inactive') recorder.stop()
  }
  const changed = () => finish('The video changed. Press Cast again.')
  const ended = () => finish('The video ended.')
  cast = {finish}

  recorder.ondataavailable = ({data}) => {
    if (!data.size) return
    report.firstMs ??= Math.round(performance.now() - began)
    report.bytes += data.size
    report.chunks++
    pending += data.size
    if (pending > MAX_PENDING) return finish('The TV connection is too slow.')
    queue = queue.then(async () => port.postMessage({chunk:encode(await data.arrayBuffer())})).catch(() => {})
  }
  recorder.onerror = changed
  recorder.onstop = async () => {
    video.removeEventListener('emptied', changed)
    video.removeEventListener('ended', ended)
    tracks.forEach(track => track.stop())
    video.muted = muted
    cast = null
    await queue
    try { port.postMessage({end:{...report, reason, ms:Math.round(performance.now() - began)}}) } catch {}
    show(reason, ['Close', hide])
  }
  port.onMessage.addListener(({sent, error}) => {
    if (error) finish(error)
    else pending -= sent
  })
  port.onDisconnect.addListener(() => finish('Casting stopped.'))
  video.addEventListener('emptied', changed)
  video.addEventListener('ended', ended)
  video.muted = true
  recorder.start(250)
  show('Casting to Test TV', ['Stop', () => finish('Casting stopped.')])
}

document.addEventListener('element-cast', event => {
  if (cast) return
  const video = event.target instanceof HTMLVideoElement ? event.target : playing()
  if (!video) return show('Start the video, then press Cast.', ['Close', hide])
  show('Cast this video', ['Test TV', () => start(video)], ['Cancel', hide])
})
addEventListener('pagehide', () => cast?.finish('Casting stopped.'))
