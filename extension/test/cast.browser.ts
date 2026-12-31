import { tick } from 'svelte'
import { afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { userEvent } from 'vitest/browser'
import { port } from './chrome'

const { start } = vi.hoisted(() => ({ start: vi.fn() }))
vi.mock('../lib/capture', () => ({ capture: { start } }))

const tv = { name: 'Living room', id: 'one', paired: true, online: true }
const sendMessage = vi.fn(), save = vi.fn()
const ports: ReturnType<typeof port>[] = []
const current = () => ports.at(-1)!
const rootFor = new WeakMap<Element, ShadowRoot>()
const panel = () => document.querySelector<HTMLElement>('bubo-panel')!
const content = () => rootFor.get(panel())!
const status = () => content().querySelector('[role=status]')?.textContent
const capture = {
  keyframe: vi.fn(), fill: vi.fn(), volume: vi.fn(), quality: vi.fn(), hold: vi.fn(), stop: vi.fn(), now: () => 10e6,
  stats: { captured: 20, skipped: 1 }, spec: { video: { width: 720, height: 480 } },
}

function video(width: number, height: number, paused = false) {
  const element = document.createElement('video')
  vi.spyOn(element, 'readyState', 'get').mockReturnValue(4)
  vi.spyOn(element, 'duration', 'get').mockReturnValue(100)
  vi.spyOn(element, 'paused', 'get').mockReturnValue(paused)
  vi.spyOn(element, 'getBoundingClientRect').mockReturnValue(new DOMRect(10, 10, width, height))
  vi.spyOn(element, 'pause').mockImplementation(() => {})
  vi.spyOn(element, 'play').mockResolvedValue()
  document.body.append(element)
  return element
}

let time = 0
let visible: (shown: boolean) => void
let activated = true

beforeAll(async () => {
  const attach = Element.prototype.attachShadow
  vi.spyOn(Element.prototype, 'attachShadow').mockImplementation(function (this: Element, init) {
    const root = attach.call(this, init)
    rootFor.set(this, root)
    return root
  })
  vi.stubGlobal('chrome', {
    runtime: { connect: () => { const p = port(); ports.push(p); return p }, sendMessage },
    storage: { local: { set: save } },
    dom: { openOrClosedShadowRoot: (host: Element) => rootFor.get(host) },
  })
  vi.stubGlobal('IntersectionObserver', class {
    constructor(callback: (entries: object[]) => void) {
      visible = shown => callback([{ isVisible: shown, intersectionRatio: shown ? 1 : 0 }])
    }
    observe() { visible(true) }
    disconnect() {}
  })
  vi.spyOn(navigator.userActivation, 'isActive', 'get').mockImplementation(() => activated)
  vi.spyOn(performance, 'now').mockImplementation(() => time)
  vi.stubGlobal('defineUnlistedScript', (main: () => void) => ({ main }))
  const { default: run } = await import('../entrypoints/cast')
  run.main()
  run.main()
})

beforeEach(() => {
  activated = true
  ports.length = 0
  start.mockResolvedValue(capture)
})

afterEach(() => {
  window.dispatchEvent(new Event('pagehide'))
  document.body.replaceChildren()
  vi.useRealTimers()
  vi.clearAllMocks()
})

async function click(label: string, elapsed = 350) {
  time += elapsed
  const control = label === 'volume'
    ? content().querySelector('input')!
    : [...content().querySelectorAll('button')].find(button => button.textContent?.includes(label))!
  const box = control.getBoundingClientRect()
  const origin = panel().getBoundingClientRect()
  const position = {
    x: box.left - origin.left + box.width * (label === 'volume' ? .8 : .5),
    y: box.top - origin.top + box.height * .5,
  }
  await userEvent.click(panel(), { position })
  await tick()
}

function ask(element: Element) {
  return element.dispatchEvent(new CustomEvent('bubo-ask', { bubbles: true, composed: true, cancelable: true }))
}

it('ranks playing video over larger paused video including closed shadow roots', async () => {
  expect(buboCast!()).toBe(false)
  const host = document.createElement('div')
  document.body.append(host)
  const shadow = host.attachShadow({ mode: 'closed' })
  const large = video(1000, 800, true)
  const playing = video(400, 200)
  shadow.append(playing)
  video(100, 100)
  expect(buboCastBest()).toBe(playing)
  expect(buboCastSize!()).toBe(400 * 200 * 100)
  host.remove()
  expect(buboCastBest()).toBe(large)
  expect(buboCastSize!()).toBe(800000)
})

it('requires activation, visibility and a trusted click before using another receiver', async () => {
  const source = video(300, 300)
  activated = false
  expect(ask(source)).toBe(true)
  expect(ports).toHaveLength(0)
  activated = true
  const answer = vi.fn()
  document.addEventListener('bubo-answer', answer, { once: true })
  expect(ask(source)).toBe(false)
  expect(current().postMessage).toHaveBeenCalledWith({ t: 'list' })
  expect(status()).toContain('Looking')
  expect(buboCastBest()).toBeNull()
  await current().onMessage.emit({ t: 'tvs', tvs: [] })
  expect(status()).toContain('No TV')
  await click('Cancel', 50)
  expect(answer).not.toHaveBeenCalled()
  visible(false)
  await click('Cancel')
  expect(answer).not.toHaveBeenCalled()
  visible(true)
  time += 350
  content().querySelector('button')!.click()
  expect(answer).not.toHaveBeenCalled()
  await click('Chromecast')
  expect(answer.mock.calls[0]![0].detail).toBe('other')
  expect(current().disconnect).toHaveBeenCalledOnce()
  expect(panel()).toBeNull()
})

it('routes missing companion and unpaired receivers to settings', async () => {
  video(300, 300)
  buboCast!()
  await current().onDisconnect.emit()
  expect(status()).toContain('not running')
  await click('Set up Bubo')
  expect(sendMessage).toHaveBeenCalledWith({ open: 'settings' })
  buboCast!()
  await current().onMessage.emit({ t: 'tvs', tvs: [] })
  await click('Add a TV')
  expect(sendMessage).toHaveBeenCalledTimes(2)
  buboCast!()
  await click('Cancel')
  expect(panel()).toBeNull()
})

it('casts only after choosing a paired TV and only forwards frames when ready', async () => {
  const source = video(400, 300, true)
  buboCast!()
  const picker = current()
  await picker.onMessage.emit({ t: 'tvs', tvs: [{ ...tv, online: false }] })
  expect(content().textContent).toContain('last known address')
  await click(tv.name)
  const link = current()
  expect(picker.disconnect).toHaveBeenCalledOnce()
  expect(start).toHaveBeenCalledWith(source, expect.any(Object), false)
  expect(link.postMessage).toHaveBeenCalledWith({ t: 'start', tv: tv.id, spec: capture.spec })
  expect(status()).toBe('Connecting')
  const { send } = start.mock.calls[0]![1]
  send('a', false, 1, new Uint8Array([0]))
  expect(link.postMessage).toHaveBeenCalledOnce()
  await link.onMessage.emit({ t: 'ready' })
  expect(source.muted).toBe(true)
  expect(source.play).toHaveBeenCalledOnce()
  expect(save).toHaveBeenCalledWith({ lastTv: tv.id })
  send('v', true, 2, new Uint8Array([0, 1, 2]))
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'v', k: true, p: 2, d: 'AAEC' })
  const fallback = Object.assign(new Uint8Array([3, 4]), { toBase64: undefined })
  send('a', false, 3, fallback)
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'a', k: false, p: 3, d: 'AwQ=' })
  expect(buboCast!(source)).toBe(false)
  expect(ask(source)).toBe(false)
  await link.onMessage.emit({ t: 'keyframe' })
  expect(capture.keyframe).toHaveBeenCalledTimes(2)
  await link.onMessage.emit({ t: 'slow' })
  expect(capture.quality).toHaveBeenLastCalledWith(false)
  time += 16000
  await link.onMessage.emit({ t: 'state', state: 'playing', position: 8e6, volume: .25 })
  expect(status()).toContain('2.0 s behind')
  expect(JSON.parse(buboCastState!)).toMatchObject({ late: 2, volume: .25, captured: 20 })
  expect(capture.quality).toHaveBeenLastCalledWith(true)
  expect(content().querySelector('input')!.valueAsNumber).toBe(.25)
  await click('volume')
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'volume', level: expect.any(Number) })
  await click('Stop')
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'stop' })
  expect(capture.stop).toHaveBeenCalledOnce()
  expect(source.muted).toBe(false)
  expect(panel()).toBeNull()
})

it('mirrors remote controls, clamps seeks and holds capture while paused', async () => {
  const source = video(400, 300)
  buboCast!(source, undefined, tv)
  await tick()
  const link = current()
  await link.onMessage.emit({ t: 'ready' })
  source.muted = false
  source.dispatchEvent(new Event('volumechange'))
  expect(source.muted).toBe(true)
  await link.onMessage.emit({ t: 'control', action: 'seek', by: 300 })
  expect(source.currentTime).toBe(99)
  await link.onMessage.emit({ t: 'control', action: 'seek', by: -300 })
  expect(source.currentTime).toBe(0)
  await link.onMessage.emit({ t: 'control', action: 'toggle' })
  expect(source.pause).toHaveBeenCalledOnce()
  source.dispatchEvent(new Event('pause'))
  expect(capture.hold).toHaveBeenLastCalledWith(true)
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'pause' })
  await link.onMessage.emit({ t: 'control', action: 'play' })
  expect(source.play).toHaveBeenCalledOnce()
  source.dispatchEvent(new Event('play'))
  expect(capture.hold).toHaveBeenLastCalledWith(false)
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'resume' })
  await link.onMessage.emit({ t: 'state', state: 'paused', position: 0, volume: .25 })
  expect(status()).toBe('Paused')
  await link.onMessage.emit({ t: 'state', state: 'buffering', position: 0, volume: .25 })
  expect(status()).toBe('Loading')
  window.dispatchEvent(new Event('pagehide'))
  expect(source.muted).toBe(false)
  expect(link.postMessage).toHaveBeenLastCalledWith({ t: 'stop' })
})

it('collapses the controller after inactivity and restores it when pressed', async () => {
  const source = video(400, 300)
  buboCast!(source, undefined, tv)
  await tick()
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  await current().onMessage.emit({ t: 'ready' })
  vi.advanceTimersByTime(4500)
  content().querySelector('[role=dialog]')!.dispatchEvent(new Event('pointermove'))
  vi.advanceTimersByTime(1000)
  expect(status()).toBe('Playing on the TV')
  vi.advanceTimersByTime(4000)
  vi.useRealTimers()
  expect(content().querySelector('.chip')).toBeTruthy()
  await click('On Living room')
  expect(status()).toBe('Playing on the TV')
})

it('can retry a lost connection and open setup after helper disconnection', async () => {
  const source = video(400, 300)
  buboCast!(source, undefined, tv)
  await tick()
  const first = current()
  await first.onMessage.emit({ t: 'stopped', reason: 'lost' })
  expect(content().textContent).toContain('connection to the TV was lost')
  await click('Try again')
  expect(start).toHaveBeenCalledTimes(2)
  await first.onDisconnect.emit()
  expect(status()).toBe('Connecting')
  await current().onDisconnect.emit()
  await click('Set up Bubo')
  expect(sendMessage).toHaveBeenCalledWith({ open: 'settings' })
  expect(panel()).toBeNull()
})

it('stops a late capture result if the page closes during setup', async () => {
  const source = video(400, 300)
  const pending = Promise.withResolvers<typeof capture>()
  start.mockReturnValueOnce(pending.promise)
  buboCast!(source, undefined, tv)
  window.dispatchEvent(new Event('pagehide'))
  pending.resolve(capture)
  await tick()
  expect(capture.stop).toHaveBeenCalledOnce()
  expect(current().postMessage.mock.calls.flat()).toEqual([{ t: 'stop' }])
})

it('explains unavailable capture and restores the video when protected playback begins', async () => {
  const source = video(400, 300)
  start.mockRejectedValueOnce('blocked')
  buboCast!(source, undefined, tv)
  await tick()
  expect(content().textContent).toContain('does not allow')
  await click('Close')
  buboCast!(source, undefined, tv)
  await tick()
  await current().onMessage.emit({ t: 'ready' })
  source.dispatchEvent(new Event('encrypted'))
  expect(source.muted).toBe(false)
  expect(content().textContent).toContain('protected')
  await click('Close')
  expect(panel()).toBeNull()
})

it('stops immediately on a replacement source and allows the last second of media to drain on end', async () => {
  const source = video(400, 300)
  buboCast!(source, undefined, tv)
  await tick()
  source.dispatchEvent(new Event('emptied'))
  expect(content().textContent).toContain('switched to another video')
  expect(capture.stop).toHaveBeenCalledOnce()
  await click('Close')
  buboCast!(source, undefined, tv)
  await tick()
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  source.dispatchEvent(new Event('ended'))
  vi.advanceTimersByTime(999)
  expect(capture.stop).toHaveBeenCalledOnce()
  vi.advanceTimersByTime(1)
  expect(capture.stop).toHaveBeenCalledTimes(2)
  expect(content().textContent).toContain('video ended')
  vi.advanceTimersByTime(1500)
  expect(current().disconnect).toHaveBeenCalledOnce()
  vi.useRealTimers()
  await click('Close')
})

it('keeps a Nightglass cast steady and explains what to open', async () => {
  const element = video(800, 600)
  expect(buboCast!(element, undefined, { ...tv, id: 'nightglass', name: 'Nightglass' })).toBe(true)
  await vi.waitFor(() => expect(current().postMessage).toHaveBeenCalledWith(expect.objectContaining({ t: 'start', tv: 'nightglass' })))
  expect(start).toHaveBeenLastCalledWith(element, expect.anything(), true)
  await current().onMessage.emit({ t: 'ready' })
  await current().onMessage.emit({ t: 'fill' })
  expect(capture.fill).toHaveBeenCalledOnce()
  await current().onMessage.emit({ t: 'state', state: 'waiting', volume: 1, position: 0 })
  await tick()
  expect(status()).toBe('Open the Bubo Cast channel in Nightglass on the TV.')
  await current().onMessage.emit({ t: 'state', state: 'playing', volume: 1, position: 0 })
  await tick()
  expect(status()).toBe('Playing')
  await click('volume')
  expect(capture.volume).toHaveBeenCalled()
})
