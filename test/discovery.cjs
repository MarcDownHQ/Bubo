const assert = require('node:assert/strict')
const {execFileSync, spawn} = require('node:child_process')
const {createSocket} = require('node:dgram')
const {once} = require('node:events')
const {mkdtempSync, rmSync} = require('node:fs')
const {tmpdir} = require('node:os')
const {join, resolve} = require('node:path')

const group = '224.0.0.251', ip = '192.168.3.2'
const name = 'Télé . "Salon"', id = 'abcdef0123456789'
const service = Buffer.from('\x05_bubo\x04_tcp\x05local\0')
const question = Buffer.concat([Buffer.alloc(4), Buffer.from([0,1]), Buffer.alloc(6), service, Buffer.from([0,12,0,1])])

function announcement(ttl, label = name, key = id, type = service) {
  const instance = Buffer.concat([Buffer.from([Buffer.byteLength(label)]), Buffer.from(label), type])
  const header = Buffer.from('000084000000000200000000', 'hex')
  const srv = Buffer.from('\0\0\0\0\xb7\x84\x02tv\x05local\0', 'latin1')
  const txt = Buffer.from('\x13id=' + key)
  return Buffer.concat([header, instance, Buffer.from([0,33,128,1,0,0,0,ttl,0,srv.length]), srv,
    Buffer.from([192,12,0,16,128,1,0,0,0,ttl,0,txt.length]), txt])
}

async function test(binary) {
  const socket = createSocket({type:'udp4', reuseAddr:true})
  socket.bind(5353)
  await once(socket, 'listening')
  socket.addMembership(group, ip)
  socket.setMulticastInterface(ip)
  const home = mkdtempSync(join(tmpdir(), 'bubo-discovery-'))
  const child = spawn(binary, ['chrome-extension://lnbekcaficdfkghlnghbbboehooncfgl/'], {
    env:{...process.env, ELEMENT_CAST_HOME:home}, stdio:['pipe', 'pipe', 'inherit'], timeout:8000
  })
  const closed = once(child, 'close')
  let replied = false, found = false
  socket.on('message', data => {
    if (replied || !data.equals(question)) return
    replied = true
    socket.send(announcement(120, 'Other', '0123456789abcdef', Buffer.from('\x05_demo\x04_tcp\x05local\0')), 5353, group)
    socket.send(announcement(120, 'Invalid', '!!!!!!!!!!!!!!!!'), 5353, group)
    socket.send(announcement(120), 5353, group)
  })
  try {
    let buf = Buffer.alloc(0)
    for await (const chunk of child.stdout) {
      buf = Buffer.concat([buf, chunk])
      while (buf.length >= 4) {
        const n = buf.readUInt32LE()
        if (buf.length < 4+n) break
        const msg = JSON.parse(buf.subarray(4,4+n))
        buf = buf.subarray(4+n)
        if (msg.t !== 'tvs') continue
        if (msg.tvs.length) {
          assert.deepEqual(msg.tvs, [{id,name,paired:false,online:true}])
          if (!found) socket.send(announcement(0), 5353, group)
          found = true
        } else if (found) {
          console.log('mDNS query, compressed response, UTF-8 name, invalid TXT and goodbye passed')
          return
        }
      }
    }
    assert.fail(!replied ? 'Missing mDNS query' : !found ? 'Missing TV' : 'Missing goodbye')
  } finally {
    child.kill()
    socket.close()
    await closed
    rmSync(home, {recursive:true, force:true})
  }
}

if (process.argv[2] === '--isolated') {
  test(process.argv[3]).catch(error => { console.error(error); process.exitCode = 1 })
} else {
  const binary = resolve(process.argv[2] || join(__dirname, '../dist/bubo-bridge'))
  execFileSync('unshare', ['-Urn', 'sh', '-ec', [
    'ip link set lo up',
    'ip link add bubo0 type dummy',
    'ip addr add ' + ip + '/24 dev bubo0',
    'ip link set bubo0 multicast on up',
    'exec "$@"'
  ].join('\n'), 'bubo', process.execPath, __filename, '--isolated', binary], {stdio:'inherit'})
}
