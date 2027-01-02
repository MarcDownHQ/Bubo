const fs = require('node:fs')
const path = require('node:path')
const {execFileSync} = require('node:child_process')
const {SaxesParser} = require('saxes')

const floor = 98
const out = 'build/coverage'
const read = file => fs.readFileSync(path.join(out, file), 'utf8')
const relative = name => path.relative(process.cwd(), path.resolve(name))

function isSource(name) {
  if (/^(test|\.repo|mise-tasks|nightglass\/test|extension\/test)\//.test(name)) return false
  if (/^android\/[^/]+\/src\/test\//.test(name)) return false
  if (/\.(css|html|jar|json|lock|md|png|properties|svg|toml|xml|ya?ml|d\.ts)$/.test(name)) return false
  return path.basename(name) !== '.gitignore' && ![
    'desktop/bridge_test.blood', 'desktop/hls_test.blood', 'nightglass/test.sh', 'desktop/package.blood',
    '.agents/skills/brain', '.agents/skills/release', '.betterleaksignore', 'LICENSE',
  ].includes(name)
}

function inventory() {
  const files = execFileSync('git', ['ls-files', '-z'], {encoding: 'utf8'}).split('\0')
  return new Set(files.filter(f => f && isSource(f)))
}

function integer(value) {
  if (!/^\d+$/.test(value) || !Number.isSafeInteger(Number(value))) throw Error('Invalid coverage integer')
  return Number(value)
}

function xmlRecords(xml, root, android) {
  const rows = []
  const parser = new SaxesParser()
  let pkg, file, lines, counters, hits
  const tag = android ? 'sourcefile' : 'class'
  parser.on('opentag', ({name, attributes: a}) => {
    if (name === 'package') pkg = a.name
    if (name === tag) {
      file = android ? android.get(pkg + '/' + a.name) : relative(path.resolve(root, a.filename))
      lines = new Set()
      hits = counters = 0
    }
    if (!file) return
    if (name === 'counter') counters++
    if (name !== 'line') return
    const n = integer(android ? a.nr : a.number)
    if (!n || lines.has(n)) throw Error('Invalid or duplicate line for ' + file)
    lines.add(n)
    if (integer(android ? a.ci : a.hits) > 0) hits++
  })
  parser.on('closetag', ({name}) => {
    if (name !== tag || !file) return
    if (!android && !lines.size) throw Error('Empty trace for ' + file)
    if (lines.size || !counters) rows.push([file, hits, lines.size])
    file = undefined
  })
  parser.write(xml).close()
  return rows
}

function* measurements(sources) {
  yield* xmlRecords(read('blood/bridge/cobertura.xml'), 'desktop')
  for (const name of ['build.sh', 'android/gradlew', 'nightglass/build.sh']) {
    yield* xmlRecords(read('scripts/shell/' + name + '/cobertura.xml'), '.')
  }
  for (const row of read('scripts/gradle.txt').trimEnd().split('\n')) {
    const [, hits, total, name] = /^(\d+) (\d+) (.+)$/.exec(row)
    yield [relative(name), integer(hits), integer(total)]
  }
  const android = new Map()
  for (const name of sources) {
    const key = name.split('/src/main/java/')[1]
    if (key) android.set(key, name)
  }
  yield* xmlRecords(read('android.xml'), '.', android)
  for (const row of read('native.jsonl').trimEnd().split('\n')) {
    for (const {file, lines} of JSON.parse(row).files) {
      yield [path.normalize(file), lines.filter(line => line.count > 0).length, lines.length]
    }
  }
  for (const component of ['plugin', 'companion']) {
    for (const data of JSON.parse(read(component + '.json')).data) {
      for (const {filename, summary} of data.files) {
        yield [relative(filename), summary.lines.covered, summary.lines.count]
      }
    }
  }
  for (const [file, {lines}] of Object.entries(JSON.parse(read('extension/coverage-summary.json')))) {
    if (file !== 'total' && lines.total) yield [relative(file), lines.covered, lines.total]
  }
}

function summarize(sources, records) {
  const files = new Map()
  let hits = 0, lines = 0
  for (const [file, hit, total] of records) {
    if (!sources.has(file) || files.has(file) || !Number.isSafeInteger(hit) ||
        !Number.isSafeInteger(total) || hit < 0 || hit > total) {
      throw Error('Unexpected, duplicate or invalid coverage for ' + file)
    }
    files.set(file, [hit, total])
    hits += hit
    lines += total
  }
  const missing = [...sources].filter(file => !files.has(file)).sort()
  const passed = !missing.length && lines > 0 && hits * 100 >= lines * floor
  const label = missing.length ? 'Measured subset' : 'Whole project'
  const result = ['## Line coverage (required ' + floor + '%)', '']
  result.push(lines ? label + ': ' + hits + '/' + lines + ' lines (' +
    (hits * 100 / lines).toFixed(4) + '%).' : 'No executable lines measured.')
  if (missing.length) {
    result.push('', 'Whole-project coverage unavailable. Missing reports for:')
    for (const file of missing) result.push('- \x60' + file + '\x60')
  }
  result.push('', 'File | Covered | Lines', '--- | ---: | ---:')
  for (const file of [...files.keys()].sort()) result.push('\x60' + file + '\x60 | ' + files.get(file).join(' | '))
  return {passed, summary: result.join('\n') + '\n'}
}

module.exports = {isSource, xmlRecords, summarize}
if (require.main === module) {
  const mode = process.argv[2]
  if (!['check', 'summary'].includes(mode)) throw Error('Expected check or summary')
  const sources = inventory()
  const {passed, summary} = summarize(sources, measurements(sources))
  process.stdout.write(summary)
  fs.writeFileSync(path.join(out, 'summary.md'), summary)
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, summary)
  if (mode === 'check' && !passed) throw Error('Require complete reports and at least ' + floor + '% line coverage')
}
