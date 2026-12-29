import { createHash, createHmac } from 'node:crypto'
import { afterEach, expect, it, vi } from 'vitest'
import { android, connect, link } from '../lib/companion'
import { port } from './chrome'

const key = Buffer.alloc(32, 63)
const saved = { id: 'phone', key: key.toString('base64') }
const nonce = Buffer.alloc(32, 1)
const receive = vi.fn(), closed = vi.fn()

afterEach(() => {
  vi.unstubAllGlobals()
  vi.clearAllMocks()
})

it.each(['android', 'linux', 'win', 'mac'])('selects the companion for %s', async os => {
  vi.stubGlobal('chrome', { runtime: { getPlatformInfo: async () => ({ os }) } })
  expect(await android()).toBe(os === 'android')
})

async function desktop() {
  const bridge = port()
  const connectNative = vi.fn(() => bridge)
  vi.stubGlobal('chrome', { runtime: { getPlatformInfo: async () => ({ os: 'linux' }), connectNative } })
  const pending = connect(receive, closed)
  await vi.waitFor(() => expect(connectNative).toHaveBeenCalledWith('dev.marcdown.bubo.bridge'))
  return { bridge, pending }
}

it('consumes only the native greeting and forwards subsequent traffic', async () => {
  const { bridge, pending } = await desktop()
  await bridge.onMessage.emit({ t: 'welcome' })
  const channel = await pending
  expect(receive).not.toHaveBeenCalled()
  channel.send({ t: 'list' })
  expect(bridge.postMessage).toHaveBeenCalledWith({ t: 'list' })
  await bridge.onMessage.emit({ t: 'tvs', tvs: [] })
  expect(receive).toHaveBeenCalledWith({ t: 'tvs', tvs: [] })
  channel.close()
  expect(bridge.disconnect).toHaveBeenCalledOnce()
  await bridge.onDisconnect.emit()
  expect(closed).toHaveBeenCalledOnce()
})

it('rejects native helper disconnection before the greeting', async () => {
  const { bridge, pending } = await desktop()
  await bridge.onDisconnect.emit()
  await expect(pending).rejects.toThrow('helper')
  expect(closed).not.toHaveBeenCalled()
})

function phone(onSend: (request: Record<string, string>, reply: (message: object) => void) => void, linked = true) {
  const local = { get: async () => linked ? { phone: saved } : {}, set: vi.fn(), remove: vi.fn() }
  vi.stubGlobal('chrome', { runtime: { getPlatformInfo: async () => ({ os: 'android' }) }, storage: { local } })
  const close = vi.fn()
  class Socket {
    onopen!: () => void
    onclose!: () => void
    onmessage!: (data: { data: string }) => void
    constructor(url: string) {
      expect(url).toBe('ws://127.0.0.1:46981/')
      queueMicrotask(() => this.onopen())
    }
    send(text: string) { onSend(JSON.parse(text), message => this.onmessage({ data: JSON.stringify(message) })) }
    close() { close(); this.onclose() }
  }
  vi.stubGlobal('WebSocket', Socket)
  return { local, close }
}

it('links only after approval and displays the same digits as the phone', async () => {
  const show = vi.fn()
  let expected = ''
  const { local, close } = phone((request, reply) => {
    expect(request).toMatchObject({ t: 'link', v: 1, name: 'Browser' })
    const hash = createHash('sha256').update(Buffer.from(request.nonce!, 'base64')).update(nonce).digest()
    expected = String(hash.readUInt32BE() % 1e6).padStart(6, '0')
    reply({ t: 'link', nonce: nonce.toString('base64') })
    reply({ t: 'linked', ...saved })
  })
  await link(show)
  expect(show).toHaveBeenCalledWith(expected)
  expect(local.set).toHaveBeenCalledWith({ phone: saved })
  expect(close).toHaveBeenCalledOnce()
})

it.each(['busy', 'refused'])('does not save a %s link', async reason => {
  const { local, close } = phone((_, reply) => {
    if (reason === 'refused') reply({ t: 'link', nonce: nonce.toString('base64') })
    reply({ t: reason })
  })
  await expect(link(vi.fn())).rejects.toThrow(reason)
  expect(local.set).not.toHaveBeenCalled()
  expect(close).toHaveBeenCalledOnce()
})

it('requires a linked companion before opening a channel', async () => {
  phone(vi.fn(), false)
  await expect(connect(receive, closed)).rejects.toThrow('unlinked')
})

it('forgets a phone which no longer recognises the browser', async () => {
  const { local, close } = phone((_, reply) => queueMicrotask(() => reply({ t: 'stranger' })))
  await expect(connect(receive, closed)).rejects.toThrow('unlinked')
  expect(local.remove).toHaveBeenCalledWith('phone')
  expect(close).toHaveBeenCalledOnce()
})

it.each(['success', 'wrong proof', 'rejected'])('checks both ends of the phone handshake (%s)', async mode => {
  let expected = ''
  const { close } = phone((request, reply) => {
    if (request.t === 'hello') {
      expect(request).toMatchObject({ v: 1, id: saved.id })
      const proof = (label: string) => createHmac('sha256', key)
        .update(label).update(Buffer.from(request.nonce!, 'base64')).update(nonce).digest('base64')
      expected = proof('browser')
      reply({ t: 'hello', nonce: nonce.toString('base64'), proof: mode === 'wrong proof' ? '' : proof('app') })
    } else if (request.t === 'proof') {
      expect(request.proof).toBe(expected)
      reply({ t: mode === 'rejected' ? 'failed' : 'welcome' })
    } else if (request.t === 'list') reply({ t: 'tvs', tvs: [] })
  })
  if (mode === 'success') {
    const channel = await connect(receive, closed)
    channel.send({ t: 'list' })
    expect(receive).toHaveBeenCalledWith({ t: 'tvs', tvs: [] })
    channel.close()
    expect(closed).toHaveBeenCalledOnce()
  } else {
    await expect(connect(receive, closed)).rejects.toThrow('identity')
  }
  expect(close).toHaveBeenCalledOnce()
})
