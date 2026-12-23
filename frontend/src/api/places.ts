import type { CreatePlaceRequest, Place } from '../types/api'
import { apiRequest } from './client'

export const listPlaces = (signal?: AbortSignal) => apiRequest<Place[]>('GET', '/places', { signal })

export const createPlace = (request: CreatePlaceRequest) => apiRequest<Place>('POST', '/places', { json: request })

export const renamePlace = (id: number, name: string) => apiRequest<Place>('PATCH', `/places/${id}`, { json: { name } })

export const removeSavedPlace = (id: number) => apiRequest<void>('DELETE', `/places/${id}`)

export type PlaceCategory = 'food' | 'cafe' | 'tourism' | 'culture'
export interface PlaceSearch {
  /** `suggest`: the closest places around the draft's photo location (no query or category). */
  mode: 'keyword' | 'address' | 'nearby' | 'suggest'
  q?: string
  draftId?: number
  wide?: boolean
  category?: PlaceCategory
}

export interface Coordinates {
  latitude: number
  longitude: number
}

export interface PlaceCandidate extends Coordinates {
  providerPlaceId: string | null
  name: string
  address: string
  category: string | null
  distanceMeters: number | null
  providerUrl: string | null
}

/** One of the user's saved places near a draft's photo (`mode=suggest` only). */
export interface NearbyPlace {
  place: Place
  distanceMeters: number
}

interface PlaceSearchResult {
  items: PlaceCandidate[]
  center: Coordinates | null
  /** Set only for `mode=suggest`: saved places within 300m, closest first. */
  mine?: NearbyPlace[] | null
}

export const searchPlaces = (search: PlaceSearch, signal?: AbortSignal) =>
  apiRequest<PlaceSearchResult>('GET', '/places/search', {
    query: { ...search, wide: search.wide === undefined ? undefined : String(search.wide) },
    signal,
  })

export const importPlace = (request: CreatePlaceRequest & PlaceSearch & { providerPlaceId: string }) =>
  apiRequest<Place>('POST', '/places/import', { json: request })

export interface ImagePlaceHint {
  photoId: number
  name: string | null
  category: PlaceCategory | 'unknown'
}

export const listImagePlaceHints = (draftId: number, signal?: AbortSignal) =>
  apiRequest<ImagePlaceHint[]>('GET', `/drafts/${draftId}/image-hints`, { signal })
