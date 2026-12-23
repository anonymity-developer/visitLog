import type { AiCapabilities, JournalDraft, SearchInterpretation } from '../types/ai'
import { apiRequest } from './client'

const DISABLED: AiCapabilities = { search: false, vectorSearch: false, journalDraft: false }
let capabilities: Promise<AiCapabilities> | null = null

/** Forgets the cached answer: AI features depend on who is signed in and on their AI consent. */
export function resetAiCapabilities() {
  capabilities = null
}

/** AI availability, fetched once per session. A failed check hides AI controls and is retried next call. */
export function getAiCapabilities(): Promise<AiCapabilities> {
  capabilities ??= apiRequest<AiCapabilities>('GET', '/ai/capabilities').catch(() => {
    capabilities = null
    return DISABLED
  })
  return capabilities
}

export const interpretSearch = (q: string, signal?: AbortSignal) =>
  apiRequest<SearchInterpretation>('GET', '/search/interpret', { query: { q }, signal })

/** Draft only; the server does not save it. `mood` is the form's pick; `keywords` are needed on a day without visits. */
export const draftJournal = (localDate: string, hints: { mood?: string | null; keywords?: string }, signal?: AbortSignal) =>
  apiRequest<JournalDraft>('POST', `/journals/${localDate}/draft`, {
    json: { mood: hints.mood || null, keywords: hints.keywords?.trim() || null },
    signal,
  })
