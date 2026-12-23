<script setup lang="ts">
import { onClickOutside } from '@vueuse/core'
import { ChevronDown, ChevronRight } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { listDayPage, type Day } from '../api/days'
import DayVisitRow from '../components/DayVisitRow.vue'
import FeedFooter from '../components/FeedFooter.vue'
import JournalCard from '../components/JournalCard.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { listJournals } from '../api/journals'
import { listVisits } from '../api/visits'
import { formatDayHeading, formatKoreanTime, toIsoDate } from '../composables/dateFormat'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Place, Visit } from '../types/api'


/**
 * Year and month dropdowns, both 전체 by default: 전체 is every day (scrolling on), a year alone is that year,
 * a year and a month is that month (empty when nothing was recorded then). The month needs a year.
 */
const thisMonth = toIsoDate(new Date()).slice(0, 7)
const thisYear = Number(thisMonth.slice(0, 4))
const year = ref<number | null>(null)
const monthNumber = ref<number | null>(null)
const firstYear = ref(thisYear)
const pad = (value: number) => String(value).padStart(2, '0')
const range = computed(() => {
  if (year.value === null) return {}
  if (monthNumber.value === null) return { from: `${year.value}-01-01`, to: `${year.value}-12-31` }
  const last = new Date(year.value, monthNumber.value, 0).getDate()
  return { from: `${year.value}-${pad(monthNumber.value)}-01`, to: `${year.value}-${pad(monthNumber.value)}-${pad(last)}` }
})
const periodLabel = computed(() => (year.value === null ? '' : monthNumber.value === null ? `${year.value}년` : `${year.value}년 ${monthNumber.value}월`))

const { items: days, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Day>({
  key: (day) => day.localDate,
  load: (cursor, signal) => listDayPage({ order: 'newest', limit: 10, cursor, ...range.value }, signal),
})
watch(range, () => {
  void reset()
  window.scrollTo({ top: 0 })
}, { immediate: true })

// The oldest recorded day decides which years the dropdown offers.
void listDayPage({ order: 'oldest', limit: 1 })
  .then((page) => { firstYear.value = Number((page.items[0]?.localDate ?? thisMonth).slice(0, 4)) })
  .catch(() => undefined)
const years = computed(() => Array.from({ length: thisYear - firstYear.value + 1 }, (_, index) => thisYear - index))

/** Months of the chosen year that have a visit or a journal, marked in the month dropdown. */
const markedMonths = ref<Set<string>>(new Set())
watch(year, async (value, _, onCleanup) => {
  markedMonths.value = new Set()
  if (value === null) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  const span = { from: `${value}-01-01`, to: `${value}-12-31` }
  try {
    const [visits, journals] = await Promise.all([listVisits(span, controller.signal), listJournals(span, controller.signal)])
    if (controller.signal.aborted) return
    markedMonths.value = new Set([...visits.flatMap((visit) => (visit.localDate ? [visit.localDate.slice(0, 7)] : [])),
      ...journals.map((journal) => journal.localDate.slice(0, 7))])
  } catch {
    // Marks only help; every month can still be chosen.
  }
})
const months = computed(() => Array.from({ length: 12 }, (_, index) => {
  const value = `${year.value}-${pad(index + 1)}`
  return { number: index + 1, future: value > thisMonth, marked: markedMonths.value.has(value) }
}))

const menu = ref<'year' | 'month' | null>(null)
const periodBar = ref<HTMLElement | null>(null)
onClickOutside(periodBar, () => { menu.value = null })
function toggle(which: 'year' | 'month') {
  menu.value = menu.value === which ? null : which
}
function pickYear(value: number | null) {
  menu.value = null
  year.value = value
  // A month in the future of the new year falls back to the whole year.
  if (value === null || (monthNumber.value !== null && `${value}-${pad(monthNumber.value)}` > thisMonth)) monthNumber.value = null
}
function pickMonth(value: number | null) {
  menu.value = null
  monthNumber.value = value
}

const weather = useVisitWeather(() => days.value.flatMap((day) => day.visits.map((visit) => visit.id)), { appendOnly: true })

/**
 * A day's weather: the first visit (in time order) that has one, at that visit's place. The region is the
 * place's city or district; " 외" means the day's visits were in more than one weather area.
 */
function dayWeather(day: Day) {
  const found = day.visits.filter((visit) => weather.value[visit.id])
  if (!found.length) return null
  const first = found[0]
  const words = (first.place?.address ?? '').split(/\s+/).filter(Boolean)
  const areas = new Set(found.map((visit) => weather.value[visit.id].areaKey))
  const region = words[1] ?? words[0] ?? null
  return { weather: weather.value[first.id], region: region && areas.size > 1 ? `${region} 외` : region }
}

/** One row per place: several visits to the same place on one day share a row. */
interface PlaceRow {
  key: string
  place: Place | null
  visits: Visit[]
  photoCount: number
  cover: string | null
  rating: number | null
  note: string | null
}

function placeRows(day: Day): PlaceRow[] {
  const rows = new Map<string, PlaceRow>()
  for (const visit of day.visits) {
    const key = visit.place ? `p${visit.place.id}` : `v${visit.id}`
    const row = rows.get(key) ?? { key, place: visit.place, visits: [], photoCount: 0, cover: null, rating: null, note: null }
    row.visits.push(visit)
    row.photoCount += visit.photos.length
    row.cover ??= visit.photos[0]?.thumbnailUrl ?? null
    row.note ??= visit.note || null
    rows.set(key, row)
  }
  for (const row of rows.values()) {
    const rated = row.visits.flatMap((visit) => (visit.rating == null ? [] : [visit.rating]))
    row.rating = rated.length ? rated.reduce((sum, value) => sum + value, 0) / rated.length : null
  }
  return [...rows.values()]
}

function rowLink(day: Day, row: PlaceRow) {
  return row.visits.length === 1 ? `/visits/${row.visits[0].id}` : `/days/${day.localDate}`
}

function rowSub(row: PlaceRow) {
  const time = formatKoreanTime(row.visits[0].localTime)
  const more = row.visits.length > 1 ? ` 외 ${row.visits.length - 1}번` : ''
  return `${time}${more} · 사진 ${row.photoCount}장`
}

const empty = computed(() => !initialLoading.value && !error.value && days.value.length === 0)
</script>

<template>
  <h1 class="sr-only">Days</h1>
  <!-- A year and a month menu, 전체 by default. -->
  <div ref="periodBar" class="period-bar" @keydown.esc="menu = null">
    <button type="button" class="period-button" :aria-expanded="menu === 'year'" aria-haspopup="listbox" @click="toggle('year')">
      <span class="tnum">{{ year === null ? '전체 년도' : `${year}년` }}</span><ChevronDown :size="16" aria-hidden="true" />
    </button>
    <button type="button" class="period-button" :aria-expanded="menu === 'month'" aria-haspopup="listbox"
      :disabled="year === null" @click="toggle('month')">
      <span class="tnum">{{ monthNumber === null ? '전체 월' : `${monthNumber}월` }}</span><ChevronDown :size="16" aria-hidden="true" />
    </button>

    <div v-if="menu === 'year'" class="pop-menu period-menu is-year" role="listbox" aria-label="년도">
      <button type="button" role="option" class="pop-option period-option" :aria-selected="year === null" @click="pickYear(null)">전체</button>
      <button v-for="value in years" :key="value" type="button" role="option" class="pop-option period-option tnum"
        :aria-selected="year === value" @click="pickYear(value)">{{ value }}년</button>
    </div>
    <div v-else-if="menu === 'month'" class="pop-menu period-menu is-month" role="listbox" aria-label="월">
      <button type="button" role="option" class="pop-option period-option is-all" :aria-selected="monthNumber === null" @click="pickMonth(null)">
        {{ year }}년 전체
      </button>
      <div class="period-months">
        <button v-for="item in months" :key="item.number" type="button" role="option" class="period-month tnum"
          :aria-selected="monthNumber === item.number" :disabled="item.future" @click="pickMonth(item.number)">
          {{ item.number }}월<span v-if="item.marked" class="period-dot" aria-hidden="true"></span>
          <span v-if="item.marked" class="sr-only">, 기록 있음</span>
        </button>
      </div>
      <p class="period-legend"><span class="period-dot" aria-hidden="true"></span> 기록이나 일기가 있는 달</p>
    </div>
  </div>

  <StateMessage v-if="initialLoading" kind="loading" title="하루 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="error && !days.length" kind="error" title="하루 기록을 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage v-else-if="empty && year !== null" kind="empty" :title="`${periodLabel}에는 기록한 날이 없어요`" />
  <StateMessage v-else-if="empty" kind="empty" title="아직 기록한 날이 없어요" description="사진을 올리거나 일기를 쓰면 하루가 쌓여요.">
    <RouterLink to="/upload" class="button button-primary">사진 올리기</RouterLink>
  </StateMessage>

  <ol v-else class="days" aria-label="날짜별 기록">
    <li v-for="day in days" :key="day.localDate" class="day">
      <header class="group-header day-header">
        <h2 class="tnum">
          <RouterLink :to="{ name: 'day', params: { localDate: day.localDate } }">{{ formatDayHeading(day.localDate) }}</RouterLink>
        </h2>
        <WeatherLabel v-if="dayWeather(day)" :weather="dayWeather(day)!.weather" :region="dayWeather(day)!.region" compact class="day-weather" />
        <RouterLink :to="{ name: 'day', params: { localDate: day.localDate } }" class="day-open">
          상세 보기 <ChevronRight :size="16" aria-hidden="true" />
        </RouterLink>
      </header>

      <JournalCard v-if="day.journal" :journal="day.journal" :to="{ name: 'day', params: { localDate: day.localDate } }" class="day-journal" />

      <ul v-if="day.visits.length" class="cell-list day-places">
        <li v-for="row in placeRows(day)" :key="row.key">
          <DayVisitRow :to="rowLink(day, row)" :cover="row.cover" :title="row.place?.name ?? null" :sub="rowSub(row)"
            :note="row.note" :rating="row.rating" />
        </li>
      </ul>
    </li>
  </ol>

  <div v-if="hasMore && days.length" ref="sentinel">
    <FeedFooter :loading="loadingMore" :error="error" @load="loadMore" />
  </div>


</template>

<style scoped>
.period-bar { position: relative; display: grid; grid-template-columns: 1fr 1fr; gap: 2px; margin: 4px 0 14px; padding: 3px; border-radius: 12px; background: var(--fill); }
.period-button {
  display: inline-flex; align-items: center; justify-content: center; gap: 4px; min-height: 36px; border: 0;
  border-radius: 10px; background: var(--card); color: var(--text); font: inherit; font-size: 14px; font-weight: 600;
  box-shadow: 0 1px 3px rgba(2, 32, 71, 0.1); cursor: pointer;
}
.period-button svg { color: var(--text-3); transition: transform .15s; }
.period-button[aria-expanded="true"] svg { transform: rotate(180deg); }
.period-button:disabled { background: none; box-shadow: none; color: var(--text-3); cursor: default; }
.period-menu.is-year { left: 0; width: calc(50% - 1px); max-height: 280px; overflow-y: auto; }
.period-menu.is-month { right: 0; width: calc(50% - 1px); padding: 6px; }
.period-option.is-all { min-height: 36px; margin-bottom: 4px; font-size: 14px; text-align: center; }
.period-months { display: grid; grid-template-columns: repeat(3, 1fr); gap: 4px; }
.period-month {
  position: relative; min-height: 36px; border: 0; border-radius: 10px; background: none; color: var(--text);
  font: inherit; font-size: 14px; font-weight: 600; cursor: pointer;
}
.period-month[aria-selected="true"] { background: var(--text); color: var(--card); }
.period-month:disabled { opacity: .35; cursor: default; }
.period-dot { display: inline-block; width: 5px; height: 5px; border-radius: 50%; background: var(--primary); }
.period-month .period-dot { position: absolute; bottom: 3px; left: 50%; margin-left: -2.5px; }
.period-legend { display: flex; align-items: center; gap: 5px; margin: 6px 6px 2px; color: var(--text-3); font-size: 11px; }
.days { margin: 0; padding: 0; list-style: none; }
.day { margin-bottom: 20px; }
.day-header { display: flex; align-items: center; gap: 8px; }
.day-header h2 a { color: inherit; text-decoration: none; }
.day-weather { color: var(--text-3); font-size: 13px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.day-open { display: inline-flex; flex: none; align-items: center; margin-left: auto; color: var(--text-3); font-size: 13px; font-weight: 600; text-decoration: none; }
.day-journal { margin-bottom: 8px; }
</style>
