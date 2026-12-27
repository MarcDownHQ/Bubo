import type { Tv } from './messages'

declare global {
  var buboCast: ((video?: HTMLVideoElement, other?: (choice: string) => void, tv?: Tv) => boolean) | undefined
  var buboCastSize: (() => number) | undefined
  var buboCastState: string | undefined
}

declare global {
  interface HTMLVideoElement {
    captureStream(): MediaStream
  }
  class MediaStreamTrackProcessor<T extends VideoFrame | AudioData> {
    constructor(opts: { track: MediaStreamTrack })
    readable: ReadableStream<T>
  }
  interface IntersectionObserverInit {
    trackVisibility?: boolean
    delay?: number
  }
  interface IntersectionObserverEntry {
    isVisible: boolean
  }
  var buboCastBest: () => HTMLVideoElement | undefined | null
  var buboCastScale: () => number
  var buboCastButton: boolean | undefined
}
