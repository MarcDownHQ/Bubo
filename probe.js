const main = document.querySelector('#main')
const other = document.querySelector('#other')
const sink = document.querySelector('#sink')
const params = new URLSearchParams(location.search)
const mode = params.get('case') || 'mp4'
const foreign = 'http://127.0.0.1:18762'
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
let stream, context, originalMute, peers = [], active = false

function log(data) {
  const entry = {mode, ...data}
  document.querySelector('#output').textContent = JSON.stringify(entry, null, 2)
  return fetch('/result', {method:'POST', body:JSON.stringify(entry), keepalive:true})
}

async function prepare() {
  if (mode === 'cors') main.crossOrigin = 'anonymous'
  if (mode === 'blob') main.src = URL.createObjectURL(await (await fetch('/main.mp4')).blob())
  else if (mode === 'mse') {
    const source = new MediaSource()
    main.src = URL.createObjectURL(source)
    await new Promise(resolve => source.onsourceopen = resolve)
    const buffer = source.addSourceBuffer('video/mp4; codecs="avc1.640015,mp4a.40.2"')
    buffer.appendBuffer(await (await fetch('/fragmented.mp4')).arrayBuffer())
    await new Promise(resolve => buffer.onupdateend = resolve)
    source.endOfStream()
  } else main.src = ({
    cors: foreign + '/cors/main.mp4', denied: foreign + '/main.mp4',
    private: '/private/main.mp4', webm:'/main.webm'
  })[mode] || '/main.mp4'
  await log({ready:true, ua:navigator.userAgent, capture:typeof main.captureStream, moz:typeof main.mozCaptureStream})
}

function stop() {
  active = false
  peers.forEach(peer => peer.close())
  peers = []
  stream?.getTracks().forEach(track => track.stop())
  context?.close()
  context = null
  sink.srcObject = null
  other.pause()
  if (originalMute !== undefined) main.muted = originalMute
  document.querySelectorAll('button').forEach(button => button.disabled = false)
}

async function inspect(input) {
  const analyser = context.createAnalyser()
  analyser.fftSize = 4096
  analyser.smoothingTimeConstant = 0
  context.createMediaStreamSource(input).connect(analyser)
  sink.srcObject = input
  await sink.play()
  const bins = new Float32Array(analyser.frequencyBinCount)
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 1
  const ctx = canvas.getContext('2d', {willReadFrequently:true})
  const samples = []
  for (let i=0; i<5; i++) {
    await sleep(350)
    analyser.getFloatFrequencyData(bins)
    const level = hz => {
      const index = Math.round(hz * analyser.fftSize / context.sampleRate)
      return Math.round(Math.max(-150, ...bins.slice(index-2,index+3)))
    }
    ctx.drawImage(sink, 15,15,1,1,0,0,1,1)
    const [r,g,b] = ctx.getImageData(0,0,1,1).data
    samples.push([level(440),level(1200),r,g,b])
  }
  return samples
}

async function run(rtc) {
  if (active) return
  active = true
  document.querySelectorAll('#capture,#rtc').forEach(button => button.disabled = true)
  originalMute = main.muted
  context = new AudioContext()
  await Promise.all([context.resume(), main.play(), other.play()])
  if (main.mediaKeys) throw Error('Protected media')
  const capture = main.captureStream || main.mozCaptureStream
  if (!capture) throw Error('Element capture unavailable')
  stream = capture.call(main)
  const tracks = stream.getTracks().map(t=>[t.kind,t.readyState,t.muted])
  await log({rtc,tracks})
  if (stream.getAudioTracks().length !== 1 || stream.getVideoTracks().length !== 1)
    throw Error('Expected one audio and one video track')
  main.muted = true
  const samples = await inspect(stream)
  await log({rtc,samples,otherTime:other.currentTime,localMuted:main.muted})
  stop()
}

function fail(error) {
  log({error:error.name, message:error.message})
  stop()
}
document.querySelector('#capture').onclick = () => run(false).catch(fail)
document.querySelector('#stop').onclick = stop
prepare().catch(fail)
