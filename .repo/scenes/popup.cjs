const {join} = require('node:path')
const {chromium} = require(join(process.cwd(), 'test/node_modules/playwright-core'))
const {launch, clean} = require(join(process.cwd(), 'test/harness.cjs'))

async function run() {
  const {context, id} = await launch(chromium.executablePath())
  try {
    const page = await context.newPage()
    await page.setViewportSize({width: 360, height: 540})
    await page.goto(`chrome-extension://${id}/popup.html`)
    await page.getByRole('button', {name: 'Settings'}).click()
    await page.getByText('Show Cast on videos').waitFor()
    if (process.argv[2]) await page.screenshot({path: process.argv[2], animations: 'disabled'})
  } finally {
    await context.close()
    clean()
  }
}

run().catch(error => {
  console.error(error)
  process.exitCode = 1
})
