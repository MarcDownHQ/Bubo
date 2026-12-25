import {android, link} from './companion.js'

const words = globalThis.elementCastWords
const EVERYWHERE = {origins:['http://*/*', 'https://*/*']}
const FILES = ['words.js', 'capture.js', 'content.js']
const $ = id => document.getElementById(id)
const show = (id, visible) => { $(id).hidden = !visible }
const tell = text => { $('notice').textContent = text; show('notice', Boolean(text)) }

let port, busy = false

function connect() {
  port = chrome.runtime.connect({name:'popup'})
  port.onMessage.addListener(receive)
  port.postMessage({t:'list'})
}

async function receive(body) {
  switch (body.t) {
    case 'tvs': return list(body.tvs)
    case 'code':
      $('pairing-text').textContent = body.again ? 'That is not the code on the TV. Try again.' : 'Type the code shown on the TV.'
      show('code-form', true)
      $('code').value = ''
      return $('code').focus()
    case 'confirm':
      show('code-form', false)
      $('pairing-text').textContent = 'The code matches. Now press Allow on the TV.'
      return
    case 'paired': return finish(`${body.name} is ready. Press Cast on any video.`)
    case 'failed': return finish(words[body.reason] ?? words.error)
    case 'stopped':
      if (busy) finish('')
      show('tvs', false)
      if (await android()) show('phone', true)
      else tell('The Element Cast helper is not installed. Run "element-cast-bridge install" on this computer, then reopen this page.')
  }
}

function finish(text) {
  busy = false
  show('pairing', false)
  show('tvs', true)
  tell(text)
}

function pair(target, name) {
  busy = true
  tell('')
  $('pairing-title').textContent = name ? `Add ${name}` : 'Add a TV'
  $('pairing-text').textContent = 'Contacting the TV'
  show('code-form', false)
  show('tvs', false)
  show('pairing', true)
  port.postMessage({t:'pair', ...target})
}

function list(tvs) {
  show('phone', false)
  show('tvs', !busy)
  show('empty', !tvs.length)
  $('list').replaceChildren(...tvs.map(({id, name, paired, online}) => {
    const item = document.createElement('li'), text = document.createElement('div'), state = document.createElement('small')
    const button = document.createElement('button')
    text.append(name, state)
    state.textContent = paired ? online ? 'Paired' : 'Paired, not seen on the network' : 'New'
    button.textContent = paired ? 'Remove' : 'Add'
    button.setAttribute('aria-label', `${button.textContent} ${name}`)
    if (!paired) button.className = 'main'
    button.onclick = () => {
      if (!paired) return pair({id}, name)
      if (button.dataset.sure) return port.postMessage({t:'forget', id})
      button.dataset.sure = 'yes'
      button.textContent = 'Remove?'
    }
    item.append(text, button)
    return item
  }))
}

$('manual').onsubmit = event => { event.preventDefault(); pair({address:$('address').value}) }
$('code-form').onsubmit = event => { event.preventDefault(); port.postMessage({t:'code', code:$('code').value.replace(/\D/g, '')}) }
$('cancel').onclick = () => port.postMessage({t:'cancel'})

$('link').onclick = async () => {
  tell('')
  $('link').disabled = true
  try {
    await link(code => {
      $('phone-text').textContent = 'Check that the app shows the same code, then press Allow there.'
      $('phone-code').textContent = `${code.slice(0, 3)} ${code.slice(3)}`
      show('phone-code', true)
    })
    show('phone', false)
    tell('')
    port.disconnect()
    connect()
  } catch (error) {
    tell(error.message === 'refused' ? 'The app refused the connection.' : 'The app did not answer. Open Element Cast on this phone and turn on Browser casting.')
  } finally {
    show('phone-code', false)
    $('phone-text').textContent = 'Open the Element Cast app on this phone and turn on Browser casting. Then connect.'
    $('link').disabled = false
  }
}

const everywhere = $('everywhere')
everywhere.onchange = async () => {
  // Brave on Android never shows the permission prompt over the popup, only over a page.
  if (everywhere.checked && await android() && !await chrome.tabs.getCurrent()) {
    everywhere.checked = false
    await chrome.runtime.openOptionsPage()
    return window.close()
  }
  if (everywhere.checked) everywhere.checked = await chrome.permissions.request(EVERYWHERE)
  else await chrome.permissions.remove(EVERYWHERE)
}
everywhere.checked = await chrome.permissions.contains(EVERYWHERE)

const [tab] = await chrome.tabs.query({active:true, currentWindow:true})
async function sizes() {
  const target = {tabId:tab.id, allFrames:true}
  await chrome.scripting.executeScript({target, files:FILES})
  const found = await chrome.scripting.executeScript({target, func:() => globalThis.elementCastSize?.() ?? 0})
  return found.filter(({result}) => result).sort((a, b) => b.result - a.result)
}
if (tab && /^https?:|^file:/.test(tab.url ?? '')) {
  const [best] = await sizes().catch(() => [])
  show('cast', Boolean(best))
  $('cast').onclick = async () => {
    await chrome.scripting.executeScript({target:{tabId:tab.id, frameIds:[best.frameId]}, func:() => { globalThis.elementCast() }})
    close()
  }
}
connect()
