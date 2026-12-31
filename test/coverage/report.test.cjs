const assert = require('node:assert/strict')
const test = require('node:test')
const {isSource, xmlRecords, summarize} = require('./report.cjs')

const sources = (...files) => new Set(files)

test('the exact floor passes across unequal files', () => {
  assert.ok(summarize(sources('one.ts', 'two.blood'), [['one.ts', 98, 98], ['two.blood', 0, 2]]).passed)
})

test('a result that rounds up to the floor fails', () => {
  assert.ok(!summarize(sources('one.ts'), [['one.ts', 97999, 100000]]).passed)
})

test('a missing source blocks a perfect subset', () => {
  const {passed, summary} = summarize(sources('one.ts', 'two.blood'), [['one.ts', 3, 3]])
  assert.ok(!passed)
  assert.match(summary, /Measured subset/)
  assert.match(summary, /two\.blood/)
})

test('empty coverage fails', () => {
  assert.ok(!summarize(sources(), []).passed)
  assert.ok(!summarize(sources('one.ts'), [['one.ts', 0, 0]]).passed)
})

test('invalid, unknown and duplicate records are rejected', () => {
  for (const records of [
    [['one.ts', 2, 1]],
    [['one.ts', -1, 1]],
    [['one.ts', '1', 1]],
    [['one.ts', 1, undefined]],
    [['two.blood', 1, 1]],
    [['one.ts', 1, 1], ['one.ts', 1, 1]],
  ]) assert.throws(() => summarize(sources('one.ts'), records), /Unexpected, duplicate or invalid/)
})

test('the inventory includes unfamiliar sources and leaves out tests', () => {
  for (const file of ['desktop/main.blood', 'nightglass/companion/src/main.rs', 'src/new.language', 'build.sh', 'tool.py']) {
    assert.ok(isSource(file), file)
  }
  for (const file of ['test/tv.cjs', 'android/tv/src/test/java/Unit.java', '.repo/brain.cjs', 'docs/a.md']) {
    assert.ok(!isSource(file), file)
  }
})

test('a trace counts distinct lines and requires real records', () => {
  const report = lines => '<c><class filename="pair.blood"><lines>' + lines + '</lines></class></c>'
  const first = '<line number="3" hits="8"/>'
  assert.deepEqual(xmlRecords(report(first + '<line number="5" hits="0"/>'), 'desktop'), [['desktop/pair.blood', 1, 2]])
  for (const invalid of ['', first + first, '<line number="3" hits="-1"/>', '<line number="0" hits="1"/>']) {
    assert.throws(() => xmlRecords(report(invalid), 'desktop'))
  }
  assert.throws(() => xmlRecords('<c><class filename="pair.blood">', 'desktop'))
})

test('Android records match tracked sources and skip untracked ones', () => {
  const xml = '<report><package name="a/b"><sourcefile name="One.java">' +
    '<line nr="1" mi="0" ci="2"/><line nr="2" mi="1" ci="0"/><counter type="LINE" missed="1" covered="1"/>' +
    '</sourcefile><sourcefile name="Gen.java"><line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
  const file = 'android/tv/src/main/java/a/b/One.java'
  assert.deepEqual(xmlRecords(xml, '.', new Map([['a/b/One.java', file]])), [[file, 1, 2]])
})
