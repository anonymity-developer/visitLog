import type { Draft, MovePhotosRequest, OpenUpload, Photo, UploadBatch, UploadResponse } from '../types/api'
import { getCurrentUserId } from '../composables/useCurrentUser'
import { API_BASE, ApiRequestError, apiRequest, networkError, parseErrorBody, type ApiResponse } from './client'

export type UploadOptions = ({ idempotencyKey: string; batchId?: never } | { batchId: number; idempotencyKey?: never }) & {
  imageAnalysis?: boolean
  onProgress?: (ratio: number) => void
  signal?: AbortSignal
}

/**
 * POST /api/v1/uploads (multipart `photos`). Uses XHR because fetch cannot report upload progress.
 * Resolves with status 202 (new batch) or 200 (same key and files replayed).
 */
export function uploadPhotos(files: File[], options: UploadOptions): Promise<ApiResponse<UploadResponse>> {
  return new Promise((resolve, reject) => {
    const form = new FormData()
    for (const file of files) form.append('photos', file, file.name)
    if (options.imageAnalysis) form.append('imageAnalysis', 'true')

    const xhr = new XMLHttpRequest()
    const path = options.batchId === undefined ? '/uploads' : `/uploads/${options.batchId}/photos`
    xhr.open('POST', `${API_BASE}${path}`)
    xhr.setRequestHeader('Accept', 'application/json')
    xhr.setRequestHeader('X-User-Id', String(getCurrentUserId()))
    if (options.idempotencyKey) xhr.setRequestHeader('Idempotency-Key', options.idempotencyKey)

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && options.onProgress) options.onProgress(event.loaded / event.total)
    }
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        try {
          resolve({ status: xhr.status, data: JSON.parse(xhr.responseText) as UploadResponse })
        } catch {
          reject(new ApiRequestError(xhr.status, { code: 'UNKNOWN', message: '응답을 읽지 못했어요.' }))
        }
        return
      }
      reject(new ApiRequestError(xhr.status, parseErrorBody(xhr.status, xhr.responseText)))
    }
    xhr.onerror = () => reject(networkError())
    xhr.onabort = () => reject(new DOMException('Upload aborted', 'AbortError'))

    options.signal?.addEventListener('abort', () => xhr.abort(), { once: true })
    xhr.send(form)
  })
}

/** Uploads still to finish, newest first. Fully confirmed or emptied uploads are not listed. */
export const listOpenUploads = (signal?: AbortSignal) => apiRequest<OpenUpload[]>('GET', '/uploads', { signal })

/** Throws away open drafts and unconfirmed photos; confirmed visits stay. 409 ANALYSIS_ACTIVE while analysing. */
export const discardUpload = (batchId: number) => apiRequest<void>('DELETE', `/uploads/${batchId}`)

export const getUploadBatch = (batchId: number, signal?: AbortSignal) =>
  apiRequest<UploadBatch>('GET', `/uploads/${batchId}`, { signal })

export const getAnalysisCapabilities = (signal?: AbortSignal) =>
  apiRequest<{ imageHints: boolean }>('GET', '/analysis/capabilities', { signal })

export const startAnalysis = (batchId: number, signal?: AbortSignal) =>
  apiRequest<UploadBatch>('POST', `/uploads/${batchId}/analysis`, { signal })

export const listDrafts = (batchId: number, signal?: AbortSignal) =>
  apiRequest<Draft[]>('GET', `/uploads/${batchId}/drafts`, { signal })

export const createDraft = (batchId: number) => apiRequest<Draft>('POST', `/uploads/${batchId}/drafts`, { json: {} })

export const movePhotos = (batchId: number, request: MovePhotosRequest) =>
  apiRequest<Draft[]>('POST', `/uploads/${batchId}/drafts/move`, { json: request })

export const deleteUploadPhoto = (batchId: number, photoId: number) =>
  apiRequest<void>('DELETE', `/uploads/${batchId}/photos/${photoId}`)

export const listUploadPhotos = (batchId: number, signal?: AbortSignal) =>
  apiRequest<Photo[]>('GET', `/uploads/${batchId}/photos`, { signal })
