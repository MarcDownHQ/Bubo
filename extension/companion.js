// Desktop browsers start the helper through native messaging. Android browsers reach the phone app on loopback.
const HOST = 'org.elementcast.bridge', PHONE = 'ws://127.0.0.1:46981/'
const VERSION = 1

const base64 = bytes => btoa(String.fromCharCode(...bytes))
const bytes = text => Uint8Array.from(atob(text), c => c.charCodeAt(0))
const random = () => crypto.getRandomValues(new Uint8Array(32))

export const android = async () => (await chrome.runtime.getPlatformInfo()).os === 'android'

async function digits(first, second) {
  const hash = await crypto.subtle.digest('SHA-256', new Uint8Array([...first, ...second]))
  return String(new DataView(hash).getUint32(0) % 1e6).padStart(6, '0')
}

async function hmac(key, usage) {
  return crypto.subtle.importKey('raw', bytes(key), {name:'HMAC', hash:'SHA-256'}, false, [usage])
}
const joined = (label, ours, theirs) => new Uint8Array([...new TextEncoder().encode(label), ...ours, ...theirs])

function socket() {
  const inbox = [], waiting = []
  const ws = new WebSocket(PHONE)
  let closed = false
  ws.onmessage = ({data}) => {
    const body = JSON.parse(data)
    if (waiting.length) waiting.shift().resolve(body)
    else inbox.push(body)
  }
  ws.onclose = () => {
    closed = true
    waiting.splice(0).forEach(({reject}) => reject(Error('helper')))
  }
  return {
    ws,
    opened:new Promise((resolve, reject) => { ws.onopen = resolve; ws.onerror = () => reject(Error('helper')) }),
    say:body => ws.send(JSON.stringify(body)),
    hear:() => inbox.length ? Promise.resolve(inbox.shift()) : closed ? Promise.reject(Error('helper'))
      : new Promise((resolve, reject) => waiting.push({resolve, reject}))
  }
}

/** Links this browser to the phone app. show(code) displays the digits the user compares in the app. */
export async function link(show) {
  const phone = socket()
  try {
    await phone.opened
    const ours = random()
    phone.say({t:'link', v:VERSION, name:navigator.brave ? 'Brave' : 'Browser', nonce:base64(ours)})
    const {t, nonce} = await phone.hear()
    if (t !== 'link') throw Error('busy')
    show(await digits(ours, bytes(nonce)))
    const answer = await phone.hear()
    if (answer.t !== 'linked') throw Error('refused')
    await chrome.storage.local.set({phone:{id:answer.id, key:answer.key}})
  } finally {
    phone.ws.close()
  }
}

async function phone(receive, closed) {
  const {phone:saved} = await chrome.storage.local.get('phone')
  if (!saved) throw Error('unlinked')
  const line = socket()
  try {
    await line.opened
    const ours = random()
    line.say({t:'hello', v:VERSION, id:saved.id, nonce:base64(ours)})
    const {t, nonce, proof} = await line.hear()
    if (t === 'stranger') {
      await chrome.storage.local.remove('phone')
      throw Error('unlinked')
    }
    const theirs = bytes(nonce)
    if (!await crypto.subtle.verify('HMAC', await hmac(saved.key, 'verify'), bytes(proof), joined('app', ours, theirs))) throw Error('identity')
    const reply = await crypto.subtle.sign('HMAC', await hmac(saved.key, 'sign'), joined('browser', ours, theirs))
    line.say({t:'proof', proof:base64(new Uint8Array(reply))})
    if ((await line.hear()).t !== 'welcome') throw Error('identity')
  } catch (error) {
    line.ws.close()
    throw error
  }
  line.ws.onmessage = ({data}) => receive(JSON.parse(data))
  line.ws.onclose = closed
  return {send:line.say, close:() => line.ws.close()}
}

function native(receive, closed) {
  return new Promise((resolve, reject) => {
    const port = chrome.runtime.connectNative(HOST)
    let greeted = false
    port.onMessage.addListener(body => {
      if (greeted) return receive(body)
      greeted = true
      resolve({send:body => port.postMessage(body), close:() => port.disconnect()})
    })
    port.onDisconnect.addListener(() => {
      void chrome.runtime.lastError
      if (greeted) closed()
      else reject(Error('helper'))
    })
  })
}

export const connect = async (receive, closed) => (await android() ? phone : native)(receive, closed)
