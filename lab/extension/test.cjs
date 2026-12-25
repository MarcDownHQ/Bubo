const {chromium} = require('playwright-core')
const {createServer} = require('node:net')
const {execFileSync, spawnSync} = require('node:child_process')
const {mkdtempSync, rmSync, writeFileSync} = require('node:fs')
const {tmpdir} = require('node:os')
const {join} = require('node:path')
const assert = require('node:assert/strict')

const browser = process.argv[2] || '/usr/bin/chromium'
const work = mkdtempSync(join(tmpdir(), 'element-cast-'))
const received = []
const tv = createServer(socket => {
  const chunks = []
  received.push(new Promise(resolve => socket.on('end', () => resolve(Buffer.concat(chunks)))))
  socket.on('data', chunk => chunks.push(chunk)).on('end', () => socket.end())
})

const panel = page => page.evaluate(() => {
  const {x, y, width} = document.documentElement.lastElementChild.getBoundingClientRect()
  return [x + width / 2, y + 65]
})

async function cast(context, query, button, hold) {
  const page = await context.newPage()
  await page.goto('http://127.0.0.1:18761/?' + query)
  await page.locator('google-cast-launcher').waitFor({timeout:10000})
  await page.click('#play')
  await page.waitForFunction(() => main.currentTime > .2)
  await page.click(button)
  await page.mouse.click(...await panel(page))
  await page.waitForTimeout(hold)
  const during = await page.evaluate(() => main.muted)
  if (during) await page.mouse.click(...await panel(page))
  await page.waitForTimeout(500)
  const after = await page.evaluate(() => [main.muted, main.paused])
  await page.close()
  return {during, after}
}

function inspect(name, data) {
  const file = join(work, name + '.mp4')
  writeFileSync(file, data)
  const decoded = spawnSync('ffmpeg', ['-v', 'error', '-i', file, '-f', 'null', '-'])
  assert.equal(String(decoded.stderr), '', name + ' must decode cleanly')
  const level = hz => Number(/mean_volume: (\S+)/.exec(spawnSync('ffmpeg', ['-i', file, '-map', '0:a', '-af',
    `bandpass=f=${hz}:width_type=h:w=20,volumedetect`, '-f', 'null', '-']).stderr)[1])
  const pixel = execFileSync('ffmpeg', ['-v', 'error', '-sseof', '-1', '-i', file, '-frames:v', '1',
    '-vf', 'crop=iw/8:ih/8:iw/16:ih/16,scale=1:1', '-pix_fmt', 'rgb24', '-f', 'rawvideo', '-'])
  const result = {bytes:data.length, selected:level(440), other:level(1200), pixel:[...pixel]}
  console.log(name, JSON.stringify(result))
  assert.ok(result.selected > result.other + 25, name + ' must carry only the selected sound')
  assert.ok(pixel[1] > 180 && pixel[0] < 70 && pixel[2] < 70, name + ' must show the selected picture')
}

async function test() {
  await new Promise(resolve => tv.listen(18764, '127.0.0.1', resolve))
  const context = await chromium.launchPersistentContext(join(work, 'profile'), {executablePath:browser, headless:true,
    args:[`--disable-extensions-except=${__dirname}`, `--load-extension=${__dirname}`, '--mute-audio']})
  try {
    console.log(context.browser()?.version() ?? browser)
    for (const [name, query, button, hold] of [
      ['cast-button', '', 'google-cast-launcher', 4000],
      ['remote-playback', '', '#remote', 4000],
      ['quality-change', 'steps', 'google-cast-launcher', 7500]
    ]) {
      const count = received.length
      const state = await cast(context, query, button, hold)
      assert.deepEqual(state, {during:true, after:[false, false]}, name)
      assert.equal(received.length, count + 1, name)
      inspect(name, await received[count])
    }
    const count = received.length
    assert.equal((await cast(context, 'denied', 'google-cast-launcher', 1000)).during, false)
    assert.equal(received.length, count, 'blocked media must send nothing')
    console.log('denied ok')
  } finally {
    await context.close()
    tv.close()
  }
}
test().catch(error => { console.error(error); process.exitCode = 1 }).finally(() => rmSync(work, {recursive:true}))
