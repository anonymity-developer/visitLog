// Fixed AI keyword list. Source of truth: docs/data-api.md "AI 키워드 분류·검색·일기 초안".
// Order matches the server's keyword order; a visit has at most MAX_VISIT_KEYWORDS.

export const KEYWORDS = [
  { code: 'restaurant', label: '맛집', icon: '🍽️' },
  { code: 'cafe', label: '카페', icon: '☕' },
  { code: 'dessert', label: '디저트', icon: '🍰' },
  { code: 'bar', label: '술집', icon: '🍻' },
  { code: 'sea', label: '바다', icon: '🌊' },
  { code: 'mountain', label: '산', icon: '⛰️' },
  { code: 'nature', label: '공원·자연', icon: '🌳' },
  { code: 'night_view', label: '야경', icon: '🌃' },
  { code: 'exhibition', label: '전시·박물관', icon: '🖼️' },
  { code: 'heritage', label: '역사·문화', icon: '🏯' },
  { code: 'street', label: '거리·골목', icon: '🚶' },
  { code: 'shopping', label: '쇼핑', icon: '🛍️' },
  { code: 'performance', label: '공연·축제', icon: '🎭' },
  { code: 'activity', label: '액티비티', icon: '🏄' },
  { code: 'stay', label: '숙소', icon: '🏨' },
  { code: 'pet', label: '반려동물', icon: '🐶' },
] as const

export type KeywordCode = (typeof KEYWORDS)[number]['code']
export type KeywordDef = (typeof KEYWORDS)[number]

export const MAX_VISIT_KEYWORDS = 3

export type KeywordSource = 'AI' | 'USER'

export interface VisitKeyword {
  code: KeywordCode
  source: KeywordSource
}

/** null: the visit has not been queued for classification yet. */
export type KeywordStatus = 'QUEUED' | 'DONE' | 'FAILED' | 'SKIPPED' | null

export interface AiCapabilities {
  keywords: boolean
  journalDraft: boolean
}

export interface SearchInterpretation {
  keywords: KeywordCode[]
}

export interface JournalDraft {
  title: string
  body: string
}

const BY_CODE = new Map<string, KeywordDef>(KEYWORDS.map((keyword) => [keyword.code, keyword]))

/** Definition for a code, or undefined for codes this build does not know. */
export const keywordFor = (code: string): KeywordDef | undefined => BY_CODE.get(code)

export const keywordLabel = (code: string): string => BY_CODE.get(code)?.label ?? code

/** Sorts codes into the fixed list order and drops unknown ones. */
export const sortKeywordCodes = (codes: Iterable<string>): KeywordCode[] =>
  KEYWORDS.filter((keyword) => [...codes].includes(keyword.code)).map((keyword) => keyword.code)
