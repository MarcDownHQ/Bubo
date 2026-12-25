// node live.cjs BROWSER ADDRESS CODE_FILE SECONDS [QUERY]: casts from a real browser to a real TV app and reports what the TV says.
const fs = require('node:fs')
const {site, launch, pair, panel, pick, stop, clean} = require('./harness.cjs')
const [,, executablePath, address, codeFile, seconds, query = ''] = process.argv

async function run() {
  const server = await site(), {context, id} = await launch(executablePath)
  try {
    const popup = await pair(context, id, address, false, async () => {
      console.log('waiting for the code in', codeFile)
      for (let i = 0; i < 300 && !fs.existsSync(codeFile); i++) await new Promise(resolve => setTimeout(resolve, 200))
      return fs.readFileSync(codeFile, 'utf8').trim()
    })
    console.log('code sent')
    await popup.getByText('is ready').waitFor({timeout:60000})
    await popup.close()
    const page = await context.newPage()
    await page.goto(`http://127.0.0.1:${server.address().port}/?${query}`)
    await page.click('#play')
    await page.waitForFunction(() => main.currentTime > .3)
    await page.click('#cast')
    await pick(page)
    const seen = []
    for (let i = 0; i < seconds * 2; i++) {
      await page.waitForTimeout(500)
      const {state} = await panel(page).catch(() => ({}))
      if (state?.t) seen.push(state)
      if (i % 6 === 0) console.log(JSON.stringify(state))
    }
    const late = seen.filter(({state}) => state === 'playing').map(({late}) => late).sort((a, b) => a - b)
    console.log(JSON.stringify({median:late[late.length >> 1], worst:late.at(-1), last:seen.at(-1)}))
    await stop(page)
    await page.waitForTimeout(500)
  } finally {
    await context.close()
    server.close()
  }
}
run().catch(error => { console.error(error); process.exitCode = 1 }).finally(() => { clean(); setTimeout(() => process.exit(), 500) })
