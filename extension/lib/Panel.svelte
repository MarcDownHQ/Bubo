<script module lang="ts">
  export type Action = { label: string; detail?: string; primary?: boolean; run: () => void }
  export type Model = {
    heading: string
    text?: string
    actions: Action[]
    chip?: boolean
    stop?: () => void
    volume?: (level: number) => void
    interacted?: () => void
  }
</script>

<script lang="ts">
  import { Cast, Volume2 } from '@lucide/svelte'

  const { model, visible }: { model: Model; visible: () => boolean } = $props()
  let status = $state('')
  let volume = $state(.5)
  let bar = $state<HTMLInputElement>()
  function trusted(run: () => void) {
    return (event: MouseEvent) => { if (event.isTrusted && visible()) run() }
  }
  export function update(text: string, level: number) {
    status = text
    if (!bar?.matches(':active')) volume = level
  }
</script>

<div role="dialog" aria-label="Bubo" class={{ chip: model.chip }}>
  {#if !model.chip}
    <header>
      <Cast size={22} />
      <div>
        <h2>{model.heading}</h2>
        {#if model.text || status}<p role="status">{status || model.text}</p>{/if}
      </div>
      {#if model.stop}<button class="main" onclick={trusted(model.stop)}>Stop</button>{/if}
    </header>
    {#if model.volume}
      <label>
        <Volume2 size={20} />
        <input bind:this={bar} type="range" min="0" max="1" step=".05" value={volume} aria-label="TV volume"
          oninput={event => {
            if (event.isTrusted && visible()) model.volume?.(event.currentTarget.valueAsNumber)
          }}>
      </label>
    {/if}
  {/if}
  {#each model.actions as action}
    <button class={{ main: action.primary }} onclick={trusted(action.run)}>
      {#if model.chip}<Cast size={18}/>{/if}
      {action.label}
      {#if action.detail}<small>{action.detail}</small>{/if}
    </button>
  {/each}
</div>
