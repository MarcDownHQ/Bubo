import { defineConfig } from 'wxt'
import UnoCSS from 'unocss/vite'

export default defineConfig({
  modules: ['@wxt-dev/module-svelte'],
  vite: () => ({ plugins: [UnoCSS()] }),
  manifest: {
    name: 'Bubo',
    description: 'Play the video you are watching on your own TV. Only that video, only over your network.',
    minimum_chrome_version: '130',
    key: 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA1D2X4xjJ93oMZianBksx8oIdV+0FZ9TghYwBYAmqug1dDDAWMJR28nizL8J006/z4FQDHlIWjI5wnH5wp/D3lNSqELVMiFhynvMa36wbAr35ve5z0FV38Y+2X7Dag6cWIGPu9WOxE0ra15FD+AGjyaT6mdT5DPlb7gar19CyZ3+pyiZYBKtFJVhucsS3x3VaU4h3OGvEd6f/2EpdKItiTU+Q/n3CmnWeBFwNgivlU6j/vz4oibIibcrNH2TrgsexO4lekvJZndCG8z6h845/e10ervhROhRVoLBVoNtv/cDSAt2hoIuzQSRHIndt2oqM8SVJlw40Mo6Za/pFg3Y6uwIDAQAB',
    icons: { 16:'icon16.png', 32:'icon32.png', 48:'icon48.png', 128:'icon.png' },
    options_ui: { page:'popup.html', open_in_tab:true },
    permissions: ['activeTab', 'scripting', 'storage', 'nativeMessaging'],
    host_permissions: ['http://127.0.0.1:46981/*'],
    optional_host_permissions: ['http://*/*', 'https://*/*']
  }
})
