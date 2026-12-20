const {chromium, firefox} = require('playwright-core')
const assert = require('node:assert/strict')
const url = 'http://127.0.0.1:18761/'

async function test(browser, mode) {
  const page = await browser.newPage()
  page.setDefaultTimeout(15500)
  try {
    await page.goto(url + '?' + mode)
    await page.waitForFunction(() => document.querySelector('#output').textContent.includes('"ready"'))
    await page.click('#rtc')
    await page.waitForFunction(() => /"samples"|"error"|"fcast"/.test(document.querySelector('#output').textContent))
    const result = JSON.parse(await page.locator('#output').textContent())
    console.log(JSON.stringify(result))
    if (mode === 'case=denied') return assert.equal(result.error, 'SecurityError')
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
