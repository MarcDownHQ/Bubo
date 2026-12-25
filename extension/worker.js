import {connect} from './companion.js'

const EVERYWHERE = {origins:['http://*/*', 'https://*/*']}
const FILES = ['words.js', 'capture.js', 'content.js', 'button.js']
const MEDIA = new Set(['v', 'a'])
const FROM_PAGES = new Set([...MEDIA, 'list', 'start', 'pause', 'resume', 'volume', 'stop'])
const OWNED = new Set(['ready', 'state', 'control', 'keyframe', 'slow', 'stopped'])

const ports = new Set()
let companion, owner, pairing, idle

const post = (port, body) => { try { port?.postMessage(body) } catch {} }
const everyone = body => ports.forEach(port => post(port, body))

function receive(body) {
  if (OWNED.has(body.t)) {
    post(owner, body)
    if (body.t === 'stopped') owner = null
  } else if (body.t === 'tvs') everyone(body)
  else post(pairing, body)
}

function lost(reason) {
  companion = owner = pairing = null
  everyone({t:'stopped', reason})
}

function open() {
  companion ??= connect(receive, () => lost('helper')).catch(error => {
    lost(['unlinked', 'identity'].includes(error.message) ? error.message === 'unlinked' ? 'helper' : 'identity' : 'helper')
    return null
  })
  return companion
}

function close() {
  clearTimeout(idle)
  idle = setTimeout(async () => {
    if (ports.size || !companion) return
    const current = companion
    companion = null
    ;(await current)?.close()
  }, 2000)
}

chrome.runtime.onConnect.addListener(port => {
  if (port.sender.id !== chrome.runtime.id) return
  ports.add(port)
  let queue = open()
  const own = port.sender.url?.startsWith(chrome.runtime.getURL(''))
  port.onMessage.addListener(body => {
    if (!own && !FROM_PAGES.has(body.t)) return
    if (body.t === 'start') {
      if (owner && owner !== port) return post(port, {t:'stopped', reason:'busy'})
      owner = port
    } else if (body.t === 'pair') pairing = port
    else if ((MEDIA.has(body.t) || ['pause', 'resume', 'volume', 'stop'].includes(body.t)) && owner !== port) return
    queue = queue.then(target => { target?.send(body); return target })
  })
  port.onDisconnect.addListener(async () => {
    ports.delete(port)
    if (pairing === port) {
      pairing = null
      ;(await companion)?.send({t:'cancel'})
    }
    if (owner === port) {
      owner = null
      ;(await companion)?.send({t:'stop'})
    }
    close()
  })
})

async function everywhere() {
  const allowed = await chrome.permissions.contains(EVERYWHERE)
  const ids = ['hook', 'cast']
  const known = (await chrome.scripting.getRegisteredContentScripts({ids})).length
  if (known) await chrome.scripting.unregisterContentScripts({ids})
  if (!allowed) return
  const where = {matches:EVERYWHERE.origins, allFrames:true, matchOriginAsFallback:true, runAt:'document_start'}
  await chrome.scripting.registerContentScripts([
    {id:'hook', js:['hook.js'], world:'MAIN', ...where},
    {id:'cast', js:FILES, ...where}
  ])
}
let settling = Promise.resolve()
const settle = () => { settling = settling.then(everywhere).catch(console.error) }
chrome.permissions.onAdded.addListener(settle)
chrome.permissions.onRemoved.addListener(settle)
chrome.runtime.onInstalled.addListener(settle)
chrome.runtime.onMessage.addListener(({open}) => { if (open === 'settings') chrome.runtime.openOptionsPage() })
