import { mount, unmount } from 'svelte'
import { capture as source } from '../lib/capture'
import { words } from '../lib/words'
import { NIGHTGLASS, type Tv, type Request, type Reply } from '../lib/messages'
import Panel, { type Action, type Model } from '../lib/Panel.svelte'
import css from '../lib/panel.css?inline'

export default defineUnlistedScript(() => {
  if (globalThis.buboCast) return
  const port = () => chrome.runtime.connect({name:'cast'})
  const MIN_AREA = 40000, BETTER_AFTER = 15000, SHRINK_AFTER = 5000, SEEN_MS = 300
  let panel: (() => void) | null = null
  let active = false

  const area = (video: HTMLVideoElement) => {
    const {width, height, bottom, right} = video.getBoundingClientRect()
    return bottom > 0 && right > 0 ? width * height : 0
  }
  function videos(root: Document | ShadowRoot = document): HTMLVideoElement[] {
    const found = [...root.querySelectorAll('video')]
    for (const host of root.querySelectorAll('*')) {
      const shadow = host instanceof HTMLElement && chrome.dom?.openOrClosedShadowRoot(host)
      if (shadow) found.push(...videos(shadow))
    }
    return found
  }
  const best = () => videos().filter(video => video.readyState > 1 && area(video) >= MIN_AREA)
    .sort((a, b) => Number(a.paused) - Number(b.paused) || area(b) - area(a))[0]

  globalThis.buboCastScale = () => matchMedia('(pointer:coarse)').matches ? Math.max(1, innerWidth / screen.width) : 1

  function draw(model: Model) {
    const old = panel
    const host = document.createElement('bubo-panel')
    host.popover = 'manual'
    const scale = globalThis.buboCastScale()
    host.style.cssText = `all:initial;zoom:${scale};position:fixed;inset:auto 0 max(16px,env(safe-area-inset-bottom)) 0;margin:auto;padding:0;border:0;background:none;width:${Math.min(380, innerWidth / scale - 24)}px;opacity:1!important;visibility:visible!important`
    const root = host.attachShadow({mode:'closed'})
    const style = document.createElement('style')
    style.textContent = css
    root.append(style)
    let shownSince = Infinity
    const component = mount(Panel, {target:root, props:{model, visible:() => performance.now() - shownSince > SEEN_MS}})
    const box = root.querySelector<HTMLElement>('[role="dialog"]')!
    for (const kind of ['keydown', 'keyup', 'keypress', 'click', 'pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend'])
      root.addEventListener(kind, event => event.stopPropagation())
    if (model.interacted) for (const kind of ['pointermove', 'pointerdown', 'focusin', 'keydown'])
      box.addEventListener(kind, model.interacted)
    document.documentElement.append(host)
    host.showPopover()
    const sight = new IntersectionObserver(entries => {
      const entry = entries.at(-1)
      shownSince = entry?.isVisible && entry.intersectionRatio >= .9 ? Math.min(shownSince, performance.now()) : Infinity
    }, {threshold:[.9, 1], trackVisibility:true, delay:100})
    sight.observe(box)
    panel = () => {
      sight.disconnect()
      void unmount(component)
      host.remove()
    }
    old?.()
    return component
  }

  const close = () => { panel?.(); panel = null }
  const settings = () => { void chrome.runtime.sendMessage({open:'settings'}); close() }

  function tell(reason: string, again?: () => void) {
    const actions: Action[] = []
    if (again) actions.push({label:'Try again', run:again, primary:true})
    if (reason === 'helper') actions.push({label:'Set up Bubo', run:settings, primary:true})
    actions.push({label:'Close', run:close})
    draw({heading:words[reason] ?? words.error, actions})
  }

  function encode(bytes: Uint8Array) {
    if ('toBase64' in bytes && typeof bytes.toBase64 === 'function') return bytes.toBase64() as string
    let text = ''
    for (let i = 0; i < bytes.length; i += 32768) text += String.fromCharCode(...bytes.subarray(i, i + 32768))
    return btoa(text)
  }

  function choose(video: HTMLVideoElement, other?: (choice: string) => void) {
    const link = port()
    let answered = false
    const done = (choice: string, next: () => void) => {
      if (answered) return
      answered = true
      link.disconnect()
      next()
      other?.(choice)
    }
    function show(tvs?: Tv[], error?: string) {
      if (answered) return
      const paired = tvs?.filter(tv => tv.paired) ?? []
      const actions: Action[] = paired.map(tv => ({
        label:tv.name,
        primary:tv.online,
        detail:tv.online ? undefined : 'Use last known address',
        run:() => done('ours', () => cast(video, tv))
      }))
      if (tvs || error) actions.push({label:error ? 'Set up Bubo' : 'Add a TV', run:() => done('ours', settings)})
      if (other) actions.push({label:'Chromecast or another device', run:() => done('other', close)})
      actions.push({label:'Cancel', run:() => done('ours', close)})
      const text = error ? words[error] ?? words.error : !tvs ? 'Looking for your TVs' : !paired.length ? 'No TV is paired with this browser yet.' : undefined
      draw({heading:'Play this video on', text, actions})
    }
    link.onMessage.addListener((body: Reply) => {
      if (body.t === 'tvs') show(body.tvs)
      if (body.t === 'stopped') show(undefined, body.reason)
    })
    link.onDisconnect.addListener(() => show(undefined, 'helper'))
    link.postMessage({t:'list'})
    show()
  }

  async function cast(video: HTMLVideoElement, tv: Tv) {
    if (active) return
    active = true
    const steady = tv.id === NIGHTGLASS
    const link = port()
    const muted = video.muted
    let capture: Awaited<ReturnType<typeof source.start>> | undefined
    let finished = false, ready = false, stale = performance.now()
    let shrink: ReturnType<typeof setTimeout>
    let display: ReturnType<typeof draw>
    const say = (body: Request) => { try { link.postMessage(body) } catch { finish('error') } }
    const finish = (reason: string) => {
      if (finished) return
      finished = true
      active = false
      clearTimeout(shrink)
      capture?.stop()
      for (const [name, run] of Object.entries(listeners)) video.removeEventListener(name, run)
      removeEventListener('pagehide', leave)
      if (capture) video.muted = muted
      say({t:'stop'})
      setTimeout(() => link.disconnect(), 1500)
      if (reason === 'stopped') close()
      else tell(reason, ['lost', 'unreachable', 'closed', 'busy'].includes(reason) && video.isConnected ? () => cast(video, tv) : undefined)
    }
    const leave = () => finish('stopped')
    const listeners = {
      pause:() => { if (!video.ended) { capture?.hold(true); say({t:'pause'}) } },
      play:() => { capture?.hold(false); say({t:'resume'}) },
      emptied:() => finish('changed'),
      ended:() => setTimeout(finish, 1000, 'ended'),
      encrypted:() => finish('protected'),
      volumechange:() => { if (ready && !video.muted) video.muted = true }
    }
    const show = () => {
      const later = () => {
        clearTimeout(shrink)
        shrink = setTimeout(() => {
          if (!finished) display = draw({heading:tv.name, chip:true, actions:[{label:'On ' + tv.name, run:show}]})
        }, SHRINK_AFTER)
      }
      display = draw({
        heading:tv.name,
        text:ready ? 'Playing on the TV' : 'Connecting',
        stop:leave,
        volume:ready ? level => { if (steady) capture?.volume(level); say({t:'volume', level}) } : undefined,
        interacted:ready ? later : undefined,
        actions:[]
      })
      if (ready) later()
    }
    show()
    link.onDisconnect.addListener(() => finish('helper'))
    link.onMessage.addListener((body: Reply) => {
      if (finished) return
      if (body.t === 'stopped') return finish(body.reason)
      if (!capture) return
      switch (body.t) {
        case 'ready':
          ready = true
          void chrome.storage.local.set({ lastTv: tv.id })
          capture.keyframe()
          video.muted = true
          if (video.paused) video.play().catch(() => {})
          show()
          break
        case 'keyframe': capture.keyframe(); break
        case 'fill': capture.fill(); break
        case 'slow':
          stale = performance.now()
          capture.quality(false)
          break
        case 'state': {
          const late = (capture.now() - body.position) / 1e6
          const text = body.state === 'waiting' ? 'Open the Bubo Cast channel in Nightglass on the TV.' : body.state === 'paused' ? 'Paused' : body.state === 'buffering' ? 'Loading'
            : !steady && late >= 0 && late < 60 ? `Playing, ${late.toFixed(1)} s behind this screen` : 'Playing'
          display.update(text, body.volume)
          globalThis.buboCastState = JSON.stringify({...body, late, ...capture.stats})
          if (performance.now() - stale > BETTER_AFTER) {
            stale = performance.now()
            capture.quality(true)
          }
          break
        }
        case 'control':
          if (body.action === 'seek' && Number.isFinite(video.duration)) video.currentTime = Math.max(0, Math.min(video.duration - 1, video.currentTime + body.by))
          else if (body.action === 'pause' || body.action === 'toggle' && !video.paused) video.pause()
          else if (body.action === 'play' || body.action === 'toggle') video.play().catch(() => {})
          break
      }
    })
    addEventListener('pagehide', leave)
    try {
      capture = await source.start(video, {
        send:(t, k, p, bytes) => ready && say({t, k, p, d:encode(bytes)}), fail:finish}, steady)
      if (finished) return capture.stop()
      for (const [name, run] of Object.entries(listeners)) video.addEventListener(name, run)
      say({t:'start', tv:tv.id, spec:capture.spec})
    } catch (reason) {
      finish(typeof reason === 'string' ? reason : 'error')
    }
  }

  const open = (video = best(), other?: (choice: string) => void, tv?: Tv) => {
    if (active || !video) return false
    if (tv?.paired) void cast(video, tv)
    else choose(video, other)
    return true
  }
  globalThis.buboCast = open
  globalThis.buboCastBest = () => active || panel ? null : best()

  document.addEventListener('bubo-ask', event => {
    if (!navigator.userActivation.isActive) return
    const target = event.composedPath()[0]
    const answer = (detail: string) => { document.dispatchEvent(new CustomEvent('bubo-answer', {detail})) }
    if (active) {
      event.preventDefault()
      return answer('ours')
    }
    if (open(target instanceof HTMLVideoElement ? target : best(), answer)) event.preventDefault()
  })
  globalThis.buboCastSize = () => {
    const video = best()
    return video && !active ? area(video) * (video.paused ? 1 : 100) : 0
  }
})
