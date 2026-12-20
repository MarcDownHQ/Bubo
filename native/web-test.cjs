const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')

async function test() {
  const b = await chromium.launch({executablePath:'/usr/bin/brave',headless:true})
  try {
    console.log(b.version())
    const page = await b.newPage()
    await page.goto('http://127.0.0.1:18761/?hd')
    console.log(await page.locator('pre').textContent())
    await page.click('button')
    await page.waitForFunction(()=>document.querySelector('pre').innerText.includes('finished'))
    const report = JSON.parse(await page.locator('pre').textContent())
    console.log(report)
    assert.ok(!report.error && report.count > 1)
  } finally { await b.close() }
}
test().catch(error=>{console.error(error);process.exitCode=1})
