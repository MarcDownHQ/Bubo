const {chromium} = require('playwright-core')
const assert = require('node:assert/strict')

async function test() {
  const browser = await chromium.launch({executablePath:process.argv[2],headless:true})
  try {
    const page = await browser.newPage()
    await page.goto('https://mdn.github.io/learning-area/html/multimedia-and-embedding/video-and-audio-content/simple-video.html')
    const result = await page.evaluate(async () => {
      const video = document.querySelector('video')
      video.loop = true
      await video.play()
      const stream = video.captureStream()
      video.muted = true
      const tracks = stream.getTracks().map(t => [t.kind,t.readyState])
      const ctx = new AudioContext()
      const analyser = ctx.createAnalyser()
      if (stream.getAudioTracks().length) ctx.createMediaStreamSource(stream).connect(analyser)
      const sink = document.createElement('video')
      sink.muted = true
      sink.srcObject = stream
      await sink.play()
      const data = new Float32Array(analyser.fftSize)
      let peak = 0
      for (let i=0;i<20;i++) {
        await new Promise(resolve => setTimeout(resolve,100))
        analyser.getFloatTimeDomainData(data)
        peak = Math.max(peak,...data.map(Math.abs))
      }
      stream.getTracks().forEach(t => t.stop())
      video.pause()
      await ctx.close()
      return {tracks,peak,frames:sink.getVideoPlaybackQuality().totalVideoFrames}
    })
    console.log(JSON.stringify(result))
    assert.ok(result.peak > .001 && result.frames > 5)
  } finally { await browser.close() }
}
test().catch(error=>{console.error(error);process.exitCode=1})
