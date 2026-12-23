import type { MapPin, UpdateVisitRequest, Visit, VisitQuery } from '../types/api'
import { apiRequest } from './client'

export const listVisits = (query: VisitQuery, signal?: AbortSignal) =>
  apiRequest<Visit[]>('GET', '/visits', { query: { from: query.from, to: query.to, placeId: query.placeId }, signal })

export type VisitOrder = 'newest' | 'oldest'

interface VisitPageQuery extends Pick<VisitQuery, 'from' | 'to'> {
  order: VisitOrder
  dates: 'all' | 'unknown'
  limit?: number
  cursor?: string | null
  /** Search text, trimmed, 1-50 characters; omitted when empty. Results are then ranked by relevance. */
  q?: string
  /** false: content text and stored AI tags only, answered without waiting for the model. Default true. */
  ai?: boolean
}

export const listVisitPage = (query: VisitPageQuery, signal?: AbortSignal) =>
  apiRequest<{ items: Visit[]; nextCursor: string | null }>('GET', '/visits/page', {
    query: { ...query },
    signal,
  })

export const listMapPins = (query: Pick<VisitQuery, 'from' | 'to'>, signal?: AbortSignal) =>
  apiRequest<MapPin[]>('GET', '/visits/map', { query: { from: query.from, to: query.to }, signal })

export const getVisit = (visitId: number, signal?: AbortSignal) =>
  apiRequest<Visit>('GET', `/visits/${visitId}`, { signal })

export const updateVisit = (visitId: number, request: UpdateVisitRequest) =>
  apiRequest<Visit>('PATCH', `/visits/${visitId}`, { json: request })

/** Permanently removes the visit with its source draft and photos. */
export const deleteVisit = (visitId: number, version: number) =>
  apiRequest<void>('DELETE', `/visits/${visitId}`, { query: { version } })

/** All-time totals for the home "내 기록" card. */
export interface RecordSummary {
  placeCount: number
  photoCount: number
  journalCount: number
}

export const getRecordSummary = (signal?: AbortSignal) => apiRequest<RecordSummary>('GET', '/me/summary', { signal })
