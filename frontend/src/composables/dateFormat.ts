/** Date helpers for local visit dates (YYYY-MM-DD) and times; no time zone shifts. */
const DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']

/** Local calendar date as YYYY-MM-DD (no UTC shift). */
export function toIsoDate(date: Date): string {
  return [date.getFullYear(), String(date.getMonth() + 1).padStart(2, '0'), String(date.getDate()).padStart(2, '0')].join('-')
}

/** "12월 20일 토요일" style heading; null means the date is unknown. */
export function formatDayHeading(date: string | null): string {
  if (!date || !DATE_PATTERN.test(date)) return '날짜 미정'
  const [year, month, day] = date.split('-').map(Number)
  const weekday = new Date(year, month - 1, day).getDay()
  const sameYear = year === new Date().getFullYear()
  return `${sameYear ? '' : `${year}년 `}${month}월 ${day}일 ${WEEKDAYS[weekday]}요일`
}

/** "12월 20일" short date. */
export function formatShortDate(date: string | null): string {
  if (!date || !DATE_PATTERN.test(date)) return '날짜 미정'
  const [, month, day] = date.split('-').map(Number)
  return `${month}월 ${day}일`
}

/** "오후 4:10" from HH:mm[:ss]. */
export function formatKoreanTime(time: string | null): string {
  if (!time) return '시각 미정'
  const [h, m] = time.split(':').map(Number)
  const half = h < 12 ? '오전' : '오후'
  const hour = h % 12 === 0 ? 12 : h % 12
  return `${half} ${hour}:${String(m).padStart(2, '0')}`
}

/** "12월 20일 (토)" body-line date, with the year when it is not this year. No time zone conversion. */
export function formatLocalDate(date: string | null): string {
  if (!date) return '날짜 미정'
  if (!DATE_PATTERN.test(date)) return date
  const [year, month, day] = date.split('-').map(Number)
  const weekday = new Date(year, month - 1, day).getDay()
  const sameYear = year === new Date().getFullYear()
  return `${sameYear ? '' : `${year}년 `}${month}월 ${day}일 (${WEEKDAYS[weekday]})`
}

/** Same "오후 4:10" style as formatKoreanTime, kept for existing callers. */
export function formatLocalTime(time: string | null): string {
  return formatKoreanTime(time)
}
