import type { MapPin, UpdateVisitRequest, Visit, VisitQuery } from '../types/api'
import type { KeywordCode } from '../types/keywords'
import { apiRequest } from './client'

export const listVisits = (query: VisitQuery, signal?: AbortSignal) =>
  apiRequest<Visit[]>('GET', '/visits', { query: { from: query.from, to: query.to, placeId: query.placeId }, signal })

export type VisitOrder = 'newest' | 'oldest'

interface VisitPageQuery extends Pick<VisitQuery, 'from' | 'to'> {
  order: VisitOrder
  dates: 'all' | 'unknown'
  limit?: number
  cursor?: string | null
  /** Search text, trimmed, 1-50 characters; omitted when empty. */
  q?: string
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

/** Replaces the visit's keywords with the user's choice (0-3 codes, all saved as USER). 409 on a stale version. */
export const updateVisitKeywords = (visitId: number, version: number, keywords: KeywordCode[]) =>
  apiRequest<Visit>('PUT', `/visits/${visitId}/keywords`, { json: { version, keywords } })

/** Clears the keywords and queues AI classification again (202). 503 AI_DISABLED when AI is off. */
export const retagVisit = (visitId: number) =>
  apiRequest<Visit>('POST', `/visits/${visitId}/keywords/retag`)
