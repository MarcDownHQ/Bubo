import { defineConfig, presetWind3 } from 'unocss'

export default defineConfig({
  presets: [presetWind3()],
  shortcuts: {
    row: 'flex items-center gap-3',
    stack: 'grid gap-3',
    spread: 'row justify-between',
  }
})
