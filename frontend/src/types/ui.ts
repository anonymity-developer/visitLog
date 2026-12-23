// UI-only types derived from the server contract in ./api.ts.
// Nothing here is sent to or received from the server as-is.

import type { UpdateDraftRequest } from './api'

/** PATCH body (draft or visit) without the version; the view adds the version it last loaded. */
export type DraftFields = Omit<UpdateDraftRequest, 'version'>

export interface DemoUser {
  id: number
  label: string
}

/** Editable draft or visit fields as bound to form inputs ('' means empty). */
export interface DraftForm {
  localDate: string
  localTime: string
  placeId: number | null
  companion: string
  note: string
  rating: number | null
}

export type NoticeKind = 'info' | 'success' | 'error'

export interface Notice {
  kind: NoticeKind
  text: string
}
