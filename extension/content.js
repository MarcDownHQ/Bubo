(() => {
  if (globalThis.elementCast) return
  const words = globalThis.elementCastWords
  const port = () => chrome.runtime.connect({name:'cast'})
  const MIN_AREA = 40000, BETTER_AFTER = 15000, SHRINK_AFTER = 5000, SEEN_MS = 300
  let panel, active, sight, shownSince = Infinity

  const area = video => {
    const {width, height, bottom, right} = video.getBoundingClientRect()
    return bottom > 0 && right > 0 ? width * height : 0
  }
  function videos(root = document) {
    const found = [...root.querySelectorAll('video')]
    for (const host of root.querySelectorAll('*')) {
      const shadow = host instanceof HTMLElement && chrome.dom?.openOrClosedShadowRoot(host)
      if (shadow) found.push(...videos(shadow))
    }
    return found
  }
  const best = () => videos().filter(video => video.readyState > 1 && area(video) >= MIN_AREA)
    .sort((a, b) => a.paused - b.paused || area(b) - area(a))[0]

  // Phones shrink pages made for desktops, and would shrink our buttons with them.
  globalThis.elementCastScale = () => matchMedia('(pointer:coarse)').matches ? Math.max(1, innerWidth / screen.width) : 1

  function draw(build) {
    const old = panel
    panel = document.createElement('element-cast-panel')
    panel.popover = 'manual'
    const scale = globalThis.elementCastScale()
    panel.style.cssText = `all:initial;zoom:${scale};position:fixed;inset:auto 0 max(16px,env(safe-area-inset-bottom)) 0;margin:auto;padding:0;border:0;background:none;width:${Math.min(380, innerWidth / scale - 24)}px;opacity:1!important;visibility:visible!important`
    const root = panel.attachShadow({mode:'closed'})
    const style = document.createElement('style')
    style.textContent = `
      * { box-sizing:border-box; margin:0; font:inherit; color:inherit; -webkit-user-modify:read-only!important; user-select:none!important }
      section { font:16px/1.4 system-ui,sans-serif; color:#f3f1ea; background:#10151b; border:1px solid #33404e; border-radius:16px; padding:16px; display:grid; gap:12px; box-shadow:0 8px 40px #0009 }
      h2 { font-size:17px; font-weight:600 }
      p { color:#a3afbd }
      button { min-height:48px; padding:0 16px; border:0; border-radius:10px; background:#1c2530; text-align:start; cursor:pointer }
      button.main { background:#ffc145; color:#1a1405; font-weight:600 }
      button:hover { filter:brightness(1.12) }
      button:focus-visible, input:focus-visible { outline:3px solid #ffc145; outline-offset:2px }
      button small { display:block; color:#a3afbd; font-size:13px }
      section.chip { padding:0; width:max-content; margin:auto; border-radius:24px }
      .chip button { border-radius:24px }
      .row { display:flex; gap:8px; align-items:center }
      .row > :first-child { flex:1; min-width:0 }
      .row button { text-align:center }
      input { width:100%; accent-color:#ffc145; height:32px }`
    const box = document.createElement('section')
    box.setAttribute('role', 'dialog')
    box.setAttribute('aria-label', 'Element Cast')
    build(box)
    root.append(style, box)
    for (const kind of ['keydown', 'keyup', 'keypress', 'click', 'pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend'])
      box.addEventListener(kind, event => event.stopPropagation())
    document.documentElement.append(panel)
    panel.showPopover()
    shownSince = Infinity
    sight?.disconnect()
    sight = new IntersectionObserver(entries => {
      const {isVisible} = entries.at(-1)
      shownSince = isVisible ? Math.min(shownSince, performance.now()) : Infinity
    }, {threshold:[.9, 1], trackVisibility:true, delay:100})
    sight.observe(box)
    old?.remove()
  }
  const add = (parent, tag, text, name) => {
    const node = document.createElement(tag)
    if (text) node.textContent = text
    if (name) node.className = name
    parent.append(node)
    return node
  }
  const button = (parent, text, run, name) => {
    const node = add(parent, 'button', text, name)
    node.addEventListener('click', event => event.isTrusted && performance.now() - shownSince > SEEN_MS && run())
    return node
  }
  const close = () => { panel?.remove(); panel = null }
  const tell = (reason, again) => draw(box => {
    add(box, 'h2', words[reason] ?? words.error)
    if (again) button(box, 'Try again', again, 'main')
    if (reason === 'helper') button(box, 'Set up Element Cast', settings, 'main')
    button(box, 'Close', close)
  })
  const settings = () => { chrome.runtime.sendMessage({open:'settings'}); close() }

  function encode(bytes) {
    if (bytes.toBase64) return bytes.toBase64()
    let text = ''
    for (let i = 0; i < bytes.length; i += 32768) text += String.fromCharCode(...bytes.subarray(i, i + 32768))
    return btoa(text)
  }

  function choose(video, other) {
    const link = port()
    let answered = false
    const done = (choice, next) => {
      if (answered) return
      answered = true
      link.disconnect()
      next?.()
      other?.(choice)
    }
    const show = tvs => !answered && draw(box => {
      add(box, 'h2', 'Play this video on')
      const paired = tvs?.filter(tv => tv.paired)
      if (!tvs) add(box, 'p', 'Looking for your TVs')
      else if (!paired.length) add(box, 'p', 'No TV is paired with this browser yet.')
      for (const tv of paired ?? []) {
        const node = button(box, tv.name, () => done('ours', () => cast(video, tv)), tv.online ? 'main' : '')
        if (!tv.online) add(node, 'small', 'Not seen on the network')
      }
      if (tvs) button(box, 'Add a TV', () => done('ours', settings))
      if (other) button(box, 'Chromecast or another device', () => done('other', close))
      button(box, 'Cancel', () => done('ours', close))
    })
    link.onMessage.addListener(({t, tvs, reason}) => {
      if (t === 'tvs') show(tvs)
      if (t === 'stopped' && !answered) {
        if (!other) return done('ours', () => tell(reason))
        draw(box => {
          add(box, 'h2', words[reason] ?? words.error)
          button(box, 'Set up Element Cast', () => done('ours', settings), 'main')
          button(box, 'Chromecast or another device', () => done('other', close))
          button(box, 'Cancel', () => done('ours', close))
        })
      }
    })
    link.onDisconnect.addListener(() => { if (!answered) done('ours', () => tell('helper')) })
    link.postMessage({t:'list'})
    show()
  }

  async function cast(video, tv) {
    if (active) return
    const link = port()
    const muted = video.muted
    let capture, finished = false, ready = false, delay, bar, shrink, stale = performance.now()
    const say = body => { try { link.postMessage(body) } catch { finish('error') } }
    const finish = reason => {
      if (finished) return
      finished = true
      active = null
      clearTimeout(shrink)
      capture?.stop()
      for (const [name, run] of Object.entries(listeners)) video.removeEventListener(name, run)
      removeEventListener('pagehide', leave)
      if (capture) video.muted = muted
      say({t:'stop'})
      setTimeout(() => link.disconnect(), 1500)
      if (reason === 'stopped') close()
      else tell(reason, ['lost', 'unreachable', 'closed', 'busy'].includes(reason) && video.isConnected ? () => cast(video, tv) : null)
    }
    const leave = () => finish('stopped')
    const listeners = {
      pause:() => { if (!video.ended) { capture.hold(true); say({t:'pause'}) } },
      play:() => { capture.hold(false); say({t:'resume'}) },
      emptied:() => finish('changed'),
      ended:() => setTimeout(finish, 1000, 'ended'),
      encrypted:() => finish('protected'),
      volumechange:() => { if (ready && !video.muted) video.muted = true }
    }
    const show = small => draw(box => {
      clearTimeout(shrink)
      if (small) {
        box.className = 'chip'
        delay = null
        return void button(box, `On ${tv.name}`, () => show())
      }
      if (ready) {
        const later = () => {
          clearTimeout(shrink)
          shrink = setTimeout(() => active && show(true), SHRINK_AFTER)
        }
        for (const kind of ['pointermove', 'pointerdown', 'focusin', 'keydown']) box.addEventListener(kind, later)
        later()
      }
      const row = add(box, 'div', '', 'row')
      const text = add(row, 'div')
      add(text, 'h2', tv.name)
      delay = add(text, 'p', ready ? 'Playing on the TV' : 'Connecting')
      delay.setAttribute('role', 'status')
      button(row, 'Stop', () => finish('stopped'), 'main')
      if (!ready) return
      bar = add(box, 'input')
      Object.assign(bar, {type:'range', min:0, max:1, step:.05, value:.5})
      bar.setAttribute('aria-label', 'TV volume')
      bar.addEventListener('input', event => { if (event.isTrusted) say({t:'volume', level:bar.valueAsNumber}) })
    })
    active = {finish}
    show()
    link.onDisconnect.addListener(() => finish('helper'))
    link.onMessage.addListener(body => {
      if (finished) return
      switch (body.t) {
        case 'ready':
          ready = true
          capture.keyframe()
          video.muted = true
          if (video.paused) video.play().catch(() => {})
          show()
          break
        case 'keyframe': capture.keyframe(); break
        case 'slow':
          stale = performance.now()
          capture.quality(false)
          break
        case 'state': {
          if (bar && !bar.matches(':active')) bar.value = body.volume
          const late = (capture.now() - body.position) / 1e6
          if (delay) delay.textContent = body.state === 'paused' ? 'Paused' : body.state === 'buffering' ? 'Loading'
            : late >= 0 && late < 60 ? `Playing, ${late.toFixed(1)} s behind this screen` : 'Playing'
          globalThis.elementCastState = JSON.stringify({...body, late, ...capture.stats})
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
        case 'stopped': finish(body.reason)
      }
    })
    addEventListener('pagehide', leave)
    try {
      capture = await globalThis.elementCastCapture.start(video, {
        send:(t, k, p, bytes) => ready && say({t, k, p, d:encode(bytes)}), fail:finish})
      if (finished) return capture.stop()
      for (const [name, run] of Object.entries(listeners)) video.addEventListener(name, run)
      say({t:'start', tv:tv.id, spec:capture.spec})
    } catch (reason) {
      finish(typeof reason === 'string' ? reason : 'error')
    }
  }

  const open = (video = best(), other) => {
    if (active || !video) return false
    choose(video, other)
    return true
  }
  globalThis.elementCast = open
  globalThis.elementCastBest = () => active || panel ? null : best()

  document.addEventListener('element-cast-ask', event => {
    if (!navigator.userActivation.isActive) return
    const target = event.composedPath()[0]
    const answer = detail => document.dispatchEvent(new CustomEvent('element-cast-answer', {detail}))
    if (active) {
      event.preventDefault()
      return answer('ours')
    }
    if (open(target instanceof HTMLVideoElement ? target : best(), answer)) event.preventDefault()
  })
  globalThis.elementCastSize = () => {
    const video = best()
    return video && !active ? area(video) * (video.paused ? 1 : 100) : 0
  }
})()
