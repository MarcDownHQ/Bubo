import '../worker.js'
export default defineBackground(() => {
  chrome.runtime.onMessage.addListener((message, sender) => {
    if (sender.id === chrome.runtime.id && message?.open === 'settings') void chrome.runtime.openOptionsPage()
  })
})
