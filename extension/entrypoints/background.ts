import { connect, type Channel } from '../lib/companion'
import { everywhere, type Reply, type Request } from '../lib/messages'

const FROM_PAGES = new Set(['v', 'a', 'list', 'start', 'pause', 'resume', 'volume', 'stop'])
const OWNED = new Set(['ready', 'state', 'control', 'keyframe', 'slow', 'fill', 'stopped'])
type Port = chrome.runtime.Port

export default defineBackground(() => {
  const ports = new Set<Port>()
  let companion: Promise<Channel | null> | null = null
  let owner: Port | null = null
  let pairing: Port | null = null
  let asking: Port | null = null
  let idle: ReturnType<typeof setTimeout>

  function post(port: Port | null, body: Reply) {
    try { port?.postMessage(body) } catch {}
  }
  const everyone = (body: Reply) => ports.forEach(port => post(port, body))

  function receive(body: Reply) {
    if (OWNED.has(body.t)) {
      post(owner, body)
      if (body.t === 'stopped') owner = null
    } else if (body.t === 'tvs') everyone(body)
    else if (body.t === 'nightglass') post(asking, body)
    else post(pairing, body)
  }

  function open() {
    if (companion) return companion
    function lost(reason: string) {
      if (current !== companion) return
      companion = owner = pairing = null
      everyone({t:'stopped', reason})
    }
    const current = connect(receive, () => lost('helper')).catch(error => {
      lost(error.message === 'identity' ? 'identity' : 'helper')
      return null
    })
    companion = current
    return current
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
    if (port.sender?.id !== chrome.runtime.id) return
    ports.add(port)
    let queue = open()
    const own = port.sender.url?.startsWith(chrome.runtime.getURL(''))
    port.onMessage.addListener((body: Request) => {
      if (!own && !FROM_PAGES.has(body.t)) return
      if (body.t === 'start') {
        if (owner && owner !== port) return post(port, {t:'stopped', reason:'busy'})
        owner = port
      } else if (body.t === 'pair') pairing = port
      else if (body.t === 'nightglass') asking = port
      else if (FROM_PAGES.has(body.t) && body.t !== 'list' && owner !== port) return
      queue = queue.then(target => { target?.send(body); return target })
    })
    port.onDisconnect.addListener(async () => {
      ports.delete(port)
      if (pairing === port) {
        pairing = null
        ;(await queue)?.send({t:'cancel'})
      }
      if (owner === port) {
        owner = null
        ;(await queue)?.send({t:'stop'})
      }
      close()
    })
  })

  async function registerScripts() {
    const allowed = await chrome.permissions.contains(everywhere)
    const known = await chrome.scripting.getRegisteredContentScripts({ids:['hook', 'cast']})
    if (known.length) await chrome.scripting.unregisterContentScripts({ids:known.map(script => script.id)})
    if (!allowed) return
    const where = {matches:everywhere.origins, allFrames:true, matchOriginAsFallback:true, runAt:'document_start'} as const
    await chrome.scripting.registerContentScripts([
      {id:'hook', js:['hook.js'], world:'MAIN', ...where},
      {id:'cast', js:['cast.js', 'button.js'], ...where}
    ])
  }
  let settling = Promise.resolve()
  const settle = () => { settling = settling.then(registerScripts).catch(console.error) }
  chrome.permissions.onAdded.addListener(settle)
  chrome.permissions.onRemoved.addListener(settle)
  chrome.runtime.onInstalled.addListener(settle)
  chrome.runtime.onMessage.addListener((message, sender) => {
    if (sender.id === chrome.runtime.id && message?.open === 'settings') void chrome.runtime.openOptionsPage()
  })
})
