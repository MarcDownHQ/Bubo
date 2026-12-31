// node nightglass.cjs BROWSER [SECONDS]: casts from a real browser the way Nightglass fetches it. SECONDS keeps a cast open for a real TV instead.
const assert = require('node:assert/strict')
const {spawnSync, spawn} = require('node:child_process')
const {once} = require('node:events')
const {join} = require('node:path')
const {work, site, launch, report, pick, stop, clean} = require('./harness.cjs')

const executablePath = process.argv[2] || '/usr/bin/chromium', hold = Number(process.argv[3] ?? 0)
const base = 'http://127.0.0.1:46984'

async function record(url, name, seconds) {
  const file = join(work, name + '.mkv')
  const child = spawn('ffmpeg', ['-v', 'error', '-y', '-i', url, '-t', String(seconds), '-c', 'copy', file], {stdio:['ignore', 'inherit', 'pipe']})
  let text = ''
  child.stderr.on('data', data => text += data)
  await once(child, 'exit')
  return {file, text}
}

function times(file, stream) {
  const {stdout} = spawnSync('ffprobe', ['-v', 'error', '-select_streams', stream, '-show_entries', 'packet=pts_time', '-of', 'csv=p=0', file], {encoding:'utf8'})
  return stdout.trim().split('\n').map(parseFloat)
}
const gap = list => Math.max(...list.slice(1).map((at, i) => at - list[i]))

async function test() {
  const server = await site(), {context, id} = await launch(executablePath)
  try {
    const popup = await context.newPage()
    await popup.goto(`chrome-extension://${id}/popup.html`)
    await popup.getByText('Use Nightglass on a TV').click()
    await popup.locator('#nightglass strong').first().waitFor()
    const setup = await popup.locator('#nightglass strong').allInnerTexts()
    const code = setup[1].replace(' ', '')
    console.log(setup)
    if (process.env.SHOTS) await popup.screenshot({path:join(process.env.SHOTS, 'nightglass.png'), fullPage:true})
    await popup.close()

    const page = await context.newPage()
    page.on('pageerror', error => console.log('page', error.message))
    await page.goto(`http://127.0.0.1:${server.address().port}/?${process.env.QUERY ?? 'video=sync'}`)
    await page.click('#play')
    await page.waitForFunction(() => main.currentTime > .3)
    await page.click('#cast')
    await pick(page)
    await page.waitForFunction(() => main.muted && main.paused)
    await page.waitForTimeout(2500)
    assert.equal((await report(page)).state, 'waiting')

    const ask = guess => fetch(base + '/status', {headers:{authorization:'Bearer ' + guess}})
    assert.equal((await ask('00000000')).status, 403)
    const path = await (await ask(code)).text()
    assert.match(path, /^\/[0-9a-f]{32}\/live\.m3u8$/)
    assert.equal((await fetch(base + '/live.m3u8')).status, 404)
    const text = await (await fetch(base + path)).text()
    assert.ok(text.includes('#EXT-X-START:TIME-OFFSET=-2.5') && !text.includes('HOLD-BACK'), text)

    if (hold) {
      for (let i = 0; i < hold / 5; i++) {
        await page.waitForTimeout(5000)
        console.log(new Date().toTimeString().slice(0, 8), JSON.stringify(await report(page).catch(() => ({}))), await page.evaluate(() => [main.paused, main.currentTime]))
      }
      return await stop(page)
    }

    const watching = record(base + path, 'cast', 12)
    await page.waitForFunction(() => !main.paused)
    await page.waitForTimeout(4000)
    await page.evaluate(() => main.pause())
    await page.waitForTimeout(3000)
    await page.evaluate(() => main.play())
    const {file, text:complaints} = await watching
    assert.equal(complaints, '')
    const pictures = times(file, 'v'), sounds = times(file, 'a')
    console.log('pictures', pictures.length, 'longest gap', gap(pictures), 'sounds', sounds.length, 'longest gap', gap(sounds))
    assert.ok(gap(pictures) < .4, 'a pause keeps sending pictures')
    assert.ok(gap(sounds) < .03, 'sound never has a hole')
    assert.equal(String(spawnSync('ffmpeg', ['-v', 'error', '-i', file, '-fps_mode', 'vfr', '-f', 'null', '-']).stderr), '')
    await page.waitForFunction(() => main.paused, undefined, {timeout:15000})
    console.log('held again once nobody watched')
    await stop(page)
    await page.waitForFunction(() => !main.muted)
    await page.waitForTimeout(500)
    await assert.rejects(fetch(base + path), 'nothing is offered after a cast')
    console.log('all passed', executablePath)
  } finally {
    await context.close()
    server.close()
  }
}
test().catch(error => { console.error(error); process.exitCode = 1 }).finally(() => { clean(); setTimeout(() => process.exit(), 500) })
