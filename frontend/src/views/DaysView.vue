<script setup lang="ts">
import { CalendarDays, ChevronRight } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { listDayPage, type Day } from '../api/days'
import { moodFor } from '../api/journals'
import DateFilterBar from '../components/DateFilterBar.vue'
import FeedFooter from '../components/FeedFooter.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import VisitCalendar from '../components/VisitCalendar.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import BottomSheet from '../components/ui/BottomSheet.vue'
import StarScore from '../components/ui/StarScore.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatDayHeading, formatKoreanTime, useDateFilter } from '../composables/useDateFilter'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Place, Visit } from '../types/api'

const router = useRouter()
const filter = useDateFilter()

const { items: days, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Day>({
  key: (day) => day.localDate,
  load: (cursor, signal) => listDayPage({ ...filter.query.value, order: 'newest', limit: 10, cursor }, signal),
})
watch([filter.from, filter.to], () => { if (filter.isValid.value) void reset() }, { immediate: true })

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
}

function placeRows(day: Day): PlaceRow[] {
  const rows = new Map<string, PlaceRow>()
  for (const visit of day.visits) {
    const key = visit.place ? `p${visit.place.id}` : `v${visit.id}`
    const row = rows.get(key) ?? { key, place: visit.place, visits: [], photoCount: 0, cover: null, rating: null }
    row.visits.push(visit)
    row.photoCount += visit.photos.length
    row.cover ??= visit.photos[0]?.thumbnailUrl ?? null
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

const calendarOpen = ref(false)
function openDay(date: string) {
  calendarOpen.value = false
  void router.push({ name: 'day', params: { localDate: date } })
}

const empty = computed(() => !initialLoading.value && !error.value && days.value.length === 0)
</script>

<template>
  <h1 class="sr-only">Days</h1>
  <div class="days-toolbar">
    <!-- Wrapped: the filter also renders its sheet, which must not become a flex item of the toolbar. -->
    <div class="days-filter"><DateFilterBar presets-only /></div>
    <button type="button" class="days-calendar press" aria-label="날짜로 가기" title="날짜로 가기" @click="calendarOpen = true">
      <CalendarDays :size="20" aria-hidden="true" />
    </button>
  </div>

  <StateMessage v-if="initialLoading" kind="loading" title="하루 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="error && !days.length" kind="error" title="하루 기록을 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage v-else-if="empty && (filter.from.value || filter.to.value)" kind="empty" title="이 기간에는 기록한 날이 없어요" />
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

      <RouterLink v-if="day.journal" :to="{ name: 'day', params: { localDate: day.localDate } }" class="day-journal press"
        :style="{ background: moodFor(day.journal.mood)?.tint }">
        <span class="day-journal-mood" aria-hidden="true">{{ moodFor(day.journal.mood)?.icon ?? '📔' }}</span>
        <span class="day-journal-main">
          <span class="day-journal-label">일기<template v-if="moodFor(day.journal.mood)"> · {{ moodFor(day.journal.mood)?.label }}</template></span>
          <span class="day-journal-title">{{ day.journal.title || '제목 없는 일기' }}</span>
          <span v-if="day.journal.body" class="day-journal-body">{{ day.journal.body }}</span>
        </span>
      </RouterLink>

      <ul v-if="day.visits.length" class="cell-list day-places">
        <li v-for="row in placeRows(day)" :key="row.key">
          <RouterLink :to="rowLink(day, row)" class="cell">
            <span class="cell-thumb"><PhotoThumb :url="row.cover" alt="" size="sm" /></span>
            <span class="cell-main">
              <span class="cell-title" :class="{ 'is-unknown': !row.place }">{{ row.place?.name ?? '장소 미정' }}</span>
              <span class="cell-sub tnum">{{ rowSub(row) }}</span>
            </span>
            <StarScore v-if="row.rating !== null" :value="Number.isInteger(row.rating) ? String(row.rating) : row.rating.toFixed(1)" class="day-rating" />
            <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
          </RouterLink>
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
.days-toolbar { display: flex; align-items: center; gap: 8px; margin: 4px 0 8px; }
.days-filter { flex: 1; min-width: 0; }
.days-toolbar :deep(.chip-row) { margin-right: 0; padding-right: 0; }
.days-calendar {
  flex: none; align-self: flex-start; display: grid; place-items: center; width: 40px; height: 36px; margin-top: 2px; border: 0; border-radius: 12px;
  background: var(--card); color: var(--text); cursor: pointer;
}
.days { margin: 0; padding: 0; list-style: none; }
.day { margin-bottom: 20px; }
.day-header { display: flex; align-items: center; gap: 8px; }
.day-header h2 a { color: inherit; text-decoration: none; }
.day-weather { color: var(--text-3); font-size: 13px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.day-open { display: inline-flex; flex: none; align-items: center; margin-left: auto; color: var(--text-3); font-size: 13px; font-weight: 600; text-decoration: none; }
.day-journal {
  display: flex; gap: 12px; margin-bottom: 8px; padding: 14px 16px; border-radius: var(--r-card);
  background: #f4efe6; color: var(--text); text-decoration: none;
}
.day-journal-mood { flex: none; font-size: 26px; line-height: 1.2; }
.day-journal-main { display: grid; gap: 2px; min-width: 0; }
.day-journal-label { color: var(--text-2); font-size: 12px; font-weight: 700; }
.day-journal-title { font-size: 16px; font-weight: 700; }
.day-journal-body {
  display: -webkit-box; overflow: hidden; color: var(--text-2); font-size: 14px; line-height: 1.5;
  -webkit-line-clamp: 2; -webkit-box-orient: vertical;
}
.day-rating { flex: none; }
.is-unknown { color: var(--text-3); }
</style>
