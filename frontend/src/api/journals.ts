import { apiRequest, isApiError } from './client'

/** Eight face moods, positive to negative. `tint` colours the day on the calendar. */
export const MOODS = [
  { value: 'LOVED', icon: '🥰', label: '행복함', tint: '#ffe4ec' },
  { value: 'JOYFUL', icon: '😊', label: '즐거움', tint: '#fff3c4' },
  { value: 'EXCITED', icon: '🤩', label: '설렘', tint: '#efe4ff' },
  { value: 'CALM', icon: '😌', label: '편안함', tint: '#ddf4e4' },
  { value: 'NEUTRAL', icon: '😐', label: '보통', tint: '#eceff3' },
  { value: 'DISAPPOINTED', icon: '😞', label: '아쉬움', tint: '#e1ecff' },
  { value: 'SAD', icon: '😢', label: '슬픔', tint: '#dde7f5' },
  { value: 'TIRED', icon: '😴', label: '피곤함', tint: '#f4e9df' },
] as const

export type Mood = (typeof MOODS)[number]['value']

export interface Journal {
  localDate: string
  version: number
  title: string | null
  body: string | null
  mood: Mood | null
}

type JournalUpdate = Omit<Journal, 'localDate' | 'version'> & { version: number | null }

export const moodFor = (value: Mood | null | undefined) => MOODS.find((mood) => mood.value === value)

export function listJournals(query: { from?: string; to?: string }, signal?: AbortSignal) {
  return apiRequest<Journal[]>('GET', '/journals', { query, signal })
}

export function listJournalPage(
  query: { order: 'newest' | 'oldest'; cursor: string | null; limit: number; from?: string; to?: string; q?: string; ai?: boolean },
  signal?: AbortSignal,
) {
  return apiRequest<{ items: Journal[]; nextCursor: string | null }>('GET', '/journals/page', { query, signal })
}

export async function getJournal(date: string, signal?: AbortSignal) {
  try {
    return await apiRequest<Journal>('GET', `/journals/${date}`, { signal })
  } catch (error) {
    if (isApiError(error, 'NOT_FOUND')) return null
    throw error
  }
}

export function saveJournal(date: string, json: JournalUpdate, signal?: AbortSignal) {
  return apiRequest<Journal>('PUT', `/journals/${date}`, { json, signal })
}

export function deleteJournal(date: string, version: number, signal?: AbortSignal) {
  return apiRequest<void>('DELETE', `/journals/${date}`, { query: { version }, signal })
}
