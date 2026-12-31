import { afterEach, expect, it, vi } from 'vitest'
import { userEvent } from 'vitest/browser'

afterEach(() => {
  document.body.replaceChildren()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

it('offers the site its original presentation and remote playback when Bubo declines', async () => {
  class Presentation {
    start() { return Promise.resolve('started') }
    getAvailability() { return Promise.resolve({ value: false }) }
  }
  class Remote {
    prompt() { return Promise.resolve('prompted') }
  }
  const remote = new Remote()
  vi.stubGlobal('PresentationRequest', Presentation)
  vi.stubGlobal('RemotePlayback', Remote)
  vi.spyOn(HTMLMediaElement.prototype, 'remote', 'get').mockReturnValue(remote as unknown as RemotePlayback)
  vi.stubGlobal('defineUnlistedScript', (main: () => void) => ({ main }))
  const { default: run } = await import('../entrypoints/hook')
  run.main()
  const presentation = new Presentation()
  expect((await presentation.getAvailability()).value).toBe(true)
  expect(await presentation.start()).toBe('started')

  const video = document.createElement('video')
  document.body.append(video)
  const available = vi.fn()
  const id = await video.remote.watchAvailability(available)
  expect(available).toHaveBeenCalledWith(true)
  await video.remote.cancelWatchAvailability(id)
  const ask = vi.fn((event: Event) => event.preventDefault())
  video.addEventListener('bubo-ask', ask)
  const prompt = video.remote.prompt()
  expect(ask).toHaveBeenCalledOnce()
  document.dispatchEvent(new CustomEvent('bubo-answer', { detail: 'other' }))
  await expect(prompt).resolves.toBe('prompted')
  const dismissed = video.remote.prompt()
  document.dispatchEvent(new CustomEvent('bubo-answer', { detail: 'ours' }))
  await expect(dismissed).rejects.toMatchObject({ name: 'AbortError' })
  video.remove()
  await expect(remote.prompt()).resolves.toBe('prompted')
})

it('offers Cast for a playing video and rejects synthetic clicks', async () => {
  const video = document.createElement('video')
  const cast = vi.fn()
  const paused = vi.spyOn(video, 'paused', 'get').mockReturnValue(false)
  vi.spyOn(video, 'getBoundingClientRect').mockReturnValue(new DOMRect(50, 50, 320, 240))
  const roots = vi.spyOn(Element.prototype, 'attachShadow')
  vi.stubGlobal('buboCastBest', () => video)
  vi.stubGlobal('buboCast', cast)
  vi.stubGlobal('buboCastScale', () => 1)
  vi.stubGlobal('defineUnlistedScript', (main: () => void) => ({ main }))
  const { default: run } = await import('../entrypoints/button')
  run.main()
  run.main()
  video.dispatchEvent(new Event('playing'))
  const move = (stamp: number) => dispatchEvent(Object.defineProperty(new PointerEvent('pointermove'), 'timeStamp', { value: stamp }))
  move(500)
  move(510)
  const host = document.querySelector<HTMLElement>('bubo-button')!
  expect(host.shadowRoot).toBeNull()
  const root = roots.mock.results[0]!.value as ShadowRoot
  root.querySelector('button')!.click()
  expect(cast).not.toHaveBeenCalled()
  await userEvent.click(host)
  expect(cast).toHaveBeenCalledOnce()
  expect(host.isConnected).toBe(false)
  paused.mockReturnValue(true)
  move(10000)
  expect(document.querySelector('bubo-button')).toBeNull()
})
