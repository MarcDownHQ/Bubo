import { createGenerator } from 'unocss'
import { expect, it } from 'vitest'
import settings from '../wxt.config'
import styles from '../uno.config'

it('keeps access to pages optional and limits permanent access to the companion', async () => {
  expect(settings.manifest).toMatchObject({
    permissions: ['activeTab', 'scripting', 'storage', 'nativeMessaging'],
    host_permissions: ['http://127.0.0.1:46981/*'],
    optional_host_permissions: ['http://*/*', 'https://*/*'],
  })
  const vite = await settings.vite?.({ command: 'build', mode: 'production', browser: 'chrome', manifestVersion: 3 })
  expect(vite?.plugins?.flat()).toContainEqual(expect.objectContaining({ name: 'unocss:config' }))
})

it('generates the popup layout including the nested row shortcut', async () => {
  const uno = await createGenerator(styles)
  const { css } = await uno.generate('spread stack')
  expect(css).toContain('display:grid')
  expect(css).toContain('display:flex')
  expect(css).toContain('justify-content:space-between')
})
