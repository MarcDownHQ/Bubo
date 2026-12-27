export default defineUnlistedScript(() => {
  if (globalThis.elementCastButton) return
  globalThis.elementCastButton = true
  const SHOWN_MS = 3000
  let node: HTMLElement | null = null, timer: ReturnType<typeof setTimeout>
  const hide = () => { node?.remove(); node = null }
  const place = () => {
    const video = globalThis.elementCastBest()
    if (!video || video.paused) return hide()
    if (!node) {
      node = document.createElement('element-cast-button')
      node.popover = 'manual'
      const button = document.createElement('button')
      button.textContent = 'Cast'
      button.title = 'Play this video on your TV'
      button.style.cssText = 'all:initial;font:600 15px system-ui,sans-serif;color:#fff;background:#5d47dc;border-radius:22px;padding:0 16px;min-height:44px;cursor:pointer'
      button.addEventListener('click', event => {
        event.stopPropagation()
        if (!event.isTrusted) return
        hide()
        globalThis.elementCast?.()
      })
      node.attachShadow({mode:'closed'}).append(button)
      document.documentElement.append(node)
    }
    const {top, right} = video.getBoundingClientRect()
    const scale = globalThis.elementCastScale()
    node.style.cssText = `all:initial;position:fixed;zoom:${scale};inset:${Math.max(8, top / scale + 12)}px ${Math.max(8, (innerWidth - right) / scale + 12)}px auto auto;border:0;padding:0;background:none`
    if (!node.matches(':popover-open')) node.showPopover()
    clearTimeout(timer)
    timer = setTimeout(hide, SHOWN_MS)
  }
  let last = 0
  const moved = (event: Event) => {
    if (event.timeStamp - last < 300) return
    last = event.timeStamp
    place()
  }
  for (const kind of ['pointermove', 'pointerdown']) addEventListener(kind, moved, {capture:true, passive:true})
  addEventListener('playing', () => setTimeout(place, 200), true)
})
