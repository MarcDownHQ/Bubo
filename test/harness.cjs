const {chromium} = require('playwright-core')
const {createServer} = require('node:http')
const {once} = require('node:events')
const fs = require('node:fs')
const {tmpdir} = require('node:os')
const {join} = require('node:path')

const helper = join(__dirname, '../dist/bubo-bridge')
const work = fs.mkdtempSync(join(tmpdir(), 'element-cast-'))
const requests = []

async function site() {
  const server = createServer((request, response) => {
    requests.push(request.headers['user-agent'] ?? '')
    const name = new URL(request.url, 'http://x').pathname
    if (name === '/') return response.setHeader('content-type', 'text/html').setHeader('set-cookie', 'session=cookie-secret').end(fs.readFileSync(join(__dirname, 'page.html')))
    const file = join(__dirname, 'media', name.slice(1))
    if (!/^\/[a-z]+\.mp4$/.test(name) || !fs.existsSync(file)) return response.writeHead(404).end()
    const size = fs.statSync(file).size, [, from = 0, to = size - 1] = /bytes=(\d+)-(\d+)?/.exec(request.headers.range ?? '') ?? []
    response.writeHead(206, {'content-type':'video/mp4', 'accept-ranges':'bytes', 'content-length':to - from + 1, 'content-range':`bytes ${from}-${to}/${size}`})
    fs.createReadStream(file, {start:+from, end:+to}).pipe(response)
  }).listen(0, '127.0.0.1')
  await once(server, 'listening')
  return server
}

function prepare(profile) {
  const extension = join(work, 'extension')
  fs.cpSync(join(__dirname, '../extension/.output/chrome-mv3'), extension, {recursive:true})
  const manifest = JSON.parse(fs.readFileSync(join(extension, 'manifest.json')))
  manifest.host_permissions.push(...manifest.optional_host_permissions)
  delete manifest.optional_host_permissions
  fs.writeFileSync(join(extension, 'manifest.json'), JSON.stringify(manifest))
  const wrapper = join(work, 'helper.sh')
  fs.writeFileSync(wrapper, `#!/bin/sh\nELEMENT_CAST_HOME='${join(work, 'home')}' exec '${helper}' "$@"\n`, {mode:0o755})
  const id = require('node:crypto').createHash('sha256').update(Buffer.from(manifest.key, 'base64')).digest('hex')
    .slice(0, 32).replace(/./g, c => String.fromCharCode(97 + parseInt(c, 16)))
  if (id !== 'lnbekcaficdfkghlnghbbboehooncfgl') throw Error('Bubo extension ID changed')
  for (const folder of [profile, join(work, 'config/BraveSoftware/Brave-Browser')]) {
    const hosts = join(folder, 'NativeMessagingHosts')
    fs.mkdirSync(hosts, {recursive:true})
    fs.writeFileSync(join(hosts, 'dev.marcdown.bubo.bridge.json'), JSON.stringify({name:'dev.marcdown.bubo.bridge', description:'test',
      path:wrapper, type:'stdio', allowed_origins:[`chrome-extension://${id}/`]}))
  }
  return {extension, id}
}

/** Reads what the extension knows from its own world, which the page cannot reach. */
async function report(page) {
  const session = await page.context().newCDPSession(page)
  const worlds = []
  session.on('Runtime.executionContextCreated', ({context}) => worlds.push(context))
  await session.send('Runtime.enable')
  const world = worlds.find(({name}) => name === 'Bubo')
  const {result} = await session.send('Runtime.evaluate', {expression:'globalThis.elementCastState', contextId:world.id})
  await session.detach()
  return JSON.parse(result.value ?? '{}')
}
const panel = page => page.evaluate(() => {
  const node = document.querySelector('element-cast-panel')
  const {x, y, width, height} = node.getBoundingClientRect()
  return {x:x + width / 2, right:x + width - 50, y, height}
})
const tap = async (page, where, top) => {
  await page.waitForSelector('element-cast-panel')
  await page.waitForTimeout(700)
  const box = await panel(page)
  await page.mouse.click(box[where], box.y + top)
}
const pick = page => tap(page, 'x', 80)
const stop = async page => {
  if ((await panel(page)).height < 60) await tap(page, 'x', 20)
  await tap(page, 'right', 45)
}

/** A browser with the extension and helper installed, sharing nothing with the user's own profile. */
async function launch(executablePath) {
  const profile = join(work, 'profile'), {extension, id} = prepare(profile)
  const context = await chromium.launchPersistentContext(profile, {executablePath, headless:true, viewport:{width:900, height:700},
    env:{...process.env, XDG_CONFIG_HOME:join(work, 'config')},
    args:[`--disable-extensions-except=${extension}`, `--load-extension=${extension}`, '--mute-audio']})
  return {context, id}
}

async function pair(context, id, address, wrongFirst, code) {
  const popup = await context.newPage()
  popup.on('pageerror', error => console.log('popup', error.message))
  await popup.goto(`chrome-extension://${id}/popup.html`)
  await popup.click('summary')
  await popup.fill('#address', address)
  await popup.click('#manual button')
  await popup.waitForSelector('#code', {state:'visible'})
  if (wrongFirst) {
    await popup.fill('#code', '000')
    await popup.click('#code-form button')
    await popup.getByText('not the code').waitFor()
  }
  await popup.fill('#code', await code())
  await popup.click('#code-form button')
  return popup
}

const clean = () => fs.rmSync(work, {recursive:true, force:true})

module.exports = {work, requests, site, launch, pair, report, pick, stop, clean}
