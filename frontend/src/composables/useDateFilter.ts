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

/** Formats a user-entered local date without any time zone conversion. null means the date is unknown. */
export function formatLocalDate(date: string | null): string {
  if (!date) return '날짜 미상'
  if (!DATE_PATTERN.test(date)) return date
  const [year, month, day] = date.split('-').map(Number)
  const weekday = new Date(year, month - 1, day).getDay()
  return `${year}년 ${month}월 ${day}일 (${WEEKDAYS[weekday]})`
}

export function formatLocalTime(time: string | null): string {
  return time ? time.slice(0, 5) : '시각 미정'
}
