const {createServer} = require('node:tls')
const {createHash, randomBytes} = require('node:crypto')
const {execFileSync} = require('node:child_process')
const {join} = require('node:path')
const {readFileSync} = require('node:fs')
const {once, EventEmitter} = require('node:events')

const digest = (...parts) => parts.reduce((hash, part) => hash.update(part), createHash('sha256')).digest()

/** A TV that speaks the real protocol and records what it receives. */
class FakeTV extends EventEmitter {
  constructor(folder) {
    super()
    const key = join(folder, 'tv.key'), cert = join(folder, 'tv.crt')
    execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256', '-nodes', '-days', '2',
      '-subj', '/CN=tv', '-keyout', key, '-out', cert], {stdio:'ignore'})
    const pem = readFileSync(cert)
    this.fingerprint = digest(Buffer.from(String(pem).replace(/-----[^-]+-----|\s/g, ''), 'base64'))
    this.paired = new Set()
    this.casts = []
    this.capabilities = {video:['video/avc'], audio:['audio/opus','audio/mp4a-latm']}
    // The loopback fixture pairs self-signed clients by fingerprint.
    // nosemgrep: repo.javascript-unverified-tls
    this.server = createServer({key:readFileSync(key), cert:pem, requestCert:true, rejectUnauthorized:false, minVersion:'TLSv1.3'}, socket => this.serve(socket))
  }

  async listen() {
    this.server.listen(0, '127.0.0.1')
    await once(this.server, 'listening')
    return this.server.address().port
  }

  serve(socket) {
    const peer = digest(socket.getPeerCertificate(true).raw), id = peer.toString('hex')
    let buffer = Buffer.alloc(0), commit, nonce, cast, ticker, media = false
    const say = body => {
      const text = Buffer.from(JSON.stringify(body)), head = Buffer.alloc(5)
      head.writeUInt32BE(text.length + 1)
      socket.write(Buffer.concat([head, text]))
    }
    const handle = (type, body) => {
      if (type && !media) throw Error('media on control channel')
      if (type) return cast.samples.push({type, key:body[0] === 1, pts:Number(body.readBigInt64BE(1)), at:performance.now(), data:Buffer.from(body.subarray(9))})
      const next = JSON.parse(body)
      if (cast && next.t !== 'ping') cast.messages.push(next)
      if (next.t === 'hello') {
        if (next.media) {
          cast = this.casts.find(c => c.session === next.media && c.id === id && !c.media && !c.closed)
          if (!cast || !this.paired.has(id)) return socket.destroy()
          media = true
          cast.media = socket
          this.emit('attached', cast)
        }
        say({t:'hello', v:next.v, name:'Test TV', paired:this.paired.has(id),
          capabilities:this.paired.has(id) && !media ? this.capabilities : undefined})
      }
      if (media && !['hello', 'ping'].includes(next.t)) throw Error('control on media channel')
      if (this.holdConfirm && next.t === 'confirm') return
      if (this.rejectAt === next.t) return say({t:'stopped',reason:next.t === 'pair' ? 'busy' : 'denied'})
      if (next.t === 'ping' && !media) this.emit('ping')
      if (next.t === 'pair') {
        commit = next.commit
        say({t:'nonce', nonce:(nonce = randomBytes(32)).toString('base64')})
      }
      if (next.t === 'reveal') {
        const theirs = Buffer.from(next.nonce, 'base64')
        if (digest(theirs).toString('base64') !== commit) throw Error('commitment')
        this.code = String(digest('bubo pairing 1', peer, this.fingerprint, theirs, nonce).readUInt32BE() % 1e6).padStart(6, '0')
        this.emit('code', this.code)
      }
      if (next.t === 'confirm') { this.paired.add(id); say({t:'paired'}) }
      if (next.t === 'start') {
        if (!this.paired.has(id)) return socket.destroy()
        cast = {spec:next.spec, samples:[], messages:[], say, id, control:socket, session:randomBytes(32).toString('base64')}
        this.casts.push(cast)
        say({t:'ready', session:cast.session})
        ticker = setInterval(() => say({t:'state', state:'playing', position:cast.samples.at(-1)?.pts ?? 0, volume:.5}), 250)
        this.emit('cast', cast)
      }
      if (next.t === 'stop') { cast.stopped = true; socket.end() }
    }
    socket.on('data', chunk => {
      buffer = Buffer.concat([buffer, chunk])
      while (buffer.length >= 5 && buffer.length >= 4 + buffer.readUInt32BE()) {
        const size = buffer.readUInt32BE()
        handle(buffer[4], buffer.subarray(5, 4 + size))
        buffer = buffer.subarray(4 + size)
      }
    })
    socket.on('close', () => {
      clearInterval(ticker)
      if (cast && !cast.closed) {
        cast.closed = true
        if (media) cast.control.destroy()
        else cast.media?.destroy()
      }
    }).on('error', () => {})
  }

  close() { this.server.close() }
}

function crc(page) {
  let value = 0
  for (const byte of page) {
    value ^= byte << 24
    for (let i = 0; i < 8; i++) value = value & 0x80000000 ? value << 1 ^ 0x04c11db7 : value << 1
  }
  return value >>> 0
}

function ogg(packets) {
  const page = (body, flags, granule, number) => {
    const laces = [...Array(Math.floor(body.length / 255)).fill(255), body.length % 255]
    const head = Buffer.alloc(27 + laces.length)
    head.write('OggS')
    head[5] = flags
    head.writeBigInt64LE(BigInt(granule), 6)
    head.writeUInt32LE(1, 14)
    head.writeUInt32LE(number, 18)
    head[26] = laces.length
    Buffer.from(laces).copy(head, 27)
    const whole = Buffer.concat([head, body])
    whole.writeUInt32LE(crc(whole), 22)
    return whole
  }
  const start = Buffer.from('4f707573486561640102380180bb0000000000', 'hex'), tags = Buffer.from('4f70757354616773000000000000000000', 'hex').subarray(0, 16)
  return Buffer.concat([page(start, 2, 0, 0), page(tags, 0, 0, 1), ...packets.map((data, i) => page(data, 0, 960 * (i + 1), i + 2))])
}

module.exports = {FakeTV, ogg}
