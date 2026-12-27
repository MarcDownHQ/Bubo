const assert = require('node:assert/strict')
const {execFile, execFileSync} = require('node:child_process')
const {X509Certificate} = require('node:crypto')
const {mkdtempSync, readFileSync, rmSync} = require('node:fs')
const {once} = require('node:events')
const {createServer} = require('node:tls')
const {tmpdir} = require('node:os')
const {join, resolve} = require('node:path')
const {promisify} = require('node:util')
const {FakeTV} = require('../../test/tv.cjs')

const binary = resolve(process.argv[2])
const run = promisify(execFile)

async function test() {
  const cwd = mkdtempSync(join(tmpdir(), 'bubo-tls-'))
  const tv = new FakeTV(cwd)
  try {
    execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256',
      '-nodes', '-days', '1', '-subj', '/CN=Blood', '-keyout', 'sender.key', '-out', 'sender.crt'], {cwd, stdio:'ignore'})
    const sender = new X509Certificate(readFileSync(join(cwd, 'sender.crt')))
    const id = sender.fingerprint256.replaceAll(':', '').toLowerCase()
    const port = await tv.listen()
    const pin = tv.fingerprint.toString('hex')
    function probe(pin, target = port) {
      const body = Buffer.from(JSON.stringify({port:target, pin}))
      const header = Buffer.alloc(4)
      header.writeUInt32LE(body.length)
      const pending = run(binary, [], {cwd, encoding:'buffer', timeout:6000})
      pending.child.stdin.write(header)
      pending.child.stdin.write(body)
      return pending
    }
    let sessions = 0
    tv.server.on('secureConnection', socket => {
      sessions++
      assert.equal(socket.getProtocol(), 'TLSv1.3')
      assert.deepEqual(socket.getPeerCertificate().raw, sender.raw)
    })
    for (const paired of [false, true]) {
      if (paired) tv.paired.add(id)
      const {stdout} = await probe(pin)
      assert.equal(stdout.readUInt32LE(), stdout.length - 4)
      assert.deepEqual(JSON.parse(stdout.subarray(4)), {t:'hello', v:1, name:'Test TV', paired})
      console.log('TLS 1.3, client certificate and hello OK, paired =', paired)
    }
    const wrong = Buffer.from(tv.fingerprint)
    wrong[31] ^= 1
    const rejected = error => error.code === 1 && !error.stdout.length
    await assert.rejects(probe(wrong.toString('hex')), rejected)
    assert.equal(sessions, 2)
    console.log('Wrong TV pin rejected')

    const legacy = createServer({
      key:readFileSync(join(cwd, 'tv.key')), cert:readFileSync(join(cwd, 'tv.crt')),
      maxVersion:'TLSv1.2', requestCert:true, rejectUnauthorized:false
    }, socket => { sessions++; socket.end() })
    try {
      legacy.listen(0, '127.0.0.1')
      await once(legacy, 'listening')
      await assert.rejects(probe(pin, legacy.address().port), rejected)
      assert.equal(sessions, 2)
      console.log('TLS 1.2 rejected')
    } finally {
      legacy.close()
    }
  } finally {
    tv.close()
    rmSync(cwd, {force:true, recursive:true})
  }
}

test().catch(error => { console.error(error); process.exitCode = 1 })
