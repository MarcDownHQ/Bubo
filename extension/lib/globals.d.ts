import type { Tv } from './messages'

declare global {
  var elementCast: ((video?: HTMLVideoElement, other?: (choice: string) => void, tv?: Tv) => boolean) | undefined
  var elementCastSize: (() => number) | undefined
  var elementCastState: string | undefined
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
  var elementCastBest: () => HTMLVideoElement | undefined | null
  var elementCastScale: () => number
  var elementCastButton: boolean | undefined
}
