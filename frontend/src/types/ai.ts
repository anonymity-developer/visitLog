// AI contract. Source of truth: docs/data-api.md "AI 검색·일기 초안".

export interface AiCapabilities {
  /** Hidden AI tags and related-term search. */
  search: boolean
  /** Query and visit embeddings (vector search). */
  vectorSearch: boolean
  journalDraft: boolean
}

/** What the AI added to a search: related terms and whether a query vector was used. */
export interface SearchInterpretation {
  terms: string[]
  vector: boolean
}

export interface JournalDraft {
  title: string
  body: string
}
