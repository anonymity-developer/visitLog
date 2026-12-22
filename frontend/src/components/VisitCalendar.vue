<script setup lang="ts">
import { ChevronRight } from 'lucide-vue-next'
import { Calendar } from 'v-calendar'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { listJournals, moodFor, type Mood } from '../api/journals'
import { listVisits } from '../api/visits'
import { toIsoDate } from '../composables/useDateFilter'

/**
 * Month calendar. Days with a journal mood show the mood emoji on a tinted cell;
 * a blue dot marks days with visits, an orange dot a journal without a mood.
 */
const props = defineProps<{
  /** Highlighted day (YYYY-MM-DD), if any. */
  selected?: string | null
}>()

const emit = defineEmits<{ select: [date: string] }>()

// The diary day follows the Korean calendar, like the journal screens.
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })
  .format(new Date())

const MOOD_TINT: Record<Mood, string> = {
  JOYFUL: '#fff3c4',
  CALM: '#ddf4e4',
  EXCITED: '#efe4ff',
  NEUTRAL: '#eceff3',
  DISAPPOINTED: '#e1ecff',
  TIRED: '#f4e9df',
}

const page = ref<{ month: number; year: number }>({ month: new Date().getMonth() + 1, year: new Date().getFullYear() })
const visitDays = ref<string[]>([])
const moods = ref<Map<string, Mood | null>>(new Map())
const todayMood = ref<{ loaded: boolean; mood: Mood | null; hasJournal: boolean }>({ loaded: false, mood: null, hasJournal: false })
let controller: AbortController | null = null

async function loadMarks() {
  controller?.abort()
  controller = new AbortController()
  const { signal } = controller
  const { year, month } = page.value
  const query = { from: toIsoDate(new Date(year, month - 1, 1)), to: toIsoDate(new Date(year, month, 0)) }
  try {
    const [monthVisits, monthJournals] = await Promise.all([listVisits(query, signal), listJournals(query, signal)])
    if (signal.aborted) return
    visitDays.value = monthVisits.flatMap((visit) => visit.localDate ? [visit.localDate] : [])
    moods.value = new Map(monthJournals.map((journal) => [journal.localDate, journal.mood]))
  } catch {
    // Marks are a convenience; the calendar still works without them.
  }
}

async function loadToday() {
  try {
    const [journal] = await listJournals({ from: today, to: today })
    todayMood.value = { loaded: true, mood: journal?.mood ?? null, hasJournal: !!journal }
  } catch {
    todayMood.value = { loaded: true, mood: null, hasJournal: false }
  }
}

watch(page, loadMarks, { immediate: true, deep: true })
void loadToday()
onBeforeUnmount(() => controller?.abort())

function toDate(iso: string) {
  const [y, m, d] = iso.split('-').map(Number)
  return new Date(y, m - 1, d)
}

const attributes = computed(() => {
  const journalsWithoutMood = [...moods.value.entries()].filter(([, mood]) => !mood).map(([date]) => toDate(date))
  const list: object[] = [
    { key: 'visits', dot: { color: 'blue' }, dates: [...new Set(visitDays.value)].map(toDate) },
    { key: 'journals', dot: { color: 'orange' }, dates: journalsWithoutMood },
  ]
  if (props.selected) list.push({ key: 'selected', highlight: { color: 'blue', fillMode: 'outline' }, dates: toDate(props.selected) })
  return list
})

function moodOn(date: string) {
  return moodFor(moods.value.get(date) ?? null) ?? null
}

const todayInfo = computed(() => moodFor(todayMood.value.mood) ?? null)

function onMove(pages: Array<{ month: number; year: number }>) {
  const first = pages[0]
  if (first && (first.month !== page.value.month || first.year !== page.value.year)) {
    page.value = { month: first.month, year: first.year }
  }
}
</script>

<template>
  <div class="mood-wrap">
    <Calendar
      class="vl-calendar mood-calendar"
      locale="ko"
      color="blue"
      expanded
      borderless
      :attributes="attributes"
      :initial-page="page"
      :masks="{ title: 'YYYY년 MMMM' }"
      @dayclick="(day: { id: string }) => emit('select', day.id)"
      @did-move="onMove"
    >
      <template #day-content="{ day, dayProps, dayEvents }">
        <span
          v-bind="dayProps"
          :class="['mood-cell', { 'has-mood': moodOn(day.id), 'is-today-cell': day.id === today }]"
          :style="moodOn(day.id) ? { background: MOOD_TINT[moods.get(day.id)!] } : undefined"
          :aria-label="moodOn(day.id) ? `${dayProps['aria-label']}, 기분 ${moodOn(day.id)!.label}` : dayProps['aria-label']"
          v-on="dayEvents"
        >
          <span class="mood-num">{{ day.label }}</span>
          <span class="mood-emoji" aria-hidden="true">{{ moodOn(day.id)?.icon ?? '' }}</span>
        </span>
      </template>
    </Calendar>

    <RouterLink :to="`/days/${today}`" class="today-mood press" :class="{ 'is-set': todayInfo }">
      <span class="today-mood-icon" :style="todayInfo ? { background: MOOD_TINT[todayMood.mood!] } : undefined" aria-hidden="true">
        {{ todayInfo?.icon ?? '🙂' }}
      </span>
      <span class="cell-main">
        <span class="cell-title">
          <template v-if="todayInfo">오늘은 {{ todayInfo.label }}</template>
          <template v-else>오늘 기분은 어때요?</template>
        </span>
        <span class="cell-sub">
          <template v-if="todayInfo">눌러서 오늘 일기 보기</template>
          <template v-else-if="todayMood.hasJournal">일기에 기분을 골라 보세요</template>
          <template v-else>기분을 고르고 한 줄 남겨 보세요</template>
        </span>
      </span>
      <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
    </RouterLink>

    <p class="calendar-legend">
      <span><i class="dot dot-visit"></i>방문</span>
      <span><i class="dot dot-journal"></i>일기</span>
      <span>☺️ 그날 기분</span>
    </p>
  </div>
</template>

<style scoped>
.mood-wrap :deep(.vc-day) { min-height: 62px; }
.mood-wrap :deep(.vc-day-content.mood-cell) {
  display: flex; flex-direction: column; align-items: center; justify-content: flex-start; gap: 1px;
  width: 40px; height: 52px; margin: 2px auto 0; padding-top: 6px; border-radius: 14px;
  font-size: 15px; font-weight: 500; line-height: 1.2;
}
.mood-wrap :deep(.vc-day-content.mood-cell.has-mood) { font-weight: 700; }
.mood-wrap :deep(.vc-day-content.mood-cell.is-today-cell .mood-num) { color: var(--primary); font-weight: 700; }
.mood-wrap :deep(.vc-day.is-not-in-month .mood-cell) { opacity: 0; }
.mood-emoji { min-height: 20px; font-size: 17px; line-height: 20px; }
.mood-wrap :deep(.vc-dots) { bottom: 0; }
.mood-wrap :deep(.vc-highlight) { width: 44px; height: 56px; border-radius: 16px; }

.today-mood { display: flex; align-items: center; gap: 14px; margin-top: 10px; padding: 14px 16px 14px 14px; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }
.today-mood-icon { flex: none; display: grid; place-items: center; width: 44px; height: 44px; border-radius: 16px; background: var(--fill); font-size: 24px; }
.today-mood:not(.is-set) .today-mood-icon { filter: grayscale(1); opacity: .6; }

.calendar-legend { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 10px 4px 0; color: var(--text-3); font-size: 13px; }
.calendar-legend span { display: inline-flex; align-items: center; gap: 6px; }
.dot { display: inline-block; width: 6px; height: 6px; border-radius: 50%; }
.dot-visit { background: #3182f6; }
.dot-journal { background: #fe9800; }
</style>
