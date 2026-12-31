import { vi } from 'vitest'

export function event<T extends unknown[]>() {
  const listeners: ((...args: T) => unknown)[] = []
  return {
    addListener: (listener: (...args: T) => unknown) => listeners.push(listener),
    emit: (...args: T) => Promise.all(listeners.map(listener => listener(...args))),
  }
}

export function port(url = 'https://example.test/', id = 'bubo') {
  return {
    sender: { url, id },
    postMessage: vi.fn(),
    disconnect: vi.fn(),
    onMessage: event<[unknown]>(),
    onDisconnect: event<[]>(),
  }
}
