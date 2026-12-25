(() => {
  const ask = target => {
    target.dispatchEvent(new CustomEvent('element-cast', {bubbles:true, composed:true}))
    return Promise.reject(new DOMException('Handled by Element Cast', 'AbortError'))
  }

  if (window.PresentationRequest) {
    PresentationRequest.prototype.getAvailability = async () =>
      Object.defineProperty(new EventTarget(), 'value', {value:true})
    PresentationRequest.prototype.start = () => ask(document)
  }

  if (window.RemotePlayback) {
    const owners = new WeakMap()
    const {get} = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'remote')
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
    RemotePlayback.prototype.prompt = function() { return ask(owners.get(this) || document) }
  }
})()
