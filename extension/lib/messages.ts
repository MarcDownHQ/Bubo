export const everywhere = { origins: ['http://*/*', 'https://*/*'] }

export const NIGHTGLASS = 'nightglass'

export type Tv = { id: string; name: string; paired: boolean; online: boolean }

export type Reply =
  | { t: 'tvs'; tvs: Tv[] }
  | { t: 'code'; again: boolean }
  | { t: 'confirm' | 'ready' | 'keyframe' | 'slow' | 'fill' }
  | { t: 'nightglass'; addresses: string[]; code: string }
  | { t: 'paired'; name: string; id: string }
  | { t: 'failed' | 'stopped'; reason: string }
  | { t: 'state'; state: string; volume: number; position: number }
  | { t: 'control'; action: string; by: number }

export type Request =
  | { t: 'list' | 'cancel' | 'stop' | 'pause' | 'resume' | 'nightglass' }
  | { t: 'pair'; id?: string; address?: string }
  | { t: 'forget'; id: string }
  | { t: 'code'; code: string }
  | { t: 'start'; tv: string; spec: {video: {width: number; height: number}; audio?: {rate: number; channels: number}} }
  | { t: 'volume'; level: number }
  | { t: 'a' | 'v'; k: boolean; p: number; d: string }
