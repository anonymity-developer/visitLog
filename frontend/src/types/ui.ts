// UI-only types derived from the server contract in ./api.ts.
// Nothing here is sent to or received from the server as-is.

import type { Photo, RejectedFile, UpdateDraftRequest } from './api'

/** PATCH body (draft or visit) without the version; the view adds the version it last loaded. */
export type DraftFields = Omit<UpdateDraftRequest, 'version'>

export interface DemoUser {
  id: number
  label: string
}

/** Upload batch remembered in localStorage so it can be reopened later. */
export interface RecentBatch {
  userId: number
  batchId: number
  uploadedAt: string // ISO timestamp, browser clock
  acceptedCount: number
  rejectedCount: number
}

/** Result shown after an upload attempt (success or 400 with per-file rejections). */
export interface UploadOutcome {
  batchId: number | null
  replayed: boolean // 200: same Idempotency-Key and files were sent again
  accepted: Photo[]
  rejected: RejectedFile[]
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
