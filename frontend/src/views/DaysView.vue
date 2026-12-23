<script setup lang="ts">
import { ChevronRight } from 'lucide-vue-next'
import { computed } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { listDayPage, type Day } from '../api/days'
import DayVisitRow from '../components/DayVisitRow.vue'
import FeedFooter from '../components/FeedFooter.vue'
import JournalCard from '../components/JournalCard.vue'
import StateMessage from '../components/StateMessage.vue'
import VisitCalendar from '../components/VisitCalendar.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import BottomSheet from '../components/ui/BottomSheet.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatDayHeading, formatKoreanTime } from '../composables/useDateFilter'
import { useDaysCalendar } from '../composables/useDaysCalendar'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Place, Visit } from '../types/api'

const router = useRouter()

const { items: days, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Day>({
  key: (day) => day.localDate,
  load: (cursor, signal) => listDayPage({ order: 'newest', limit: 10, cursor }, signal),
})
void reset()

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

// Opened from the app bar's calendar button.
const calendarOpen = useDaysCalendar()
function openDay(date: string) {
  calendarOpen.value = false
  void router.push({ name: 'day', params: { localDate: date } })
}

const empty = computed(() => !initialLoading.value && !error.value && days.value.length === 0)
</script>

<template>
  <h1 class="sr-only">Days</h1>

  <StateMessage v-if="initialLoading" kind="loading" title="하루 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="error && !days.length" kind="error" title="하루 기록을 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage v-else-if="empty" kind="empty" title="아직 기록한 날이 없어요" description="사진을 올리거나 일기를 쓰면 하루가 쌓여요.">
    <RouterLink to="/upload" class="button button-primary">기록 남기기</RouterLink>
  </StateMessage>

  <ol v-else class="days" aria-label="날짜별 기록">
    <li v-for="day in days" :key="day.localDate" class="day">
      <header class="group-header day-header">
        <h2 class="tnum">
          <RouterLink :to="{ name: 'day', params: { localDate: day.localDate } }">{{ formatDayHeading(day.localDate) }}</RouterLink>
        </h2>
        <WeatherLabel v-if="dayWeather(day)" :weather="dayWeather(day)!.weather" :region="dayWeather(day)!.region" compact class="day-weather" />
        <RouterLink :to="{ name: 'day', params: { localDate: day.localDate } }" class="day-open">
          하루 보기 <ChevronRight :size="16" aria-hidden="true" />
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

  <BottomSheet v-model:open="calendarOpen" title="날짜로 가기" description="기록이나 일기가 있는 날을 골라 보세요.">
    <VisitCalendar hide-today @select="openDay" />
  </BottomSheet>
</template>

<style scoped>
.days { margin: 0; padding: 0; list-style: none; }
.day { margin-bottom: 20px; }
.day-header { display: flex; align-items: center; gap: 8px; }
.day-header h2 a { color: inherit; text-decoration: none; }
.day-weather { color: var(--text-3); font-size: 13px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.day-open { display: inline-flex; flex: none; align-items: center; margin-left: auto; color: var(--text-3); font-size: 13px; font-weight: 600; text-decoration: none; }
.day-journal { margin-bottom: 8px; }
</style>
