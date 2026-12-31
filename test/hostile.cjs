/* hostile.cjs HOST:PORT: what an unpaired device on the network can do to the TV app. Run it with the app open and idle. */
const {connect} = require('node:tls')
const {execFileSync} = require('node:child_process')
const {mkdtempSync, readFileSync, rmSync} = require('node:fs')
const {once} = require('node:events')
const {tmpdir} = require('node:os')
const {join} = require('node:path')
const assert = require('node:assert/strict')

const [host, port] = process.argv[2].split(':')
const work = mkdtempSync(join(tmpdir(), 'bubo-'))
const wait = ms => new Promise(resolve => setTimeout(resolve, ms))
const frame = (type, body) => {
  const head = Buffer.alloc(5)
  head.writeUInt32BE(body.length + 1)
  head[4] = type
  return Buffer.concat([head, body])
}
const text = body => frame(0, Buffer.from(typeof body === 'string' ? body : JSON.stringify(body)))
const HELLO = {t:'hello', v:2, name:'Stranger'}

async function dial(options) {
  // This unpaired test client has no trusted TV identity yet.
  // nosemgrep: repo.javascript-unverified-tls
  const socket = connect({host, port, rejectUnauthorized:false, ...options})
  socket.heard = ''
  socket.on('error', () => {}).on('data', data => { socket.heard += data })
  await Promise.race([once(socket, 'secureConnect'), once(socket, 'close')])
  return socket
}
const alive = async options => {
  const socket = await dial(options)
  socket.write(text(HELLO))
  for (let i = 0; i < 30 && !socket.heard.includes('"hello"'); i++) await wait(100)
  socket.destroy()
  return socket.heard.includes('"hello"')
}

async function run() {
  execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256', '-nodes', '-days', '2', '-subj', '/CN=x',
    '-keyout', join(work, 'k'), '-out', join(work, 'c')], {stdio:'ignore'})
  const options = {key:readFileSync(join(work, 'k')), cert:readFileSync(join(work, 'c'))}
  const attacks = {
    'deeply nested message':[text('['.repeat(250000))],
    'brackets hidden in text':[text('{"a":"' + ']'.repeat(99) + '","b":' + '['.repeat(200000))],
    'huge size':[Buffer.from([0x7f, 255, 255, 255, 1])],
    'media before pairing':[text(HELLO), frame(1, Buffer.alloc(100))],
    'start without pairing':[text(HELLO), text({t:'start', spec:{live:true, video:{mime:'video/avc', width:1920, height:1080}}})],
    'confirm without a code':[text(HELLO), text({t:'confirm'})],
  }
  for (const [name, parts] of Object.entries(attacks)) {
    const socket = await dial(options)
    for (const part of parts) socket.write(part)
    await Promise.race([once(socket, 'close'), wait(3000)])
    assert.ok(socket.destroyed, name + ' must be disconnected')
    assert.ok(!socket.heard.includes('ready'), name)
    assert.ok(await alive(options), 'the TV survives: ' + name)
    console.log('ok', name)
  }
  const slow = await dial(options), began = Date.now()
  const drip = setInterval(() => slow.write(Buffer.from([0])), 2000)
  await once(slow, 'close')
  clearInterval(drip)
  assert.ok(Date.now() - began < 13000, 'a dripping connection must be closed')
  console.log('ok dripping connection closed after', Date.now() - began, 'ms')
}
run().then(() => console.log('passed'), error => { console.error(error); process.exitCode = 1 }).finally(() => { rmSync(work, {recursive:true, force:true}); process.exit() })
