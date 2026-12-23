// API contract. Source of truth: docs/data-api.md "1단계 확정 계약", "방문 수정·삭제 계약"
// and "자동 묶음 계약".
// Owned by the main agent; change it together with the doc and the backend.

export type DraftStatus = 'OPEN' | 'CONFIRMED'

export interface ApiError {
  code:
    | 'UNAUTHORIZED'
    | 'NOT_FOUND'
    | 'VALIDATION'
    | 'PAYLOAD_TOO_LARGE'
    | 'VERSION_CONFLICT'
    | 'IDEMPOTENCY_CONFLICT'
    | 'DRAFT_CONFIRMED'
    | 'METHOD_NOT_ALLOWED'
    | 'NOT_ACCEPTABLE'
    | 'INTERNAL_ERROR'
    | string
  message: string
  details?: unknown[]
}

export interface Photo {
  id: number
  fileName: string
  width: number
  height: number
  thumbnailUrl: string
  takenAt: string | null // YYYY-MM-DDTHH:mm:ss, camera local time; never convert the time zone
  takenOffset: string | null // e.g. +09:00; null: not recorded
  hasGps: boolean
}

export interface Place {
  id: number
  name: string
  latitude: number | null
  longitude: number | null
  providerUrl?: string | null
  /** Road or lot address shown under the name; null for pins placed by hand. */
  address?: string | null
  /** Kakao category group code (e.g. FD6, CE7); null when Kakao has none or it is unknown. */
  categoryCode?: string | null
  /** Kakao category path, e.g. "음식점 > 한식 > 육류,고기". */
  categoryName?: string | null
}

/** Why the server proposed a draft. Limits are those used when grouping; the rest describes the current photos. */
export interface DraftGrouping {
  kind: 'AUTO' | 'REVIEW'
  reviewReason: 'NO_GPS' | 'NO_TIME' | null // set for REVIEW
  gapLimitMinutes: number
  radiusLimitMeters: number
  firstTakenAt: string | null
  lastTakenAt: string | null
  longestGapMinutes: number | null
  radiusMeters: number | null
  edited: boolean // photos were moved in or out after the proposal
}

export interface Draft {
  id: number
  batchId: number
  version: number
  status: DraftStatus
  localDate: string | null // YYYY-MM-DD
  localTime: string | null // HH:mm
  place: Place | null
  companion: string | null
  note: string | null
  rating?: number | null
  photos: Photo[]
  visitId: number | null
  grouping: DraftGrouping | null // null: created by the user or before automatic grouping
}

export interface Visit {
  id: number
  version: number // send back on PATCH and DELETE
  localDate: string | null // null: visit date unknown
  localTime: string | null
  place: Place | null
  companion: string | null
  note: string | null
  rating?: number | null
  photos: Photo[]
  sourceDraftId: number
}

export interface MapPinVisit {
  id: number
  localDate: string | null // null: visit date unknown
  localTime: string | null
  coverThumbnailUrl: string | null
  rating: number | null // the owner's own 1-5 rating
}

export interface MapPin {
  place: Place
  visitCount: number
  visits: MapPinVisit[]
}

export interface RejectedFile {
  index: number
  fileName: string
  code: 'UNSUPPORTED_TYPE' | 'DECODE_FAILED' | 'EMPTY_FILE' | string
  message: string
}

export interface UploadResponse {
  batchId: number
  accepted: Photo[]
  rejected: RejectedFile[]
  draftIds: number[]
}

export type AnalysisStatus = 'QUEUED' | 'RUNNING' | 'RETRY_WAIT' | 'READY' | 'FAILED'

export interface UploadBatch {
  batchId: number
  status: AnalysisStatus
  revision: number
  attempts: number
  processedPhotoCount: number
  editable: boolean
  proposedDraftCount: number
  photoCount: number
  draftCount: number
  openDraftCount: number
  createdAt: string
}

/** GET /uploads: an upload that still needs the user (analysis running or photos not confirmed yet). */
export interface OpenUpload {
  batchId: number
  status: AnalysisStatus
  createdAt: string
  photoCount: number
  pendingPhotoCount: number
  processedPhotoCount: number
  openDraftCount: number
  thumbnailUrls: string[]
}

export interface MovePhotosRequest {
  photoIds: number[]
  targetDraftId: number
  targetVersion: number
}

export interface UpdateDraftRequest {
  version: number
  localDate: string | null
  localTime: string | null
  placeId: number | null
  companion: string | null
  note: string | null
  rating?: number | null
}

/** Full replacement of the editable fields; null clears a value. */
export interface UpdateVisitRequest {
  version: number
  localDate: string | null
  localTime: string | null
  placeId: number | null
  companion: string | null
  note: string | null
  rating?: number | null
}

export interface ConfirmDraftRequest {
  version: number
}

export interface CreatePlaceRequest {
  name: string
  latitude: number | null
  longitude: number | null
  address?: string | null
}

export interface VisitQuery {
  from?: string
  to?: string
  placeId?: number
}
