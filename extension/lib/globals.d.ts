import type { Tv } from './messages'

declare global {
  var elementCast: ((video?: HTMLVideoElement, other?: (choice: string) => void, tv?: Tv) => boolean) | undefined
  var elementCastSize: (() => number) | undefined
  var elementCastState: string | undefined
}
