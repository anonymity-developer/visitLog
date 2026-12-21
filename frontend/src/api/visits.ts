import type { MapPin, Visit, VisitQuery } from '../types/api'
import { apiRequest } from './client'

export const listVisits = (query: VisitQuery, signal?: AbortSignal) =>
  apiRequest<Visit[]>('GET', '/visits', { query: { from: query.from, to: query.to, placeId: query.placeId }, signal })

export const listMapPins = (query: Pick<VisitQuery, 'from' | 'to'>, signal?: AbortSignal) =>
  apiRequest<MapPin[]>('GET', '/visits/map', { query: { from: query.from, to: query.to }, signal })

export const getVisit = (visitId: number, signal?: AbortSignal) =>
  apiRequest<Visit>('GET', `/visits/${visitId}`, { signal })
