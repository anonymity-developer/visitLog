import { computed, ref } from 'vue'
import type { VisitQuery } from '../types/api'

// Module-level state shared by the timeline and the map.
// Both bounds are inclusive local visit dates (YYYY-MM-DD); '' means open-ended.
const from = ref('')
const to = ref('')

const DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/

export function useDateFilter() {
  const isValid = computed(() => !from.value || !to.value || from.value <= to.value)

  const isSingleDay = computed(() => from.value !== '' && from.value === to.value)

  const query = computed<VisitQuery>(() => {
    const result: VisitQuery = {}
    if (from.value) result.from = from.value
    if (to.value) result.to = to.value
    return result
  })

  const label = computed(() => {
    if (!from.value && !to.value) return '전체 기간'
    if (isSingleDay.value) return formatLocalDate(from.value)
    if (from.value && to.value) return `${formatLocalDate(from.value)} ~ ${formatLocalDate(to.value)}`
    if (from.value) return `${formatLocalDate(from.value)}부터`
    return `${formatLocalDate(to.value)}까지`
  })

  function setAll() {
    from.value = ''
    to.value = ''
  }

  function setDay(date: string) {
    if (!DATE_PATTERN.test(date)) return
    from.value = date
    to.value = date
  }

  function setRange(nextFrom: string, nextTo: string) {
    from.value = nextFrom
    to.value = nextTo
  }

  return { from, to, isValid, isSingleDay, query, label, setAll, setDay, setRange }
}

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

/** "12월" month heading, with the year when it is not this year. */
export function formatMonthHeading(date: string): string {
  if (!DATE_PATTERN.test(date)) return '날짜 미정'
  const [year, month] = date.split('-').map(Number)
  return `${year === new Date().getFullYear() ? '' : `${year}년 `}${month}월`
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
