<script setup lang="ts">
import { ChevronRight } from 'lucide-vue-next'
import { Calendar } from 'v-calendar'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { listJournals, moodFor, type Mood } from '../api/journals'
import { listVisits } from '../api/visits'
import { toIsoDate } from '../composables/dateFormat'

/**
 * Month calendar: a blue ring marks days with visits, and a journal's mood emoji on a tinted cell marks
 * days with a journal. A journal saved before moods were required shows a plain notebook. Every month is six
 * weeks tall, the days of the months around it faded and not selectable, so the height never changes.
 */
const props = defineProps<{
  /** Highlighted day (YYYY-MM-DD), if any. */
  selected?: string | null
  /** Hide the "today's mood" card below the month (e.g. inside a date picker sheet). */
  hideToday?: boolean
  /** Hide the legend under the month when the page shows it next to its own title. */
  hideLegend?: boolean
}>()

const emit = defineEmits<{ select: [date: string] }>()

// The diary day follows the Korean calendar, like the journal screens.
const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })
  .format(new Date())


const page = ref<{ month: number; year: number }>({ month: new Date().getMonth() + 1, year: new Date().getFullYear() })
const visitDays = ref<Set<string>>(new Set())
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
    visitDays.value = new Set(monthVisits.flatMap((visit) => visit.localDate ? [visit.localDate] : []))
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

// The selected day is drawn on the cell itself (is-selected), so it never stacks on the visit ring.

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
      :initial-page="page"
      :masks="{ title: 'YYYY년 MMMM' }"
      @dayclick="(day: { id: string; inMonth: boolean }) => day.inMonth && emit('select', day.id)"
      @did-move="onMove"
    >
      <template #day-content="{ day, dayProps, dayEvents }">
        <span
          v-bind="dayProps"
          :class="['mood-cell', { 'has-mood': moodOn(day.id), 'has-visit': visitDays.has(day.id), 'is-today-cell': day.id === today, 'is-selected': day.id === selected }]"
          :style="moodOn(day.id) ? { background: moodOn(day.id)!.tint } : undefined"
          :aria-label="[dayProps['aria-label'], visitDays.has(day.id) ? '기록 있음' : '', moodOn(day.id) ? `감정 ${moodOn(day.id)!.label}` : ''].filter(Boolean).join(', ')"
          v-on="dayEvents"
        >
          <span class="mood-num">{{ day.label }}</span>
          <span class="mood-emoji" aria-hidden="true">{{ moodOn(day.id)?.icon ?? (moods.has(day.id) ? '📔' : '') }}</span>
        </span>
      </template>
    </Calendar>

    <RouterLink v-if="!hideToday" :to="todayMood.hasJournal ? `/days/${today}` : `/days/${today}?write=1`" class="today-mood press" :class="{ 'is-set': todayInfo }">
      <span class="today-mood-icon" :style="todayInfo ? { background: todayInfo.tint } : undefined" aria-hidden="true">
        {{ todayInfo?.icon ?? '🙂' }}
      </span>
      <span class="cell-main">
        <span class="cell-title">
          <template v-if="todayInfo">오늘은 {{ todayInfo.label }}</template>
          <template v-else>오늘 감정은 어때요?</template>
        </span>
        <span class="cell-sub">
          <template v-if="todayInfo">눌러서 오늘 일기 보기</template>
          <template v-else-if="todayMood.hasJournal">일기에 감정을 골라 보세요</template>
          <template v-else>감정을 고르고 한 줄 남겨 보세요</template>
        </span>
      </span>
      <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
    </RouterLink>

    <p v-if="!hideLegend" class="calendar-legend">
      <span><i class="ring-visit"></i>기록</span>
      <span>😊 일기</span>
    </p>
  </div>
</template>

<style scoped>
.mood-wrap :deep(.vc-day) { min-height: 62px; }
.mood-wrap :deep(.vc-weeks) { padding-bottom: 6px; }
.mood-wrap :deep(.vc-day-content.mood-cell) {
  display: flex; flex-direction: column; align-items: center; justify-content: flex-start; gap: 1px;
  width: 40px; height: 52px; margin: 2px auto 0; padding-top: 6px; border-radius: 14px;
  font-size: 15px; font-weight: 500; line-height: 1.2;
}
.mood-wrap :deep(.vc-day-content.mood-cell.has-mood) { font-weight: 700; }
.mood-wrap :deep(.vc-day-content.mood-cell.has-visit) { box-shadow: inset 0 0 0 2px var(--primary); font-weight: 700; }
.mood-wrap :deep(.vc-day-content.mood-cell.is-selected) { box-shadow: inset 0 0 0 2.5px var(--text); font-weight: 700; }
.mood-wrap :deep(.vc-day-content.mood-cell.is-today-cell .mood-num) { color: var(--primary); font-weight: 700; }
.mood-wrap :deep(.vc-day.is-not-in-month .mood-cell) { opacity: 1; color: var(--text-4); font-weight: 400; box-shadow: none; background: none !important; pointer-events: none; }
.mood-wrap :deep(.vc-day.is-not-in-month .mood-num) { opacity: 1; color: var(--text-4); }
.mood-wrap :deep(.vc-day.is-not-in-month .mood-emoji) { visibility: hidden; }
.mood-emoji { min-height: 20px; font-size: 17px; line-height: 20px; }
.mood-wrap :deep(.vc-dots) { bottom: 0; }
.mood-wrap :deep(.vc-highlight) { width: 44px; height: 56px; border-radius: 16px; }

.today-mood { display: flex; align-items: center; gap: 14px; margin-top: 10px; padding: 14px 16px 14px 14px; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }
.today-mood-icon { flex: none; display: grid; place-items: center; width: 44px; height: 44px; border-radius: 16px; background: var(--fill); font-size: 24px; }
.today-mood:not(.is-set) .today-mood-icon { filter: grayscale(1); opacity: .6; }

.calendar-legend { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 10px 4px 0; color: var(--text-3); font-size: 13px; }
.calendar-legend span { display: inline-flex; align-items: center; gap: 6px; }
.ring-visit { display: inline-block; width: 12px; height: 12px; border-radius: 4px; box-shadow: inset 0 0 0 2px var(--primary); }
</style>
