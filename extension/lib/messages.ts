export const everywhere = { origins: ['http://*/*', 'https://*/*'] }

export type Tv = { id: string; name: string; paired: boolean; online: boolean }

export type Reply =
  | { t: 'tvs'; tvs: Tv[] }
  | { t: 'code'; again: boolean }
  | { t: 'confirm' | 'ready' | 'keyframe' | 'slow' }
  | { t: 'paired'; name: string; id: string }
  | { t: 'failed' | 'stopped'; reason: string }
  | { t: 'state'; state: string; volume: number; position: number }
  | { t: 'control'; action: string; by: number }
