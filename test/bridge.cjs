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
        if (!['state','tvs','fill','keyframe'].includes(value.t)) throw Error(JSON.stringify(value))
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
/** A cast for Nightglass is fetched over plain HTTP, so everything but the code and the secret path must be refused. */
async function nightglass(next) {
  const id = 'nightglass', spec = {video:{width:640,height:360},audio:{rate:48000,channels:2}}
  send('start',{tv:id,spec})
  assert.equal((await next('stopped')).reason,'unpaired')
  send('nightglass')
  const {code} = await next('nightglass')
  assert.match(code,/^\d{8}$/)
  send('nightglass')
  assert.equal((await next('nightglass')).code,code)
  send('list')
  let {tvs} = await next('tvs')
  if (!tvs.length) ({tvs} = await next('tvs'))
  assert.deepEqual(tvs,[{id,name:'Nightglass',paired:true,online:true}])
  send('start',{tv:id,spec:{video:{width:0}}})
  assert.equal((await next('stopped')).reason,'unsupported')
  send('start',{tv:id,spec})
  await next('ready')
  const key = Buffer.from('0000000167640029000000016805060000000165010203','hex').toString('base64')
  const picture = (i, k = !(i % 10)) => send('v',{k,p:1e6 + i * 1e5,d:k ? key : Buffer.from('0000014109','hex').toString('base64')})
  picture(0)
  assert.equal((await next('control')).action,'pause')
  await next('fill')
  send('pause')
  for (let i = 1; i < 6; i++) picture(i)
  await next('keyframe')
  for (let i = 6; i < 26; i++) picture(i)
  send('a',{k:true,p:1e6,d:'BwcH'})
  send('volume',{level:.5})
  send('volume',{level:7})
  for (let state; state?.volume !== .5; ) state = await next('state')
  const base = 'http://127.0.0.1:46984', ask = (path, guess = code) => fetch(base + path,{headers:{authorization:'Bearer ' + guess}})
  assert.equal((await ask('/status','00000000')).status,403)
  assert.equal((await fetch(base + '/status',{method:'POST'})).status,404)
  const path = await (await ask('/status')).text(), root = path.slice(0,-'live.m3u8'.length)
  const list = await (await ask(path)).text()
  assert.match(list,/#EXT-X-PRELOAD-HINT:TYPE=PART,URI="p\d+\.m4s"/)
  for (const wrong of ['/','/live.m3u8','/' + '0'.repeat(32) + '/live.m3u8']) assert.equal((await ask(wrong)).status,404,wrong)
  const coming = /HINT:TYPE=PART,URI="(p\d+\.m4s)"/.exec(list)[1]
  const waited = ask(root + coming)
  for (let i = 26; i < 31; i++) picture(i)
  assert.equal((await waited).status,200,'a part that is about to exist is waited for')
  assert.equal((await next('control')).action,'play')
  send('resume')
  assert.ok((await (await ask(root + 'h0.mp4')).arrayBuffer()).byteLength > 500)
  for (let state; state?.state !== 'playing'; ) state = await next('state')
  for (let i = 0; i < 10; i++) await ask('/status','1')
  assert.equal((await ask('/status')).status,403,'guessing locks the code')
  send('pair',{address:'127.0.0.1'})
  assert.equal((await next('failed')).reason,'busy')
  for (let action; action !== 'pause'; ) ({action} = await next('control'))
  send('stop')
  await next('stopped')
  await assert.rejects(fetch(base + path))
  send('forget',{id})
  let listing = await next('tvs')
  if (listing.tvs.length) listing = await next('tvs')
  assert.deepEqual(listing.tvs,[])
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
  await nightglass(next)
  await close()
  console.log('Bridge installation, pairing, dual TLS, reconnect, backpressure, removal and Nightglass passed')
}
test().catch(error=>{console.error(error);process.exitCode=1}).finally(()=>{
  child?.kill()
  tv.close()
  fs.rmSync(work,{force:true,recursive:true})
})
