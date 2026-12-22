<script setup lang="ts">
import { BookOpen, ChevronRight, MapPin, NotebookPen, Users } from 'lucide-vue-next'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { errorMessage } from '../api/client'
import { listJournals, moodFor, type Journal } from '../api/journals'
import { listVisits } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import StarScore from '../components/ui/StarScore.vue'
import { formatDayHeading, formatKoreanTime, useDateFilter } from '../composables/useDateFilter'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Visit } from '../types/api'

const router = useRouter()
const route = useRoute()
const filter = useDateFilter()
const visits = ref<Visit[]>([])
const weather = useVisitWeather(() => visits.value.map(({ id }) => id))
const journals = ref<Journal[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref('')
let controller: AbortController | null = null

watch(() => route.query.unknown, (unknown) => {
  if (unknown === '1') filter.setAll()
}, { immediate: true })

// ---------------------------------------------------------------- list

const groups = computed(() => {
  const byDate = new Map<string | null, Visit[]>()
  const journalByDate = new Map(journals.value.map((journal) => [journal.localDate, journal]))
  for (const date of journalByDate.keys()) byDate.set(date, [])
  for (const visit of visits.value) {
    const list = byDate.get(visit.localDate)
    if (list) list.push(visit)
    else byDate.set(visit.localDate, [visit])
  }
  // Newest day first reads like a feed; unknown dates go last.
  return [...byDate.entries()]
    .sort(([a], [b]) => a === null ? 1 : b === null ? -1 : b.localeCompare(a))
    .map(([date, items]) => {
      const journal = date ? journalByDate.get(date) : undefined
      return { date, items, journal, mood: moodFor(journal?.mood) }
    })
})

async function load() {
  if (!filter.isValid.value) return
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  state.value = 'loading'
  try {
    const [loadedVisits, loadedJournals] = await Promise.all([
      listVisits(filter.query.value, signal),
      listJournals(filter.query.value, signal),
    ])
    if (signal.aborted) return
    visits.value = loadedVisits
    journals.value = loadedJournals
    state.value = 'ready'
    if (route.hash === '#unknown-visits') {
      await nextTick()
      document.getElementById('unknown-visits')?.scrollIntoView({ block: 'start' })
    }
  } catch (error) {
    if (signal.aborted) return
    loadError.value = errorMessage(error)
    state.value = 'error'
  }
}

watch(filter.query, load, { immediate: true, deep: true })

// Diary "today" follows the Korean calendar day, as on main (Asia/Seoul), not the browser zone.
const today = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Seoul',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
}).format(new Date())
const selectedDay = computed(() => filter.isSingleDay.value ? filter.from.value : null)

function showDayOnMap(date: string) {
  filter.setDay(date)
  void router.push('/map')
}

onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="page-head">
    <h1>타임라인</h1>
  </section>

  <DateFilterBar link-to="/map" />

  <RouterLink :to="`/days/${selectedDay ?? today}`" class="diary-cta press">
    <span class="cell-icon diary-icon"><NotebookPen :size="20" aria-hidden="true" /></span>
    <span class="cell-main">
      <span class="cell-title">{{ selectedDay ? `${formatDayHeading(selectedDay)} 일기` : '오늘 일기 쓰기' }}</span>
      <span class="cell-sub">하루를 한 줄로 남겨 두세요</span>
    </span>
    <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
  </RouterLink>

  <StateMessage v-if="!filter.isValid.value" kind="empty" title="날짜 범위를 확인해 주세요" />
  <StateMessage v-else-if="state === 'loading'" kind="loading" title="방문을 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'error'" kind="error" title="방문을 불러오지 못했어요" :description="loadError" @retry="load" />
  <StateMessage
    v-else-if="groups.length === 0"
    kind="empty"
    :title="filter.from.value || filter.to.value ? '이 기간에 기록이 없어요' : '아직 기록이 없어요'"
    description="사진을 올려 방문을 확정하거나 하루 일기를 써 보세요."
  >
    <RouterLink to="/upload" class="button button-primary">사진 올리기</RouterLink>
  </StateMessage>

  <ol v-else class="days">
    <li
      v-for="group in groups"
      :key="group.date ?? 'undated'"
      :id="group.date === null ? 'unknown-visits' : undefined"
      class="day"
    >
      <header class="day-header">
        <h2 class="tnum">{{ formatDayHeading(group.date) }}</h2>
        <span class="day-actions">
          <button v-if="group.date && group.items.length" type="button" class="link-button" @click="showDayOnMap(group.date)">
            <MapPin :size="14" aria-hidden="true" /> 지도
          </button>
          <RouterLink v-if="group.date" :to="`/days/${group.date}`" class="link-button">
            <BookOpen :size="14" aria-hidden="true" /> {{ group.journal ? '일기' : '일기 쓰기' }}
          </RouterLink>
        </span>
      </header>
      <p v-if="group.date === null" class="hint">날짜를 모르는 방문이에요. 방문을 열어 날짜를 넣을 수 있어요.</p>

      <RouterLink v-if="group.journal" :to="`/days/${group.date}`" class="journal press">
        <span v-if="group.mood" class="journal-mood"><span aria-hidden="true">{{ group.mood.icon }}</span> {{ group.mood.label }}</span>
        <strong>{{ group.journal.title ?? '하루 일기' }}</strong>
        <span v-if="group.journal.body" class="journal-body">{{ group.journal.body }}</span>
      </RouterLink>

      <ul v-if="group.items.length" class="cell-list">
        <li v-for="visit in group.items" :key="visit.id">
          <RouterLink :to="`/visits/${visit.id}`" class="cell">
            <span class="cell-thumb">
              <PhotoThumb v-if="visit.photos[0]" :url="visit.photos[0].thumbnailUrl" alt="" size="sm" />
              <span v-else class="cell-icon"><MapPin :size="20" aria-hidden="true" /></span>
            </span>
            <span class="cell-main">
              <span class="cell-title" :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</span>
              <span class="cell-sub tnum">
                {{ formatKoreanTime(visit.localTime) }} · 사진 {{ visit.photos.length }}장
                <template v-if="visit.place && visit.place.latitude === null"> · 좌표 없음</template>
              </span>
              <span v-if="visit.companion || weather[visit.id]" class="cell-extra">
                <span v-if="visit.companion"><Users :size="12" aria-hidden="true" /> {{ visit.companion }}</span>
                <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" />
              </span>
            </span>
            <span class="cell-side">
              <StarScore v-if="visit.rating" :value="visit.rating" />
            </span>
            <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
          </RouterLink>
        </li>
      </ul>
    </li>
  </ol>
</template>

<style scoped>

.diary-cta { display: flex; align-items: center; gap: 14px; margin-bottom: 8px; padding: 14px 16px 14px 18px; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }
.diary-icon { background: var(--orange-soft); color: var(--orange); }

.days { margin: 0; padding: 0; list-style: none; }
.day { margin-top: 8px; }
.day-header { position: sticky; top: calc(var(--appbar-h) + env(safe-area-inset-top, 0px)); z-index: 3; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 18px 2px 10px; background: var(--bg); }
.day-header h2 { margin: 0; font-size: 17px; font-weight: 700; }
.day-actions { display: flex; gap: 12px; }
.day-actions .link-button { display: inline-flex; align-items: center; gap: 4px; padding: 4px 0; color: var(--text-3); font-size: 13px; }

.journal { display: grid; gap: 4px; margin-bottom: 8px; padding: 16px 20px; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }
.journal-mood { justify-self: start; padding: 2px 10px; border-radius: 999px; background: var(--orange-soft); color: #c25e00; font-size: 12px; font-weight: 600; }
.journal strong { font-size: 16px; }
.journal-body { overflow: hidden; color: var(--text-2); font-size: 14px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }

.cell-extra { display: flex; flex-wrap: wrap; gap: 2px 10px; color: var(--text-3); font-size: 12px; }
.cell-extra :deep(.weather-summary) { font-size: 12px; color: var(--text-3); }
.is-unknown { color: var(--text-3); font-style: normal; }
</style>
