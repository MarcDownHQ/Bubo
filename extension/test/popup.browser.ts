import { mount, unmount, tick } from 'svelte'
import { afterEach, expect, it, vi } from 'vitest'
import Popup from '../entrypoints/popup/Popup.svelte'
import { everywhere } from '../lib/messages'
import { port } from './chrome'

const { android, link } = vi.hoisted(() => ({ android: vi.fn(), link: vi.fn() }))
vi.mock('../lib/companion', () => ({ android, link }))

const living = { id: 'one', name: 'Living room', online: true, paired: true }
const office = { id: 'two', name: 'Office', online: false, paired: true }
const other = { id: 'three', name: 'Kitchen', online: true, paired: false }
let component: ReturnType<typeof mount> | undefined

function browser(tab = false) {
  const bridge = port()
  const runtime = { connect: vi.fn(() => bridge), openOptionsPage: vi.fn() }
  const permissions = { contains: vi.fn(async () => false), request: vi.fn(), remove: vi.fn() }
  const local = { get: vi.fn(async () => ({ lastTv: tab ? 'two' : null })), set: vi.fn() }
  const tabs = { query: vi.fn(async () => tab ? [{ id: 21, url: 'https://example.test/' }] : []), getCurrent: vi.fn() }
  const scripting = { executeScript: vi.fn() }
  const close = vi.fn()
  vi.stubGlobal('close', close)
  vi.stubGlobal('chrome', { runtime, permissions, tabs, scripting, storage: { local } })
  return { bridge, runtime, permissions, local, scripting, close }
}

async function popup() {
  const host = browser()
  component = mount(Popup, { target: document.body })
  await tick()
  return host
}

const el = (selector: string) => document.querySelector<HTMLElement>(selector)!
const text = () => document.body.innerText
async function click(selector: string) {
  el(selector).click()
  await tick()
}
function fill(selector: string, value: string) {
  const input = el(selector) as HTMLInputElement
  input.value = value
  input.dispatchEvent(new Event('input', { bubbles: true }))
}

afterEach(async () => {
  if (component) await unmount(component)
  component = undefined
  vi.unstubAllGlobals()
  vi.resetAllMocks()
})

it('asks for receivers on mount and disconnects on close', async () => {
  const { bridge } = await popup()
  expect(bridge.postMessage).toHaveBeenCalledWith({ t: 'list' })
  expect(text()).toContain('Looking for TVs')
  await unmount(component!)
  component = undefined
  expect(bridge.disconnect).toHaveBeenCalledOnce()
})

it('sends six digits, prompts for approval and remembers the approved receiver', async () => {
  const { bridge, local } = await popup()
  await bridge.onMessage.emit({ t: 'tvs', tvs: [other] })
  await click('[aria-label="Add Kitchen"]')
  expect(bridge.postMessage).toHaveBeenLastCalledWith({ t: 'pair', id: other.id })
  expect(text()).toContain('Contacting the TV')
  await bridge.onMessage.emit({ t: 'code', again: false })
  expect(document.activeElement).toBe(el('#code'))
  fill('#code', '234 567')
  await click('#code-form button')
  expect(bridge.postMessage).toHaveBeenLastCalledWith({ t: 'code', code: '234567' })
  await bridge.onMessage.emit({ t: 'code', again: true })
  expect(text()).toContain('Try again')
  expect((el('#code') as HTMLInputElement).value).toBe('')
  await bridge.onMessage.emit({ t: 'confirm' })
  expect(text()).toContain('Press Allow')
  expect(local.set).not.toHaveBeenCalled()
  await bridge.onMessage.emit({ t: 'paired', name: other.name, id: other.id })
  expect(local.set).toHaveBeenCalledWith({ lastTv: other.id })
  expect(text()).toContain('Kitchen is ready.')
})

it('supports manual addresses, cancellation, refusal and helper loss while pairing', async () => {
  const { bridge } = await popup()
  await click('summary')
  fill('#address', '192.168.1.20')
  await click('#manual button')
  expect(bridge.postMessage).toHaveBeenLastCalledWith({ t: 'pair', address: '192.168.1.20' })
  await click('.pairing section > button')
  expect(bridge.postMessage).toHaveBeenLastCalledWith({ t: 'cancel' })
  await click('#manual button')
  await bridge.onMessage.emit({ t: 'failed', reason: 'refused' })
  expect(text()).toContain('TV refused')
  await click('#manual button')
  await bridge.onMessage.emit({ t: 'stopped' })
  expect(text()).toContain('bubo-bridge install')
})

it('selects a paired TV and only forgets it on confirmation', async () => {
  const { bridge, local } = await popup()
  await bridge.onMessage.emit({ t: 'tvs', tvs: [living, office] })
  expect(text()).toContain('Choose a TV')
  await click('.device button')
  expect(local.set).toHaveBeenCalledWith({ lastTv: living.id })
  expect(text()).toContain('Play a video on this page')
  await click('.destination')
  await click('[aria-label="Remove Office"]')
  expect(bridge.postMessage).toHaveBeenCalledTimes(1)
  await click('[aria-label="Remove Office"]')
  expect(bridge.postMessage).toHaveBeenLastCalledWith({ t: 'forget', id: office.id })
})

it('reflects granted site access and handles permission errors', async () => {
  const { permissions } = await popup()
  await click('[aria-label="Settings"]')
  permissions.contains.mockResolvedValueOnce(true)
  await click('#everywhere')
  await vi.waitFor(() => expect((el('#everywhere') as HTMLInputElement).checked).toBe(true))
  expect(permissions.request).toHaveBeenCalledWith(everywhere)
  await click('#everywhere')
  expect(permissions.remove).toHaveBeenCalledWith(everywhere)
  await vi.waitFor(() => expect((el('#everywhere') as HTMLInputElement).checked).toBe(false))
  permissions.request.mockRejectedValueOnce(Error('denied'))
  await click('#everywhere')
  await vi.waitFor(() => expect(text()).toContain('Could not change website access'))
  await click('[aria-label="Back to casting"]')
  expect(text()).toContain('Add a TV')
})

it('opens Android settings in a full tab for the permission request', async () => {
  const { runtime, close } = await popup()
  android.mockResolvedValue(true)
  await click('[aria-label="Settings"]')
  await click('#everywhere')
  await vi.waitFor(() => expect(close).toHaveBeenCalledOnce())
  expect(runtime.openOptionsPage).toHaveBeenCalledOnce()
})

it('displays the phone challenge, handles refusal and reconnects after approval', async () => {
  const { runtime, bridge } = await popup()
  android.mockResolvedValue(true)
  await bridge.onMessage.emit({ t: 'stopped' })
  link.mockRejectedValueOnce(Error('refused'))
  await click('section button')
  await vi.waitFor(() => expect(text()).toContain('app refused'))
  const approval = Promise.withResolvers<void>()
  link.mockImplementationOnce(show => { show('123456'); return approval.promise })
  await click('section button')
  expect(el('output').innerText).toBe('123 456')
  expect(el('section button').hasAttribute('disabled')).toBe(true)
  approval.resolve()
  await vi.waitFor(() => expect(runtime.connect).toHaveBeenCalledTimes(2))
  expect(bridge.disconnect).toHaveBeenCalledOnce()
})

it('boots the toolbar, picks the largest frame and closes only on successful cast', async () => {
  const { bridge, scripting, close } = browser(true)
  const cast = vi.fn().mockReturnValueOnce(false).mockReturnValueOnce(true)
  vi.stubGlobal('buboCastSize', () => 200)
  vi.stubGlobal('buboCast', cast)
  scripting.executeScript.mockImplementation(async ({ files, func, args }) => {
    if (files) return []
    if (!args) return [{ frameId: 2, result: 50 }, { frameId: 7, result: func() }, { frameId: 3, result: 0 }]
    return [{ result: func(...args) }]
  })
  const main = document.createElement('main')
  document.body.append(main)
  await import('../entrypoints/popup/main')
  await bridge.onMessage.emit({ t: 'tvs', tvs: [living, office] })
  await vi.waitFor(() => expect(el('#cast')).toBeTruthy())
  expect(el('.destination').innerText).toContain('Office')
  expect(scripting.executeScript).toHaveBeenCalledWith({ target: { tabId: 21, allFrames: true }, files: ['cast.js'] })
  scripting.executeScript.mockRejectedValueOnce(Error('frame detached'))
  await click('#cast')
  await vi.waitFor(() => expect(text()).toContain('open Bubo again'))
  await click('#cast')
  expect(close).not.toHaveBeenCalled()
  expect(scripting.executeScript).toHaveBeenLastCalledWith(expect.objectContaining({ target: { tabId: 21, frameIds: [7] } }))
  expect(cast).toHaveBeenCalledWith(undefined, undefined, office)
  await click('#cast')
  await vi.waitFor(() => expect(close).toHaveBeenCalledOnce())
  main.remove()
})

it('explains Nightglass on a computer only', async () => {
  const { bridge } = await popup()
  await vi.waitFor(() => expect(el('#nightglass')).toBeTruthy())
  const details = el('#nightglass').closest('details')!
  details.open = true
  await vi.waitFor(() => expect(bridge.postMessage).toHaveBeenLastCalledWith({ t: 'nightglass' }))
  await bridge.onMessage.emit({ t: 'nightglass', addresses: [], code: '12345678' })
  expect(text()).toContain('Connect to a network first')
  await bridge.onMessage.emit({ t: 'nightglass', addresses: ['192.168.1.5', '10.0.0.5'], code: '12345678' })
  expect(text()).toContain('192.168.1.5 or 10.0.0.5')
  expect(text()).toContain('1234 5678')
  details.open = false
  await tick()
  await unmount(component!)
  android.mockResolvedValue(true)
  component = mount(Popup, { target: document.body })
  await tick()
  await tick()
  expect(el('#nightglass')).toBeNull()
})
