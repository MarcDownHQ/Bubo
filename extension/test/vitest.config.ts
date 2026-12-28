import { svelte } from '@sveltejs/vite-plugin-svelte'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [svelte()],
  test: {
    coverage: {
      provider: 'v8',
      include: ['entrypoints/**/*.{ts,svelte}', 'lib/**/*.{ts,svelte}', '*.config.ts'],
      exclude: ['**/*.d.ts'],
      reporter: ['json-summary', 'text'],
      reportsDirectory: '../build/coverage/extension',
    },
  },
})
