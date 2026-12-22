<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { listJournals, MOODS, moodFor, type Mood } from '../api/journals'
import { listVisits } from '../api/visits'
import StateMessage from './StateMessage.vue'

interface DayCell {
  date: string
  day: number
  visitCount: number
  mood: (typeof MOODS)[number] | undefined
  isToday: boolean
  isFuture: boolean
}

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']

const pad = (value: number) => String(value).padStart(2, '0')
const isoDate = (year: number, month: number, day: number) => `${year}-${pad(month + 1)}-${pad(day)}`

const now = new Date()
const today = isoDate(now.getFullYear(), now.getMonth(), now.getDate())
const year = ref(now.getFullYear())
const month = ref(now.getMonth()) // 0-based
const visitCounts = ref(new Map<string, number>())
const moods = ref(new Map<string, Mood>())
const status = ref<'loading' | 'ready' | 'error'>('loading')
let controller: AbortController | undefined

const daysInMonth = computed(() => new Date(year.value, month.value + 1, 0).getDate())
const leadingBlanks = computed(() => new Date(year.value, month.value, 1).getDay())
const isCurrentMonth = computed(() => year.value === now.getFullYear() && month.value === now.getMonth())
const monthLabel = computed(() => `${year.value}년 ${month.value + 1}월`)

const cells = computed<DayCell[]>(() =>
  Array.from({ length: daysInMonth.value }, (_, index) => {
    const date = isoDate(year.value, month.value, index + 1)
    return {
      date,
      day: index + 1,
      visitCount: visitCounts.value.get(date) ?? 0,
      mood: moodFor(moods.value.get(date)),
      isToday: date === today,
      isFuture: date > today,
    }
  }),
)

const moodSummary = computed(() =>
  MOODS.map((mood) => ({ ...mood, count: [...moods.value.values()].filter((value) => value === mood.value).length })),
)

function cellLabel(cell: DayCell) {
  const parts = [`${month.value + 1}월 ${cell.day}일`]
  if (cell.isToday) parts.push('오늘')
  if (cell.visitCount) parts.push(`방문 ${cell.visitCount}건`)
  if (cell.mood) parts.push(`기분 ${cell.mood.label}`)
  if (!cell.visitCount && !cell.mood) parts.push('일기 쓰기')
  return parts.join(', ')
}

async function load() {
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  const from = isoDate(year.value, month.value, 1)
  const to = isoDate(year.value, month.value, daysInMonth.value)
  status.value = 'loading'
  try {
    const [visits, journals] = await Promise.all([
      listVisits({ from, to }, signal),
      listJournals({ from, to }, signal),
    ])
    if (signal.aborted) return
    const counts = new Map<string, number>()
    for (const visit of visits) {
      if (visit.localDate) counts.set(visit.localDate, (counts.get(visit.localDate) ?? 0) + 1)
    }
    visitCounts.value = counts
    moods.value = new Map(journals.flatMap((journal) => journal.mood ? [[journal.localDate, journal.mood] as const] : []))
    status.value = 'ready'
  } catch {
    if (!signal.aborted) status.value = 'error'
  }
}

function shift(delta: number) {
  const next = new Date(year.value, month.value + delta, 1)
  year.value = next.getFullYear()
  month.value = next.getMonth()
  void load()
}

function goToday() {
  year.value = now.getFullYear()
  month.value = now.getMonth()
  void load()
}

onMounted(load)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="mood-calendar" aria-labelledby="calendar-title">
    <header class="calendar-head">
      <h2 id="calendar-title">기록 달력</h2>
      <div class="calendar-nav">
        <button type="button" class="button" aria-label="이전 달" @click="shift(-1)">←</button>
        <p class="calendar-month" aria-live="polite">{{ monthLabel }}</p>
        <button type="button" class="button" aria-label="다음 달" @click="shift(1)">→</button>
        <button v-if="!isCurrentMonth" type="button" class="button calendar-today" @click="goToday">이번 달</button>
      </div>
    </header>

    <ul class="mood-summary" :aria-label="`${monthLabel} 기분별 일수`">
      <li v-for="mood in moodSummary" :key="mood.value" :class="{ 'is-zero': !mood.count }" :title="mood.label">
        <span aria-hidden="true">{{ mood.icon }}</span>
        <span class="sr-only">{{ mood.label }}</span>
        <strong>{{ mood.count }}</strong>
      </li>
    </ul>

    <StateMessage v-if="status === 'error'" kind="error" title="달력 기록을 불러오지 못했어요" @retry="load" />
    <div v-else class="calendar-grid" :class="{ 'is-loading': status === 'loading' }" :aria-busy="status === 'loading'">
      <span v-for="weekday in WEEKDAYS" :key="weekday" class="calendar-weekday" aria-hidden="true">{{ weekday }}</span>
      <span v-for="blank in leadingBlanks" :key="`blank-${blank}`" class="calendar-blank" aria-hidden="true"></span>
      <template v-for="cell in cells" :key="cell.date">
        <span v-if="cell.isFuture" class="calendar-day is-future">
          <span class="calendar-date">{{ cell.day }}</span>
        </span>
        <RouterLink
          v-else
          :to="`/days/${cell.date}`"
          class="calendar-day"
          :class="{ 'is-today': cell.isToday, 'has-visit': cell.visitCount, 'has-mood': cell.mood }"
          :aria-label="cellLabel(cell)"
          :aria-current="cell.isToday ? 'date' : undefined"
        >
          <span class="calendar-date">{{ cell.day }}</span>
          <span v-if="cell.visitCount" class="calendar-check" aria-hidden="true">✓</span>
          <span v-if="cell.mood" class="calendar-mood" aria-hidden="true">{{ cell.mood.icon }}</span>
        </RouterLink>
      </template>
    </div>
    <p class="calendar-legend muted small">✓ 방문 기록 · 표정은 그날 일기의 기분이에요. 날짜를 누르면 그날 일기를 쓰거나 볼 수 있어요.</p>
  </section>
</template>
