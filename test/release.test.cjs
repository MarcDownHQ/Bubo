const {test} = require('node:test')
const assert = require('node:assert/strict')
const {execFileSync, spawnSync} = require('node:child_process')
const fs = require('node:fs')
const {tmpdir} = require('node:os')
const {dirname, join, resolve} = require('node:path')

const script = resolve(__dirname, '../mise-tasks/release-check')
const phone = 'android/phone/build.gradle', tv = 'android/tv/build.gradle'
const versions = [phone, tv, 'extension/package.json', 'desktop/main.blood', 'nightglass/companion/Cargo.toml']

function project(t) {
  const root = fs.mkdtempSync(join(tmpdir(), 'bubo-release-'))
  t.after(() => fs.rmSync(root, {recursive:true, force:true}))
  const git = (...args) => execFileSync('git', ['-c', 'user.name=Test', '-c', 'user.email=test@example.invalid',
    '-c', 'commit.gpgsign=false', '-c', 'tag.gpgsign=false', ...args], {cwd:root, stdio:'pipe'})
  const edit = (file, change) => fs.writeFileSync(join(root, file), change(fs.readFileSync(join(root, file), 'utf8')))
  const commit = () => { git('add', '-A'); git('commit', '-qm', 'change'); git('update-ref', 'refs/remotes/origin/master', 'HEAD') }
  for (const file of versions) {
    fs.mkdirSync(join(root, dirname(file)), {recursive:true})
    fs.copyFileSync(resolve(__dirname, '..', file), join(root, file))
    edit(file, text => text.replace(/\b2\.\d+\.\d+/, '9.1.0').replace(/versionCode \d+/, 'versionCode 7'))
  }
  fs.writeFileSync(join(root, 'CHANGELOG.md'), '# Changelog\n\n## [9.1.0] - 2030-01-02\n\n- Final\n\n## [9.1.0-beta.1] - 2030-01-01\n\n- First beta\n')
  git('init', '-q')
  commit()
  const check = tag => spawnSync(script, [tag], {cwd:root, encoding:'utf8'})
  const refuse = (tag, reason) => {
    const {status, stdout, stderr} = check(tag)
    assert.equal(status, 1)
    assert.equal(stdout, '')
    assert.match(stderr, reason)
  }
  return {git, edit, commit, check, refuse}
}

test('a matching tag prints only its own notes', t => {
  const {check} = project(t)
  assert.deepEqual([check('v9.1.0').stdout.trim(), check('v9.1.0-beta.1').stdout.trim()], ['- Final', '- First beta'])
})

for (const file of versions) test('a different version in ' + file + ' is refused', t => {
  const {edit, commit, refuse} = project(t)
  edit(file, text => text.replace('9.1.0', '9.0.9'))
  commit()
  refuse('v9.1.0', /has version 9\.0\.9, expected 9\.1\.0/)
})

test('a tag without notes, or that is not a version, is refused', t => {
  const {refuse} = project(t)
  refuse('v9.1.0-beta.2', /no notes for 9\.1\.0-beta\.2/)
  refuse('v9.1', /not a version tag/)
})

test('a commit outside master is refused', t => {
  const {git, refuse} = project(t)
  git('commit', '-qm', 'elsewhere', '--allow-empty')
  refuse('v9.1.0', /not on master/)
})

test('Android version codes must match and grow', t => {
  const {git, edit, commit, check, refuse} = project(t)
  git('tag', 'v9.0.0')
  edit('CHANGELOG.md', text => text + '\n')
  commit()
  refuse('v9.1.0', /7 must be higher than 7 in v9\.0\.0/)
  edit(phone, text => text.replace('versionCode 7', 'versionCode 8'))
  commit()
  refuse('v9.1.0', /differ: 8 and 7/)
  edit(tv, text => text.replace('versionCode 7', 'versionCode 8'))
  commit()
  assert.equal(check('v9.1.0').status, 0)
})
