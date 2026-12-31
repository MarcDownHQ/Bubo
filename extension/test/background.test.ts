import { afterEach, expect, it, vi } from 'vitest'
import type { Reply } from '../lib/messages'
import { everywhere } from '../lib/messages'
import { event, port } from './chrome'

const { connect } = vi.hoisted(() => ({ connect: vi.fn() }))
vi.mock('../lib/companion', () => ({ connect }))

async function background() {
  const helper = { send: vi.fn(), close: vi.fn() }
  connect.mockResolvedValue(helper)
  const runtime = {
    id: 'bubo',
    getURL: () => 'chrome-extension://bubo/',
    onConnect: event<[ReturnType<typeof port>]>(),
    onInstalled: event<[]>(),
    onMessage: event<[unknown, { id: string }]>(),
    openOptionsPage: vi.fn(),
  }
  const permissions = { contains: vi.fn(), onAdded: event<[]>(), onRemoved: event<[]>() }
  const scripting = {
    getRegisteredContentScripts: vi.fn(),
    unregisterContentScripts: vi.fn(),
    registerContentScripts: vi.fn(),
  }
  vi.stubGlobal('chrome', { runtime, permissions, scripting })
  vi.stubGlobal('defineBackground', (main: () => void) => ({ main }))
  const { default: run } = await import('../entrypoints/background')
  run.main()
  const attach = async (target = port()) => {
    await runtime.onConnect.emit(target)
    return target
  }
  const reply = (message: Reply) => connect.mock.calls.at(-1)![0](message)
  return { helper, runtime, permissions, scripting, attach, reply }
}

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.resetAllMocks()
})

it('shares discovery but confines pairing and playback to their respective ports', async () => {
  vi.useFakeTimers()
  const { helper, attach, reply } = await background()
  await attach(port('https://unrelated.test/', 'other'))
  expect(connect).not.toHaveBeenCalled()
  const owner = await attach()
  const page = await attach()
  const popup = await attach(port('chrome-extension://bubo/popup.html'))
  expect(connect).toHaveBeenCalledOnce()
  await popup.onMessage.emit({ t: 'pair', id: 'tv' })
  await page.onMessage.emit({ t: 'pair', id: 'other' })
  await page.onMessage.emit({ t: 'code', code: '123456' })
  await owner.onMessage.emit({ t: 'start', tv: 'tv' })
  await page.onMessage.emit({ t: 'pause' })
  await page.onMessage.emit({ t: 'start', tv: 'tv' })
  expect(page.postMessage).toHaveBeenCalledWith({ t: 'stopped', reason: 'busy' })
  await page.onMessage.emit({ t: 'list' })
  expect(helper.send.mock.calls.flat()).toEqual([{ t: 'pair', id: 'tv' }, { t: 'start', tv: 'tv' }, { t: 'list' }])
  reply({ t: 'ready' })
  reply({ t: 'confirm' })
  reply({ t: 'tvs', tvs: [] })
  expect(owner.postMessage.mock.calls.flat()).toEqual([{ t: 'ready' }, { t: 'tvs', tvs: [] }])
  expect(popup.postMessage.mock.calls.flat()).toEqual([{ t: 'confirm' }, { t: 'tvs', tvs: [] }])
  expect(page.postMessage).toHaveBeenLastCalledWith({ t: 'tvs', tvs: [] })
  await popup.onDisconnect.emit()
  expect(helper.send).toHaveBeenLastCalledWith({ t: 'cancel' })
  await vi.advanceTimersByTimeAsync(2000)
  expect(helper.close).not.toHaveBeenCalled()
  await owner.onDisconnect.emit()
  expect(helper.send).toHaveBeenLastCalledWith({ t: 'stop' })
  await page.onDisconnect.emit()
  await vi.advanceTimersByTimeAsync(2000)
  expect(helper.close).toHaveBeenCalledOnce()
})

it('releases ownership after stop and ignores stale disconnections', async () => {
  const { attach, helper, reply } = await background()
  const first = await attach()
  const second = await attach()
  await first.onMessage.emit({ t: 'start', tv: 'one' })
  reply({ t: 'stopped', reason: 'ended' })
  await second.onMessage.emit({ t: 'start', tv: 'two' })
  expect(helper.send).toHaveBeenLastCalledWith({ t: 'start', tv: 'two' })
  const lost = connect.mock.calls[0]![1]
  first.postMessage.mockImplementation(() => { throw Error('detached') })
  lost()
  expect(second.postMessage).toHaveBeenCalledWith({ t: 'stopped', reason: 'helper' })
  const third = await attach()
  lost()
  expect(third.postMessage).not.toHaveBeenCalled()
})

it.each(['identity', 'missing'])('reports connection loss on %s', async reason => {
  const { attach } = await background()
  connect.mockRejectedValueOnce(Error(reason))
  const page = await attach()
  expect(page.postMessage).toHaveBeenCalledWith({ t: 'stopped', reason: reason === 'identity' ? reason : 'helper' })
})

it('registers website scripts only with permission and removes stale registrations', async () => {
  const { permissions, scripting, runtime } = await background()
  permissions.contains.mockResolvedValueOnce(false).mockResolvedValueOnce(true).mockResolvedValueOnce(false)
  scripting.getRegisteredContentScripts.mockResolvedValueOnce([]).mockResolvedValueOnce([])
    .mockResolvedValueOnce([{ id: 'hook' }, { id: 'cast' }])
  await runtime.onInstalled.emit()
  await permissions.onAdded.emit()
  await permissions.onRemoved.emit()
  await vi.waitFor(() => expect(scripting.unregisterContentScripts).toHaveBeenCalledWith({ ids: ['hook', 'cast'] }))
  expect(permissions.contains).toHaveBeenCalledWith(everywhere)
  expect(scripting.registerContentScripts).toHaveBeenCalledOnce()
  const where = { matches: everywhere.origins, allFrames: true, matchOriginAsFallback: true, runAt: 'document_start' }
  expect(scripting.registerContentScripts).toHaveBeenCalledWith([
    { ...where, id: 'hook', js: ['hook.js'], world: 'MAIN' },
    { ...where, id: 'cast', js: ['cast.js', 'button.js'] },
  ])
  await runtime.onMessage.emit({ open: 'settings' }, { id: 'other' })
  expect(runtime.openOptionsPage).not.toHaveBeenCalled()
  await runtime.onMessage.emit({ open: 'settings' }, { id: 'bubo' })
  expect(runtime.openOptionsPage).toHaveBeenCalledOnce()
})

it('shows the Nightglass code only to the page that asked for it', async () => {
  const { attach, helper, reply } = await background()
  const page = await attach()
  const popup = await attach(port('chrome-extension://bubo/popup.html'))
  await page.onMessage.emit({ t: 'nightglass' })
  expect(helper.send).not.toHaveBeenCalled()
  await popup.onMessage.emit({ t: 'nightglass' })
  expect(helper.send).toHaveBeenCalledWith({ t: 'nightglass' })
  const answer = { t: 'nightglass', addresses: ['192.168.1.5'], code: '12345678' } as const
  reply({ ...answer, addresses: [...answer.addresses] })
  expect(popup.postMessage).toHaveBeenCalledWith(answer)
  expect(page.postMessage).not.toHaveBeenCalled()
})
