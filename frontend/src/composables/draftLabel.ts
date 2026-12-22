import type { Draft } from '../types/api'
import { formatKoreanTime, formatShortDate } from './useDateFilter'

/** Name the analysis gives a place made only from photo GPS (see AnalysisProcessor.capturePlace). */
const CAPTURE_PLACE_NAME = '사진 촬영 위치'

/** The draft's place name, or "초안 N" while it only has the photo capture location or nothing. */
export function draftTitle(draft: Draft, index: number): string {
  const name = draft.place?.name
  return name && name !== CAPTURE_PLACE_NAME ? name : `초안 ${index + 1}`
}

/** "10월 3일 11:02 · 사진 2장" so drafts sharing a title can still be told apart. */
export function draftSummary(draft: Draft): string {
  const when = draft.localDate
    ? `${formatShortDate(draft.localDate)}${draft.localTime ? ` ${formatKoreanTime(draft.localTime)}` : ''}`
    : '날짜 미정'
  return `${when} · 사진 ${draft.photos.length}장`
}
