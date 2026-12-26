/* app-share.cjs [SECONDS]: a test TV that checks what the phone app sends while it shares "Shared_App".
   Install both subject.sh apps, play a 2000 Hz tone in "Noisy_App", then share "Shared_App", which plays 1200 Hz on magenta. */
const {execFileSync, spawnSync} = require('node:child_process')
const {once} = require('node:events')
const fs = require('node:fs')
const {tmpdir} = require('node:os')
const {join} = require('node:path')
const assert = require('node:assert/strict')
const {FakeTV} = require('./tv.cjs')

const adts = data => {
  const size = data.length + 7
  return Buffer.concat([Buffer.from([0xff, 0xf1, 0x4c, 0x80 | size >> 11, size >> 3 & 255, (size & 7) << 5 | 0x1f, 0xfc]), data])
}

async function run(seconds) {
  const work = fs.mkdtempSync(join(tmpdir(), 'element-cast-'))
  const tv = new FakeTV(work)
  try {
    console.log('add this TV on the phone: 10.0.2.2:' + await tv.listen())
    let shown
    const codes = setInterval(() => { if (tv.code !== shown) console.log('code', shown = tv.code) }, 100)
    const [cast] = await once(tv, 'cast')
    clearInterval(codes)
    console.log('casting')
    await new Promise(resolve => setTimeout(resolve, seconds * 1000))
    const picture = cast.samples.filter(({type}) => type === 1), sound = cast.samples.filter(({type}) => type === 2)
    const video = join(work, 'a.h264'), audio = join(work, 'a.aac')
    fs.writeFileSync(video, Buffer.concat(picture.map(({data}) => data)))
    fs.writeFileSync(audio, Buffer.concat(sound.map(({data}) => adts(data))))
    const level = hz => Number(/mean_volume: (\S+)/.exec(spawnSync('ffmpeg', ['-i', audio, '-af', `bandpass=f=${hz}:width_type=h:w=20,volumedetect`, '-f', 'null', '-']).stderr)?.[1])
    const pixels = execFileSync('ffmpeg', ['-v', 'error', '-sseof', '-1', '-i', video, '-vf', 'crop=iw/8:ih/8,scale=1:1', '-pix_fmt', 'rgb24', '-f', 'rawvideo', '-'])
    const result = {pictures:picture.length, sounds:sound.length, soundSeconds:(sound.at(-1).pts - sound[0].pts) / 1e6, chosen:level(1200), other:level(2000),
      colour:[...pixels.subarray(-3)], skewMs:Math.round((sound.at(-1).pts - picture.at(-1).pts) / 1000), spec:cast.spec}
    console.log(JSON.stringify(result))
    assert.ok(result.chosen > -30 && result.other < result.chosen - 35, 'only the shared app is heard')
    const [r, g, b] = result.colour
    assert.ok(r > 200 && g < 60 && b > 200, 'the shared app is seen')
    console.log('passed')
    cast.say({t:'stopped', reason:'ended'})
    await new Promise(resolve => setTimeout(resolve, 1500))
  } finally {
    tv.close()
    fs.rmSync(work, {recursive:true, force:true})
  }
}
run(Number(process.argv[2] ?? 10)).catch(error => { console.error(error); process.exitCode = 1 }).finally(() => process.exit())
