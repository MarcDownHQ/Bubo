(() => {
  const ask = (target, original) => new Promise((resolve, reject) => {
    const answer = ({detail}) => {
      document.removeEventListener('element-cast-answer', answer)
      if (detail === 'other') original().then(resolve, reject)
      else reject(new DOMException('The prompt was dismissed.', 'AbortError'))
    }
    document.addEventListener('element-cast-answer', answer)
    const ignored = target.dispatchEvent(new CustomEvent('element-cast-ask', {bubbles:true, composed:true, cancelable:true}))
    if (ignored) answer({detail:'other'})
  })
  const always = () => Object.defineProperties(new EventTarget(), {value:{value:true}, onchange:{value:null, writable:true}})

  if (window.PresentationRequest) {
    const {start} = PresentationRequest.prototype
    PresentationRequest.prototype.getAvailability = async () => always()
    PresentationRequest.prototype.start = function() { return ask(document, () => start.call(this)) }
  }

  if (window.RemotePlayback) {
    const {prompt} = RemotePlayback.prototype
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
    RemotePlayback.prototype.prompt = function() {
      const owner = owners.get(this)
      return ask(owner?.isConnected ? owner : document, () => prompt.call(this))
    }
  }
})()
