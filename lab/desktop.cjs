const {chromium, firefox} = require('playwright-core')
const assert = require('node:assert/strict')
const url = 'http://127.0.0.1:18761/'

async function test(browser, mode) {
  const page = await browser.newPage()
  page.setDefaultTimeout(15500)
  try {
    page.on('pageerror', e => console.error(e.message))
    await page.goto(url + '?' + mode)
    await page.locator('#output').filter({hasText:/"ready"/}).waitFor()
    if (mode === 'case=change') {
      await page.click('#capture')
      await page.locator('#output').filter({hasText:/"prior"/}).waitFor()
      console.log(await page.locator('#output').textContent())
      return
    }
    await page.click('#rtc')
    if (mode === 'case=controls') {
      await page.waitForFunction(()=>document.querySelector('#sink').readyState >= 2)
      const state = await page.evaluate(async () => {
        const video = document.querySelector('#main')
        video.pause()
        video.currentTime = 6
        await new Promise(resolve=>video.onseeked = resolve)
        const paused = video.paused
        const time = video.currentTime
        await video.play()
        return {paused,time,playing:!video.paused}
      })
      assert.ok(state.paused && state.playing && Math.abs(state.time-6)<0.2)
      await page.click('#stop')
      assert.equal(await page.evaluate(()=>!main.muted && !main.paused && !sink.srcObject &&
        stream.getTracks().every(t=>t.readyState==='ended') && peers.length===0),true)
      console.log('Pause, seek, resume, stop and local mute restoration passed')
      return
    }
    await page.locator('#output').filter({hasText:/"samples"|"error"|"fcast"/}).waitFor()
    const result = JSON.parse(await page.locator('#output').textContent())
    console.log(JSON.stringify(result))
    if (mode === 'case=denied') {
      if (result.error) return assert.equal(result.error, 'SecurityError')
      assert.equal(result.samples.length,5)
      return assert.ok(result.samples.every(([tone,other,r,g,b])=>tone < -110 && other < -110 && Math.max(r,g,b)<10))
    }
    if (mode.includes('fcast')) return assert.equal(result.fcast,'connected')
    assert.ok(result.localMuted && result.otherTime > 1)
    assert.ok(result.stats.some(s=>s.framesDecoded > 10))
    assert.ok(result.samples.filter(([tone,other])=>tone > -60 && other < tone-30).length >= 3)
    assert.ok(result.samples.filter(([,,r,g,b])=>g>160 && r<100 && b<100).length >= 3)
  } finally {
    await page.close()
  }
}

async function main() {
  const [name, executablePath, ...modes] = process.argv.slice(2)
  const engine = name === 'firefox' ? firefox : chromium
  const browser = await engine.launch({executablePath, headless: true})
  console.log(name, browser.version())
  try {
    for (const mode of modes) {
      try { await test(browser,mode) }
      catch (e) { console.error(mode,e.message); process.exitCode = 1 }
    }
  } finally { await browser.close() }
}
main().catch(e=>{ console.error(e); process.exitCode=1 })
