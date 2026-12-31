import { svelte } from '@sveltejs/vite-plugin-svelte'
import { playwright } from '@vitest/browser-playwright'
import UnoCSS from 'unocss/vite'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  test: {
    projects: [
      {
        test: { name: 'node', include: ['test/*.test.ts'] },
      },
      {
        plugins: [svelte(), UnoCSS()],
        test: {
          name: 'browser',
          include: ['test/*.browser.ts'],
          browser: {
            enabled: true,
            headless: true,
            provider: playwright({ launchOptions: { channel: 'chromium' } }),
            instances: [{ browser: 'chromium' }],
          },
        },
      },
    ],
    coverage: {
      provider: 'v8',
      include: ['entrypoints/**/*.{ts,svelte}', 'lib/**/*.{ts,svelte}', '*.config.ts'],
      exclude: ['**/*.d.ts'],
      reporter: ['json-summary', 'text'],
      reportsDirectory: '../build/coverage/extension',
    },
  },
})
