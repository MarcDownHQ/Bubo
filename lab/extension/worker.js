const HELPER = 'http://127.0.0.1:18767'

chrome.runtime.onConnect.addListener(port => {
  const id = crypto.randomUUID()
  let queue = Promise.resolve(), failed = false, ended = false
  const post = async (path, body) => {
    const response = await fetch(HELPER + path, {method:'POST', body, headers:{'X-Cast':id}, credentials:'omit'})
    if (!response.ok) throw Error(response.status)
  }
  const end = report => {
    if (ended) return
    ended = true
    queue = queue.then(() => post('/end', JSON.stringify(report))).catch(() => {})
  }
  port.onMessage.addListener(({chunk, end:report}) => {
    if (report) return end(report)
    queue = queue.then(async () => {
      if (failed) return
      const body = Uint8Array.from(atob(chunk), c => c.charCodeAt(0))
      await post('/chunk', body)
      port.postMessage({sent:body.length})
    }).catch(() => {
      failed = true
      try { port.postMessage({error:'The TV is not reachable.'}) } catch {}
    })
  })
  port.onDisconnect.addListener(() => end({reason:'disconnected'}))
})
