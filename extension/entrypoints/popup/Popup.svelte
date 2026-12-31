<script lang="ts">
  import { onMount, tick } from 'svelte'
  import { ArrowLeft, Cast, ChevronDown, Globe, Plus, SlidersHorizontal, TvMinimal } from '@lucide/svelte'
  import { android, link } from '../../lib/companion'
  import { everywhere, type Reply, type Tv } from '../../lib/messages'
  import { words } from '../../lib/words'

  let port: chrome.runtime.Port
  let notice = $state('')
  let screen = $state<'home' | 'settings' | 'pair'>('home')
  let tvs = $state<Tv[]>([])
  let saved = $state('')
  let paired = $derived(tvs.filter(tv => tv.paired))
  let selected = $derived(paired.find(tv => tv.id === saved) ?? (paired.length === 1 ? paired[0] : undefined))
  let confirmRemove = $state('')
  let expanded = $state(false)
  let allowSites = $state(false)
  let missing = $state(false)
  let phone = $state(false)
  let desktop = $state(false)
  let linking = $state(false)
  let phoneCode = $state('')
  let address = $state('')
  let title = $state('')
  let hint = $state('')
  let code = $state('')
  let promptCode = $state(false)
  let input = $state<HTMLInputElement>()
  let nightglass = $state<{ addresses: string[]; code: string }>()
  let target = $state.raw<chrome.scripting.InjectionTarget>()

  function connect() {
    port = chrome.runtime.connect({ name: 'popup' })
    port.onMessage.addListener(receive)
    port.postMessage({ t: 'list' })
  }

  async function receive(body: Reply) {
    switch (body.t) {
      case 'tvs':
        tvs = body.tvs
        phone = missing = false
        break
      case 'nightglass':
        nightglass = body
        break
      case 'code':
        code = ''
        promptCode = true
        hint = body.again ? 'That is not the code on the TV. Try again.' : 'Enter the six digits shown on the TV.'
        await tick()
        input?.focus()
        break
      case 'confirm':
        promptCode = false
        hint = 'The code matches. Press Allow on your TV.'
        break
      case 'paired':
        screen = 'home'
        choose(body.id)
        notice = body.name + ' is ready.'
        address = ''
        break
      case 'failed':
        screen = 'home'
        notice = words[body.reason] ?? words.error
        break
      case 'stopped':
        if (screen === 'pair') screen = 'home'
        missing = true
        if (await android()) phone = true
        else notice = 'Install the Bubo helper on this computer with “bubo-bridge install”, then reopen Bubo.'
    }
  }

  function choose(id: string) {
    expanded = false
    saved = id
    notice = ''
    confirmRemove = ''
    void chrome.storage.local.set({ lastTv: id })
  }

  function pair(tv?: Tv) {
    screen = 'pair'
    notice = ''
    title = tv?.name ?? 'Add a TV'
    hint = 'Contacting the TV…'
    promptCode = false
    port.postMessage(tv ? { t: 'pair', id: tv.id } : { t: 'pair', address })
  }

  async function connectPhone() {
    notice = ''
    linking = true
    try {
      await link((digits: string) => phoneCode = digits.slice(0, 3) + ' ' + digits.slice(3))
      phone = false
      port.disconnect()
      connect()
    } catch (error) {
      notice = error instanceof Error && error.message === 'refused' ? 'The app refused the connection.' : 'Open the Bubo phone app and turn on Browser casting.'
    } finally {
      linking = false
      phoneCode = ''
    }
  }

  async function toggleSites(event: Event) {
    const field = event.currentTarget as HTMLInputElement
    const enabled = field.checked
    field.checked = allowSites
    try {
      if (enabled && await android() && !await chrome.tabs.getCurrent()) {
        await chrome.runtime.openOptionsPage()
        return window.close()
      }
      if (enabled) await chrome.permissions.request(everywhere)
      else await chrome.permissions.remove(everywhere)
      allowSites = await chrome.permissions.contains(everywhere)
    } catch {
      notice = 'Could not change website access. Check your browser permissions.'
    }
  }

  async function findVideo() {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true })
    if (!tab?.id || !/^(?:https?|file):/.test(tab.url ?? '')) return
    const all = { tabId: tab.id, allFrames: true }
    await chrome.scripting.executeScript({ target: all, files: ['cast.js'] })
    const found = await chrome.scripting.executeScript({ target: all, func: () => globalThis.buboCastSize?.() ?? 0 })
    const [best] = found.filter(frame => frame.result).sort((a, b) => (b.result ?? 0) - (a.result ?? 0))
    if (best) target = { tabId: tab.id, frameIds: [best.frameId] }
  }

  async function cast() {
    if (!target) return
    const result = await chrome.scripting.executeScript({
      target,
      func: (tv: Tv | null) => globalThis.buboCast?.(undefined, undefined, tv ?? undefined),
      args: [selected ? $state.snapshot(selected) : null]
    }).catch(() => [])
    if (result[0]?.result) window.close()
    else notice = 'Play the video and open Bubo again.'
  }

  onMount(() => {
    connect()
    void chrome.storage.local.get('lastTv').then(data => saved = typeof data.lastTv === 'string' ? data.lastTv : '')
    void chrome.permissions.contains(everywhere).then(value => allowSites = value)
    void findVideo().catch(() => {})
    void (async () => { desktop = !await android() })()
    return () => port.disconnect()
  })
</script>

<div class={['shell stack', {pairing: screen === 'pair'}]}>
  <header class="spread">
    <h1 class="row"><img alt="" src="/icon.png" width="32" height="32">Bubo</h1>
    {#if screen === 'settings'}
      <button class="icon" aria-label="Back to casting" onclick={() => screen = 'home'}><ArrowLeft /></button>
    {:else if screen === 'home'}
      <button class="icon" aria-label="Settings" onclick={() => screen = 'settings'}><SlidersHorizontal /></button>
    {/if}
  </header>

  {#if notice}<p class="notice" role="status">{notice}</p>{/if}
  {#if screen === 'pair'}
    <section class="stack">
      <TvMinimal size={38} />
      <h2>{title}</h2>
      <p role="status">{hint}</p>
      {#if promptCode}
        <form class="stack" id="code-form" onsubmit={event => {
          event.preventDefault()
          port.postMessage({ t: 'code', code: code.replace(/\D/g, '') })
        }}>
          <input bind:this={input} bind:value={code} aria-label="Code shown on the TV" id="code" inputmode="numeric" autocomplete="one-time-code" maxlength="7" required>
          <button class="main">Next</button>
        </form>
      {/if}
      <button onclick={() => { screen = 'home'; port.postMessage({ t: 'cancel' }) }}>Cancel</button>
    </section>
  {:else if screen === 'settings'}
    <section class="stack">
      <h2>Websites</h2>
      <label class="row" for="everywhere"><Globe size={20} /><span class="flex-1">Show Cast on videos</span>
        <input id="everywhere" type="checkbox" checked={allowSites} onchange={toggleSites}>
      </label>
      <p>Use a site’s Cast button or add one to videos that have none. This needs permission to run on all sites.</p>
      <p>Leave it off to cast from the toolbar when you choose.</p>
    </section>
  {:else if phone}
    <section class="stack">
      <h2>Connect to the phone app</h2>
      {#if phoneCode}
        <output>{phoneCode}</output>
        <p>Check that Bubo shows the same code, then tap Allow there.</p>
      {:else}
        <p>Open Bubo on this phone and turn on Browser casting.</p>
      {/if}
      <button class="main" disabled={linking} onclick={connectPhone}>{linking ? 'Connecting…' : 'Connect'}</button>
    </section>
  {:else if !missing}
    {#if selected}
      <button class="spread destination" aria-expanded={expanded} onclick={() => expanded = !expanded}>
        <span>
          <small class={{online: selected.online}}>{selected.online ? 'Ready' : 'Paired, using saved address'}</small>
          <strong>{selected.name}</strong>
        </span>
        <ChevronDown class={expanded ? 'rotate-180' : ''} />
      </button>
    {/if}
    {#if !selected || expanded}
      <section class="stack">
        <h2>{paired.length ? 'Choose a TV' : 'Add a TV'}</h2>
        {#if !tvs.length}
          <p>Looking for TVs. Open Bubo TV on the same network.</p>
        {/if}
        {#each tvs as tv (tv.id)}
          <div class="row device">
            {#if tv.paired}
              <button class="min-w-0 flex-1 text-start" onclick={() => choose(tv.id)}>
                {tv.name}<small>{tv.online ? 'Ready' : 'Paired, using saved address'}</small>
              </button>
              <button aria-label={'Remove ' + tv.name} onclick={() => {
                if (confirmRemove === tv.id) port.postMessage({ t: 'forget', id: tv.id })
                else confirmRemove = tv.id
              }}>{confirmRemove === tv.id ? 'Remove?' : 'Remove'}</button>
            {:else}
              <span class="flex-1 min-w-0">{tv.name}</span>
              <button class="main" aria-label={'Add ' + tv.name} onclick={() => pair(tv)}>Add</button>
            {/if}
          </div>
        {/each}
      </section>
    {/if}
    {#if selected}
      {#if target}
        <button id="cast" class="main row justify-center" onclick={cast}><Cast size={20} />Cast this video</button>
        <p>Only the video and its sound go to the TV.</p>
      {:else}
        <p>Play a video on this page, then open Bubo to cast it.</p>
      {/if}
    {/if}
    <details>
      <summary><span class="row"><Plus size={19} />Add by address</span></summary>
      <form class="stack" id="manual" onsubmit={event => {event.preventDefault(); pair()}}>
        <label for="address">Address shown on the TV</label>
        <div class="row"><input id="address" bind:value={address} autocomplete="off" placeholder="192.168.1.20" required><button>Add</button></div>
      </form>
    </details>
    {#if desktop}
      <details ontoggle={event => { if (event.currentTarget.open) port.postMessage({ t: 'nightglass' }) }}>
        <summary><span class="row"><Plus size={19} />Use Nightglass on a TV</span></summary>
        <div class="stack" id="nightglass">
          <p>For a TV that has Nightglass but not Bubo TV.</p>
          {#if nightglass}
            <p>1. Download bubo.wasm from the Bubo release page. In Nightglass on the TV, open Sources, Plugins, and add it.</p>
            <p>2. Add a Bubo source with this address and code:</p>
            <p>Address <strong>{nightglass.addresses.join(' or ') || 'Connect to a network first'}</strong></p>
            <p>Code <strong>{nightglass.code.slice(0, 4)} {nightglass.code.slice(4)}</strong></p>
            <p>3. Choose Nightglass here and cast. Then open the Bubo Cast channel on the TV.</p>
            <p>If the TV cannot connect, allow TCP port 46984 in this computer’s firewall.</p>
          {/if}
        </div>
      </details>
    {/if}
  {/if}
</div>
