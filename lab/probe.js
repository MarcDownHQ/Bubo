const main = document.querySelector('#main')
const other = document.querySelector('#other')
const sink = document.querySelector('#sink')
const params = new URLSearchParams(location.search)
const extension = !!globalThis.chrome?.runtime?.id
if (extension) document.querySelector('h2').textContent = 'MV3 content script'
const mode = params.get('case') || 'mp4'
const foreign = 'http://127.0.0.1:18762'
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
let stream, context, originalMute, peers = [], active = false

function log(data) {
  const entry = {mode, extension, ...data}
  document.querySelector('#output').textContent = JSON.stringify(entry, null, 2)
  return fetch('/result', {method:'POST', body:JSON.stringify(entry), keepalive:true})
}

async function prepare() {
  if (mode === 'webm') other.src = '/other.webm'
  if (mode === 'cors') main.crossOrigin = 'anonymous'
  if (['dash','hls','live'].includes(mode)) {
    const script = document.createElement('script')
    await new Promise((resolve,reject) => {
      script.onload = resolve
      script.onerror = () => reject(Error('Install the local test players first'))
      script.src = mode === 'dash' ? '/dash.js' : '/hls.js'
      document.head.append(script)
    })
    if (mode === 'dash') {
      dashjs.MediaPlayer().create().initialize(main, location.origin + '/demo.mpd', false)
    } else {
      const player = new Hls({enableWorker:false})
      player.loadSource(mode === 'hls' ? '/master.m3u8' : '/live.m3u8')
      player.attachMedia(main)
    }
  } else if (mode === 'blob') main.src = URL.createObjectURL(await (await fetch('/main.mp4')).blob())
  else if (mode === 'mse') {
    const source = new MediaSource()
    main.src = URL.createObjectURL(source)
    await new Promise(resolve => source.onsourceopen = resolve)
    const buffer = source.addSourceBuffer('video/mp4; codecs="avc1.640015,mp4a.40.2"')
    buffer.appendBuffer(await (await fetch('/fragmented.mp4')).arrayBuffer())
    await new Promise(resolve => buffer.onupdateend = resolve)
    source.endOfStream()
  } else main.src = ({
    hd: '/hd.mp4', cors: foreign + '/cors/main.mp4', denied: foreign + '/main.mp4',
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
  canvas.width = canvas.height = 16
  const ctx = canvas.getContext('2d', {willReadFrequently:true})
  const samples = []
  for (let i=0; i<5; i++) {
    await sleep(350)
    analyser.getFloatFrequencyData(bins)
    const level = hz => {
      const index = Math.round(hz * analyser.fftSize / context.sampleRate)
      return Math.round(Math.max(-150, ...bins.slice(index-2,index+3)))
    }
    ctx.drawImage(sink, 15,15,16,16,0,0,16,16)
    const pixels = ctx.getImageData(0,0,16,16).data
    const [r,g,b] = [0,1,2].map(channel => pixels.filter((_,i)=>i%4 === channel).sort()[128])
    samples.push([level(440),level(1200),r,g,b])
  }
  return samples
}

async function describe(peer, description) {
  await peer.setLocalDescription(description)
  if (peer.iceGatheringState !== 'complete') {
    await new Promise((resolve,reject) => {
      const timer = setTimeout(() => reject(Error('ICE gathering timeout')), 6000)
      peer.onicegatheringstatechange = () => {
        if (peer.iceGatheringState === 'complete') {
          clearTimeout(timer)
          resolve()
        }
      }
    })
  }
  return peer.localDescription
}

async function fcast() {
  const sender = new RTCPeerConnection({iceServers:[], bundlePolicy:'max-bundle'})
  peers.push(sender)
  for (const track of stream.getTracks()) {
    const transceiver = sender.addTransceiver(track, {direction:'sendonly', streams:[stream]})
    const codecs = RTCRtpSender.getCapabilities(track.kind).codecs
    transceiver.setCodecPreferences(codecs.filter(c => ['video/vp8','audio/opus'].includes(c.mimeType.toLowerCase())))
  }
  const offer = await describe(sender, await sender.createOffer())
  const names = /^a=candidate:[^\r\n]*\.local \d+ typ host[^\r\n]*\r\n/gm
  const mdns = (offer.sdp.match(names) || []).length
  await log({mdns,omit:params.has('omit')})
  if (!active) return
  const sdp = params.has('omit') ? offer.sdp.replace(names,'') : offer.sdp
  const response = await fetch('/fcast', {method:'POST',headers:{'Content-Type':'application/sdp','X-Long':params.has('background')?'1':'0'},body:sdp})
  if (!response.ok) throw Error('Receiver probe unavailable')
  await sender.setRemoteDescription({type:'answer',sdp:await response.text()})
  if (params.has('resolution')) {
    const video = sender.getSenders().find(s => s.track.kind === 'video')
    const settings = video.getParameters()
    settings.degradationPreference = 'maintain-resolution'
    settings.encodings[0].maxBitrate = 12000000
    settings.encodings[0].scaleResolutionDownBy = 1
    await video.setParameters(settings)
  }
  await sleep(params.has('background') ? 21000 : 6500)
  if (!active) return
  await log({fcast:sender.connectionState,stats:await stats()})
  stop()
}

async function loopback() {
  const sender = new RTCPeerConnection({iceServers:[]})
  const receiver = new RTCPeerConnection({iceServers:[]})
  peers.push(sender,receiver)
  const remote = new MediaStream()
  receiver.ontrack = event => remote.addTrack(event.track)
  for (const track of stream.getTracks())
    sender.addTransceiver(track, {direction:'sendonly', streams:[stream]})
  await receiver.setRemoteDescription(await describe(sender, await sender.createOffer()))
  await sender.setRemoteDescription(await describe(receiver, await receiver.createAnswer()))
  return remote
}

async function stats() {
  const result = []
  for (const peer of peers) {
    const report = await peer.getStats()
    for (const row of report.values()) {
      if (!['inbound-rtp','outbound-rtp'].includes(row.type)) continue
      const {type,kind,framesEncoded,framesDecoded,frameWidth,frameHeight,framesPerSecond,
        qualityLimitationReason,encoderImplementation,powerEfficientEncoder,totalAudioEnergy,packetsReceived} = row
      result.push({type,kind,framesEncoded,framesDecoded,frameWidth,frameHeight,framesPerSecond,
        qualityLimitationReason,encoderImplementation,powerEfficientEncoder,totalAudioEnergy,packetsReceived,
        codec:report.get(row.codecId)?.mimeType})
    }
  }
  return result
}

async function changeSource() {
  const initial = stream.getTracks()
  const events = []
  stream.onaddtrack = e => events.push('added ' + e.track.kind)
  stream.onremovetrack = e => events.push('removed ' + e.track.kind)
  main.src = '/main.webm'
  await main.play()
  await sleep(900)
  if (active) await log({events, prior:initial.map(t=>t.readyState),
    current:stream.getTracks().map(t=>[t.kind,t.readyState,initial.includes(t)])})
  initial.forEach(t=>t.stop())
}

async function run(rtc) {
  if (active) return
  active = true
  document.querySelectorAll('#capture,#rtc').forEach(button => button.disabled = true)
  originalMute = main.muted
  context = new AudioContext()
  await Promise.all([context.resume(), main.play(), params.has('background') ? null : other.play()])
  if (!active) return
  if (main.mediaKeys) throw Error('Protected media')
  const capture = main.captureStream || main.mozCaptureStream
  if (!capture) throw Error('Element capture unavailable')
  stream = capture.call(main)
  const tracks = stream.getTracks().map(t=>[t.kind,t.readyState,t.muted])
  const {width,height,frameRate} = stream.getVideoTracks()[0]?.getSettings() || {}
  await log({rtc,tracks,width,height,frameRate})
  if (!active) return
  if (stream.getAudioTracks().length !== 1 || stream.getVideoTracks().length !== 1)
    throw Error('Expected one audio and one video track')
  main.muted = true
  if (mode === 'change') return changeSource()
  if (rtc && params.has('fcast')) return fcast()
  const input = rtc ? await loopback() : stream
  if (!active) return
  const samples = await Promise.race([inspect(input),sleep(9000).then(()=>{throw Error('No decoded media')})])
  if (!active) return
  await log({rtc,samples,stats:await stats(),otherTime:other.currentTime,localMuted:main.muted})
  stop()
}

function fail(error) {
  log({error:error.name, message:error.message})
  stop()
}
for (const button of document.querySelectorAll('#capture,#rtc')) {
  button.onclick = async event => {
    if (!event.isTrusted || active) return
    try {
      await run(button.id === 'rtc')
    } catch (error) {
      if (active) fail(error)
    } finally {
      if (active) stop()
      document.querySelectorAll('#capture,#rtc').forEach(b=>b.disabled = false)
    }
  }
}
document.querySelector('#stop').onclick = stop
document.addEventListener('visibilitychange', () => {
  if (active) log({visibility:document.visibilityState, time:main.currentTime, paused:main.paused})
})
window.addEventListener('pagehide',stop)
prepare().catch(fail)
