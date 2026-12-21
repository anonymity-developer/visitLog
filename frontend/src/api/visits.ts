import type { MapPin, UpdateVisitRequest, Visit, VisitQuery } from '../types/api'
import { apiRequest } from './client'

export const listVisits = (query: VisitQuery, signal?: AbortSignal) =>
  apiRequest<Visit[]>('GET', '/visits', { query: { from: query.from, to: query.to, placeId: query.placeId }, signal })

export const listMapPins = (query: Pick<VisitQuery, 'from' | 'to'>, signal?: AbortSignal) =>
  apiRequest<MapPin[]>('GET', '/visits/map', { query: { from: query.from, to: query.to }, signal })

export const getVisit = (visitId: number, signal?: AbortSignal) =>
  apiRequest<Visit>('GET', `/visits/${visitId}`, { signal })

export const updateVisit = (visitId: number, request: UpdateVisitRequest) =>
  apiRequest<Visit>('PATCH', `/visits/${visitId}`, { json: request })

/** Permanently removes the visit with its source draft and photos. */
export const deleteVisit = (visitId: number, version: number) =>
  apiRequest<void>('DELETE', `/visits/${visitId}`, { query: { version } })
