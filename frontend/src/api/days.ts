import { apiRequest } from './client'
import type { Journal } from './journals'
import type { Visit } from '../types/api'

/** One date of the Days feed: its visits in time order (untimed last) and its journal, if any. */
export interface Day {
  localDate: string
  visits: Visit[]
  journal: Journal | null
}

export function listDayPage(
  query: { order?: 'newest' | 'oldest'; cursor?: string | null; limit?: number; from?: string; to?: string },
  signal?: AbortSignal,
) {
  return apiRequest<{ items: Day[]; nextCursor: string | null }>('GET', '/days/page', { query, signal })
}
