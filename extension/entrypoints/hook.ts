interface Presentation {
  start: () => Promise<unknown>
  getAvailability: () => Promise<EventTarget>
}

export default defineUnlistedScript(() => {
  const ask = <T>(target: EventTarget, original: () => Promise<T>) => new Promise<T>((resolve, reject) => {
    const answer = (event: Event) => {
      document.removeEventListener('element-cast-answer', answer)
      if ((event as CustomEvent).detail === 'other') original().then(resolve, reject)
      else reject(new DOMException('The prompt was dismissed.', 'AbortError'))
    }
    document.addEventListener('element-cast-answer', answer)
    const ignored = target.dispatchEvent(new CustomEvent('element-cast-ask', {bubbles:true, composed:true, cancelable:true}))
    if (ignored) answer(new CustomEvent('element-cast-answer', {detail:'other'}))
  })
  const presentation = (window as Window & {PresentationRequest?: {prototype: Presentation}}).PresentationRequest
  if (presentation) {
    const {start} = presentation.prototype
    presentation.prototype.getAvailability = async () => Object.defineProperties(new EventTarget(), {
      value:{value:true}, onchange:{value:null, writable:true}
    })
    presentation.prototype.start = function() { return ask(document, () => start.call(this)) }
  }

  if (window.RemotePlayback) {
    const {prompt} = RemotePlayback.prototype
    const owners = new WeakMap<RemotePlayback, HTMLMediaElement>()
    const get = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'remote')?.get
    if (!get) return
    Object.defineProperty(HTMLMediaElement.prototype, 'remote', {
      configurable:true, enumerable:true,
      get() {
        const remote = get.call(this)
        owners.set(remote, this)
        return remote
      }
    })
    RemotePlayback.prototype.watchAvailability = async callback => {
      queueMicrotask(() => callback(true))
      return 0
    }
    RemotePlayback.prototype.cancelWatchAvailability = async () => {}
    RemotePlayback.prototype.prompt = function() {
      const owner = owners.get(this)
      return ask(owner?.isConnected ? owner : document, () => prompt.call(this))
    }
  }
})
