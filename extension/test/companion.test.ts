import { afterEach, expect, it, vi } from 'vitest'
import { android } from '../lib/companion'

afterEach(() => vi.unstubAllGlobals())

it.each(['android', 'linux', 'win', 'mac'])('selects the companion for %s', async os => {
  vi.stubGlobal('chrome', { runtime: { getPlatformInfo: async () => ({ os }) } })
  expect(await android()).toBe(os === 'android')
})
