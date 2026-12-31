const {once} = require('node:events')
const {execFileSync, spawnSync} = require('node:child_process')
const fs = require('node:fs')
const {join} = require('node:path')
const assert = require('node:assert/strict')
const {FakeTV, ogg} = require('./tv.cjs')
const {work, requests, site, launch, pair, report, pick, stop, clean} = require('./harness.cjs')

const executablePath = process.argv[2] || '/usr/bin/chromium'
function decode(cast, name) {
  const video = join(work, name + '.h264'), audio = join(work, name + '.ogg')
  const pictures = cast.samples.filter(({type}) => type === 1), sounds = cast.samples.filter(({type}) => type === 2)
  fs.writeFileSync(video, Buffer.concat(pictures.map(({data}) => data)))
  fs.writeFileSync(audio, ogg(sounds.map(({data}) => data)))
  return {video, audio, pictures, sounds}
}

function inspect(name, cast) {
  const {video, audio, pictures, sounds} = decode(cast, name)
  const run = spawnSync('ffmpeg', ['-v', 'error', '-i', video, '-f', 'null', '-'])
  assert.equal(String(run.stderr), '', name + ' must decode cleanly')
  const level = hz => Number(/mean_volume: (\S+)/.exec(spawnSync('ffmpeg', ['-i', audio, '-af', `bandpass=f=${hz}:width_type=h:w=20,volumedetect`, '-f', 'null', '-']).stderr)[1])
  const pixel = execFileSync('ffmpeg', ['-v', 'error', '-i', video, '-frames:v', '1', '-vf', 'crop=iw/8:ih/8:iw/16:ih/16,scale=1:1', '-pix_fmt', 'rgb24', '-f', 'rawvideo', '-'])
  const size = String(execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'stream=width,height', '-of', 'csv=p=0', video])).trim().split('\n')[0]
  const span = (pictures.at(-1).pts - pictures[0].pts) / 1e6
  const result = {size, fps:+((pictures.length - 1) / span).toFixed(1), mbps:+(pictures.reduce((sum, {data}) => sum + data.length, 0) * 8e-6 / span).toFixed(1),
    sounds:sounds.length, selected:level(440), other:level(1200), pixel:[...pixel]}
  console.log(name, JSON.stringify(result))
  assert.ok(result.selected > result.other + 25, 'only the selected sound')
  assert.ok(pixel[1] > 180 && pixel[0] < 70 && pixel[2] < 70, 'only the selected picture')
  return result
}

function skew(cast) {
  const {video, audio, pictures, sounds} = decode(cast, 'sync')
  const light = execFileSync('ffmpeg', ['-v', 'error', '-i', video, '-vf', 'scale=1:1', '-fps_mode', 'passthrough', '-pix_fmt', 'gray', '-f', 'rawvideo', '-'])
  const wave = new Int16Array(new Uint8Array(execFileSync('ffmpeg', ['-v', 'error', '-i', audio, '-ac', '1', '-ar', '48000', '-f', 's16le', '-'], {maxBuffer:1 << 28})).buffer)
  assert.equal(light.length, pictures.length)
  const flashes = pictures.filter((_, i) => i && light[i] > 128 && light[i - 1] <= 128).map(({pts}) => pts)
  const beeps = []
  for (let i = 0, quiet = 0; i < wave.length; i++) {
    if (Math.abs(wave[i]) > 3000) {
      if (quiet > 24000) beeps.push(sounds[Math.min(sounds.length - 1, Math.floor(i / 960))].pts + i % 960 / .048)
      quiet = 0
    } else quiet++
  }
  const gaps = flashes.map(flash => beeps.map(beep => (beep - flash) / 1000).sort((a, b) => Math.abs(a) - Math.abs(b))[0]).filter(gap => Math.abs(gap) < 400).sort((a, b) => a - b)
  assert.ok(gaps.length >= 3, 'enough flashes with a beep')
  return Math.round(gaps[gaps.length >> 1])
}

async function test() {
  const server = await site(), foreign = await site(), tv = new FakeTV(work)
  const address = `127.0.0.1:${await tv.listen()}`, origin = `http://127.0.0.1:${server.address().port}`
  const {context, id} = await launch(executablePath)
  try {
    const popup = await pair(context, id, address, true, () => tv.code)
    await popup.getByText('Test TV is ready').waitFor()
    if (process.env.SHOTS) await popup.screenshot({path:join(process.env.SHOTS, 'popup.png')})
    await popup.close()
    console.log('paired')

    const page = await context.newPage()
    page.on('pageerror', error => console.log('page', error.message))
    const open = async query => {
      await page.goto(`${origin}/?${query}`)
      await page.click('#play')
      await page.waitForFunction(() => main.currentTime > .3)
    }
    const start = async button => {
      const next = once(tv, 'cast')
      await page.click(button)
      if (process.env.SHOTS) { await page.waitForTimeout(600); await page.screenshot({path:join(process.env.SHOTS, 'picker.png')}) }
      await pick(page)
      return (await Promise.race([next, page.waitForTimeout(8000).then(() => { throw Error('no cast') })]))[0]
    }

    for (const trick of ['transparent', 'covered']) {
      await open('')
      assert.equal(await page.evaluate(() => available), true)
      await page.evaluate(trick => {
        const cover = document.createElement('div')
        cover.popover = 'manual'
        cover.style.cssText = 'inset:0;width:100vw;height:100vh;border:0;pointer-events:none;background:white'
        document.body.append(cover)
        new MutationObserver(() => {
          const host = document.querySelector('element-cast-panel')
          if (!host) return
          if (trick === 'transparent') return host.style.setProperty('opacity', '.01', 'important')
          cover.hidePopover()
          cover.showPopover()
        }).observe(document.documentElement, {childList:true})
      }, trick)
      await page.click('#cast')
      await pick(page)
      await page.waitForTimeout(500)
      assert.equal(tv.casts.length, 0, `a click on a ${trick} panel must do nothing`)
    }
    await open('')
    let cast = await start('#cast')
    await page.waitForTimeout(6000)
    if (process.env.SHOTS) await page.screenshot({path:join(process.env.SHOTS, 'casting.png')})
    assert.deepEqual(await page.evaluate(() => [main.muted, other.muted, log]), [true, false, ['AbortError']])
    console.log('sender', JSON.stringify(await report(page)))
    cast.say({t:'control', action:'toggle'})
    await page.waitForFunction(() => main.paused)
    await page.waitForTimeout(500)
    const frozen = cast.samples.length
    await page.waitForTimeout(500)
    assert.equal(cast.samples.length, frozen, 'a paused video sends nothing')
    cast.say({t:'control', action:'play'})
    await page.waitForFunction(() => !main.paused)
    await page.waitForTimeout(1000)
    const before = Math.max(...cast.samples.slice(0, frozen).map(({pts}) => pts))
    const resumed = cast.samples.slice(frozen)
    const stale = resumed.filter(({pts}) => pts < before + 5e5).map(({type, pts}) => [type, pts - before])
    assert.deepEqual(stale, [], 'nothing may be dated inside the pause')
    assert.ok(resumed.some(({type}) => type === 2), 'sound comes back after a pause')
    cast.say({t:'control', action:'seek', by:10})
    await page.waitForTimeout(1200)
    await stop(page)
    await page.waitForFunction(() => !main.muted)
    await page.waitForTimeout(300)
    assert.ok(cast.stopped)
    assert.deepEqual(cast.messages.map(({t}) => t).filter(t => t !== 'volume'), ['pause', 'resume', 'stop'])
    const seen = inspect('site-button', {samples:cast.samples.slice(0, frozen)})
    assert.equal(seen.size, '1920,1080')
    assert.ok(seen.fps > 27, '1080p30')
    assert.ok(!/secret|http|127\.0/.test(JSON.stringify([cast.spec, cast.messages])), 'nothing about the site may reach the TV')

    await open('video=sync')
    cast = await start('#remote')
    await page.waitForTimeout(6000)
    await stop(page)
    const offset = skew(cast)
    console.log('sound after picture, ms', offset)
    assert.ok(Math.abs(offset) < 80, 'lip sync')

    await open('video=sync')
    const toolbar = await context.newPage()
    await page.bringToFront()
    await toolbar.goto(`chrome-extension://${id}/popup.html`)
    const attached = once(tv, 'attached')
    await toolbar.click('#cast')
    const [direct] = await Promise.race([attached, page.waitForTimeout(8000).then(() => { throw Error('toolbar cast failed') })])
    await page.waitForFunction(() => main.muted)
    await stop(page)
    await page.waitForFunction(() => !main.muted)
    await page.waitForTimeout(300)
    assert.ok(direct.stopped, 'toolbar starts a cast to the saved TV without a second picker')

    const count = tv.casts.length
    await open('denied=' + foreign.address().port)
    await page.click('#cast')
    await pick(page)
    await page.waitForTimeout(1200)
    assert.equal(tv.casts.length, count, 'blocked media must send nothing')
    assert.equal(await page.evaluate(() => main.muted), false)
    assert.ok(requests.every(agent => /Mozilla/.test(agent)), 'only the browser may contact the site')
    console.log('all passed', executablePath)
  } finally {
    await context.close()
    for (const each of [server, foreign, tv]) each.close()
  }
}
test().catch(error => { console.error(error); process.exitCode = 1 }).finally(() => { clean(); setTimeout(() => process.exit(), 500) })
