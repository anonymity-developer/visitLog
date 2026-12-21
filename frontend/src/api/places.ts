import type { CreatePlaceRequest, Place } from '../types/api'
import { apiRequest } from './client'

export const listPlaces = (signal?: AbortSignal) => apiRequest<Place[]>('GET', '/places', { signal })

export const createPlace = (request: CreatePlaceRequest) => apiRequest<Place>('POST', '/places', { json: request })
