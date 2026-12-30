const assert = require('node:assert/strict')
const {spawn, spawnSync, execFileSync} = require('node:child_process')
const {X509Certificate} = require('node:crypto')
const {once} = require('node:events')
const fs = require('node:fs')
const {tmpdir} = require('node:os')
const {join, resolve} = require('node:path')
const {FakeTV} = require('./tv.cjs')

const binary = resolve(process.argv[2] ?? join(__dirname, '../dist/bubo-bridge'))
const origin = 'chrome-extension://lnbekcaficdfkghlnghbbboehooncfgl/'
const work = fs.mkdtempSync(join(tmpdir(), 'bubo-bridge-'))
const config = join(work, 'config')
const env = {...process.env, BUBO_HOME:join(work,'home'), XDG_CONFIG_HOME:config}
const tv = new FakeTV(work)
let child

function launch() {
  child = spawn(binary, [origin], {env, stdio:['pipe','pipe','inherit']})
  const proc = child
  let data = Buffer.alloc(0)
  async function* messages() {
    for await (const chunk of proc.stdout) {
      data = Buffer.concat([data, chunk])
      while (data.length >= 4 && data.length >= data.readUInt32LE() + 4) {
        const n = data.readUInt32LE() + 4
        yield JSON.parse(data.subarray(4,n))
        data = data.subarray(n)
      }
    }
  }
  const stream = messages()
  return async function next(kind) {
    const timeout = setTimeout(() => { console.error('timed out waiting for', kind); proc.kill() }, 10000)
    try {
      for (;;) {
        const {value, done} = await stream.next()
        if (done) throw Error('helper closed waiting for ' + kind)
        if (value.t === kind) return value
        if (!['state','tvs'].includes(value.t)) throw Error(JSON.stringify(value))
      }
    } finally { clearTimeout(timeout) }
  }
}
function send(t,fields={}) {
  const b = Buffer.from(JSON.stringify({t,...fields})), header = Buffer.alloc(4)
  header.writeUInt32LE(b.length)
  child.stdin.write(Buffer.concat([header,b]))
}
async function close() {
  const exited = once(child, 'exit')
  child.stdin.end()
  assert.equal((await exited)[0],0)
}
async function test() {
  assert.equal(execFileSync(binary, ['version'], {env, encoding:'utf8'}).trim(), '2.0.0')
  for (const arg of ['install', 'unknown']) {
    const invalid = spawnSync(binary, [arg], {env, encoding:'utf8'})
    assert.equal(invalid.status, 1)
    assert.match(invalid.stderr, arg === 'install' ? /Storage/ : /usage:/)
  }
  fs.mkdirSync(join(config,'chromium'), {recursive:true})
  const hosts = join(config, 'chromium/NativeMessagingHosts')
  const host = 'dev.marcdown.bubo.bridge'
  const manifest = join(hosts, host + '.json')
  execFileSync(binary, ['install'], {env})
  assert.deepEqual(fs.readdirSync(hosts), [host + '.json'])
  const installed = JSON.parse(fs.readFileSync(manifest))
  assert.equal(installed.name, host)
  assert.deepEqual(installed.allowed_origins, [origin])
  execFileSync(binary, ['uninstall'], {env})
  assert.ok(!fs.existsSync(manifest))
  execFileSync(binary, [origin], {env:{...env, BUBO_HOME:undefined}, input:''})
  const identity = new X509Certificate(fs.readFileSync(join(config, 'bubo', 'identity.pem')))
  assert.equal(identity.subject, 'CN=bubo')
  const address = '127.0.0.1:' + await tv.listen()
  let next = launch()
  await next('hello')
  const custom = new X509Certificate(fs.readFileSync(join(env.BUBO_HOME, 'identity.pem')))
  assert.notEqual(custom.fingerprint256, identity.fingerprint256)
  for (const invalid of ['203.0.113.1', '[::1', '[2001:db8::1]:443', '::ffff:203.0.113.1', 'fe80::1%missing', '2001:db8::1%lo', '']) {
    send('pair',{address:invalid})
    assert.equal((await next('failed')).reason,'address',invalid)
  }
  send('pair',{address:'[::1]:1'})
  assert.equal((await next('failed')).reason,'unreachable')
  tv.rejectAt = 'pair'
  send('pair',{address})
  assert.equal((await next('failed')).reason,'busy')
  tv.rejectAt = null
  async function pairing() {
    const revealed = once(tv, 'code')
    send('pair',{address})
    await next('code')
    const [digits] = await revealed
    return digits
  }
  await pairing()
  await close()
  next = launch()
  await next('hello')
  tv.holdConfirm = true
  send('code',{code:await pairing()})
  await next('confirm')
  send('cancel')
  assert.equal((await next('failed')).reason,'cancelled')
  tv.holdConfirm = false
  tv.rejectAt = 'confirm'
  send('code',{code:await pairing()})
  await next('confirm')
  assert.equal((await next('failed')).reason,'denied')
  tv.rejectAt = null
  await pairing()
  send('code',{code:'wrong'})
  assert.equal((await next('code')).again,true)
  send('code',{code:tv.code})
  await next('confirm')
  const {id} = await next('paired')
  assert.equal(id,tv.fingerprint.toString('hex').slice(0,16))
  await close()
  next = launch()
  await next('hello')
  send('list')
  assert.equal((await next('tvs')).tvs[0].id,id)
  const spec = {video:{width:1280,height:720,url:'secret'},audio:{rate:48000,channels:2},cookie:'secret'}
  send('start',{tv:id,spec:{video:{width:0}}})
  assert.equal((await next('stopped')).reason,'unsupported')
  tv.capabilities.audio = []
  send('start',{tv:id,spec})
  assert.equal((await next('stopped')).reason,'unsupported')
  assert.equal(tv.casts.length,0)
  tv.capabilities.audio = ['audio/opus']
  send('start',{tv:id,spec})
  await next('ready')
  const cast = tv.casts[0]
  assert.ok(cast.media && cast.control !== cast.media)
  assert.ok(!JSON.stringify(cast.spec).includes('secret'))
  const sample = {p:123456,k:true,d:Buffer.from('video').toString('base64')}
  send('v',{...sample,k:false})
  send('v',sample)
  send('a',{...sample,p:123457})
  for (let i = 0; i < 40 && (await next('state')).position !== 123457; i++);
  assert.deepEqual(cast.samples.map(s=>[s.type,s.pts,s.data.toString()]),[[1,123456,'video'],[2,123457,'video']])
  send('volume',{level:1.5})
  send('volume',{level:0.25})
  send('forget',{id:'0000000000000000'})
  assert.equal((await next('tvs')).tvs[0].id,id)
  await Promise.race([once(tv,'ping'), new Promise((_,reject) => setTimeout(() => reject(Error('missing heartbeat')),5000).unref())])
  assert.deepEqual(cast.messages.map(m => [m.t,m.level]),[['volume',0.25]])
  cast.media.destroy()
  await next('keyframe')
  const resumed = tv.casts[1]
  assert.notEqual(cast.session,resumed.session)
  resumed.media.pause()
  const big = Buffer.alloc(400000).toString('base64')
  for(let i=0;i<48;i++)send('v',{...sample,d:big,p:i*40000})
  send('pause')
  await next('slow')
  send('stop')
  await next('stopped')
  assert.deepEqual(resumed.messages.map(m=>m.t),['pause','stop'])
  resumed.media.resume()
  const store = join(work,'home','tvs.json')
  const peers = fs.readFileSync(store)
  const impostor = new FakeTV(work)
  try {
    const changed = JSON.parse(peers)
    changed[tv.fingerprint.toString('hex')].address = '127.0.0.1:' + await impostor.listen()
    fs.writeFileSync(store,JSON.stringify(changed))
    send('start',{tv:id,spec})
    assert.equal((await next('stopped')).reason,'identity')
    assert.equal(impostor.casts.length,0)
  } finally {
    fs.writeFileSync(store,peers)
    impostor.close()
  }
  send('start',{tv:id,spec})
  await next('ready')
  await close()
  next = launch()
  await next('hello')
  send('forget',{id})
  let listing = await next('tvs')
  if (listing.tvs.length) listing = await next('tvs')
  assert.deepEqual(listing.tvs,[])
  send('start',{tv:id,spec})
  assert.equal((await next('stopped')).reason,'unpaired')
  await close()
  console.log('Bridge installation, pairing, dual TLS, reconnect, backpressure and removal passed')
}
test().catch(error=>{console.error(error);process.exitCode=1}).finally(()=>{
  child?.kill()
  tv.close()
  fs.rmSync(work,{force:true,recursive:true})
})
