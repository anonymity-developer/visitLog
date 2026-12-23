import type { Place } from '../types/api'
import { apiRequest } from './client'

export type ListColor = 'red' | 'orange' | 'yellow' | 'green' | 'blue' | 'purple' | 'pink' | 'gray'

export const LIST_COLORS: { value: ListColor; hex: string; label: string }[] = [
  { value: 'red', hex: '#f04452', label: '빨강' },
  { value: 'orange', hex: '#ff8a3d', label: '주황' },
  { value: 'yellow', hex: '#f5b800', label: '노랑' },
  { value: 'green', hex: '#1fb46a', label: '초록' },
  { value: 'blue', hex: '#3182f6', label: '파랑' },
  { value: 'purple', hex: '#8b5cf6', label: '보라' },
  { value: 'pink', hex: '#ec4899', label: '분홍' },
  { value: 'gray', hex: '#8b95a1', label: '회색' },
]

export const colorHex = (color: string | undefined) => LIST_COLORS.find((item) => item.value === color)?.hex ?? '#8b95a1'

export interface SavedList {
  id: number
  name: string
  color: ListColor
  placeCount: number
}

export interface SavedPlace {
  place: Place
  listIds: number[]
  savedAt: string
}

export interface PlaceDetail {
  place: Place
  listIds: number[]
}

export const listSavedLists = (signal?: AbortSignal) => apiRequest<SavedList[]>('GET', '/lists', { signal })

export const createSavedList = (name: string, color: ListColor) =>
  apiRequest<SavedList>('POST', '/lists', { json: { name, color } })

export const updateSavedList = (id: number, name: string, color: ListColor) =>
  apiRequest<SavedList>('PATCH', `/lists/${id}`, { json: { name, color } })

export const deleteSavedList = (id: number) => apiRequest<void>('DELETE', `/lists/${id}`)

export const listSavedPlaces = (signal?: AbortSignal) => apiRequest<SavedPlace[]>('GET', '/lists/places', { signal })

export const getPlaceDetail = (placeId: number, signal?: AbortSignal) =>
  apiRequest<PlaceDetail>('GET', `/places/${placeId}`, { signal })

export const setPlaceLists = (placeId: number, listIds: number[]) =>
  apiRequest<PlaceDetail>('PUT', `/places/${placeId}/lists`, { json: { listIds } })
