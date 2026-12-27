import { resolve } from 'node:path'
import { defineConfig } from 'wxt'
import UnoCSS from 'unocss/vite'
import original from './manifest.json'

const { name, description, minimum_chrome_version, key, icons, host_permissions, optional_host_permissions, action, options_ui } = original

export default defineConfig({
  modules: ['@wxt-dev/module-svelte'],
  vite: () => ({ plugins: [UnoCSS()] }),
  manifest: {
    name, description, minimum_chrome_version, key, icons, action, options_ui,
    permissions: ['activeTab', 'scripting', 'storage', 'nativeMessaging'],
    host_permissions, optional_host_permissions
  },
  hooks: {
    'build:publicAssets'(_, files) {
      for (const relativeDest of [...Object.values(icons), 'capture.js', 'content.js', 'words.js', 'button.js', 'hook.js']) {
        files.push({ relativeDest, absoluteSrc: resolve(relativeDest) })
      }
    }
  }
})
