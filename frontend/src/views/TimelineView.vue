<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { errorMessage } from '../api/client'
import { listJournals, moodFor, type Journal } from '../api/journals'
import { listVisits } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Visit } from '../types/api'

const MAX_THUMBS = 4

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

const groups = computed(() => {
  const byDate = new Map<string | null, Visit[]>()
  const journalByDate = new Map(journals.value.map((journal) => [journal.localDate, journal]))
  for (const date of journalByDate.keys()) byDate.set(date, [])
  for (const visit of visits.value) {
    const list = byDate.get(visit.localDate)
    if (list) list.push(visit)
    else byDate.set(visit.localDate, [visit])
  }
  return [...byDate.entries()]
    .sort(([a], [b]) => a === null ? 1 : b === null ? -1 : a.localeCompare(b))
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
onBeforeUnmount(() => controller?.abort())

function focusDay(date: string) {
  filter.setDay(date)
}

function showDayOnMap(date: string) {
  filter.setDay(date)
  void router.push('/map')
}

const now = new Date()
const diaryDay = ref([
  String(now.getFullYear()),
  String(now.getMonth() + 1).padStart(2, '0'),
  String(now.getDate()).padStart(2, '0'),
].join('-'))

function openDiary() {
  if (diaryDay.value) void router.push(`/days/${diaryDay.value}`)
}
</script>

<template>
  <section class="page-head">
    <h1>타임라인</h1>
    <p>사진으로 남긴 방문과 하루 일기를 날짜별로 모았어요.</p>
  </section>

  <DateFilterBar link-to="/map" />
  <form class="actions journal-launch" @submit.prevent="openDiary">
    <label for="diary-day">일기 날짜</label>
    <input id="diary-day" v-model="diaryDay" type="date" required />
    <button type="submit" class="button">하루 일기 열기</button>
  </form>

  <StateMessage v-if="!filter.isValid.value" kind="empty" title="날짜 범위를 확인해 주세요" />
  <StateMessage v-else-if="state === 'loading'" kind="loading" title="방문을 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'error'" kind="error" title="방문을 불러오지 못했어요" :description="loadError" @retry="load" />
  <StateMessage
    v-else-if="groups.length === 0"
    kind="empty"
    :title="filter.from.value || filter.to.value ? '이 기간에 기록이 없어요' : '아직 기록이 없어요'"
    description="사진을 올려 방문을 확정하거나 하루 일기를 작성해 보세요."
  >
    <RouterLink to="/upload" class="button">사진 올리기</RouterLink>
  </StateMessage>

  <ol v-else class="timeline">
    <li
      v-for="group in groups"
      :key="group.date ?? 'undated'"
      :id="group.date === null ? 'unknown-visits' : undefined"
      class="timeline-day"
      :class="{ 'timeline-undated': group.date === null }"
    >
      <header v-if="group.date === null" class="day-head">
        <h2>{{ formatLocalDate(null) }}</h2>
        <span class="muted small">방문 {{ group.items.length }}곳</span>
        <p class="muted small">날짜를 모르는 방문이에요. 방문을 열어 수정하면 날짜를 넣을 수 있어요.</p>
      </header>
      <header v-else class="day-head">
        <button type="button" class="day-title" :title="'이 날짜만 보기'" @click="focusDay(group.date)">
          <h2>{{ formatLocalDate(group.date) }}</h2>
        </button>
        <span class="muted small">방문 {{ group.items.length }}곳</span>
        <RouterLink :to="`/days/${group.date}`" class="link-button">{{ group.journal ? '하루 일기 보기' : '일기 쓰기' }}</RouterLink>
        <button v-if="group.items.length" type="button" class="link-button" @click="showDayOnMap(group.date)">이 날 지도 보기</button>
      </header>

      <RouterLink v-if="group.journal" :to="`/days/${group.date}`" class="journal-preview">
        <span v-if="group.mood"><span aria-hidden="true">{{ group.mood.icon }}</span> {{ group.mood.label }}</span>
        <strong>{{ group.journal.title ?? '하루 일기' }}</strong>
        <span v-if="group.journal.body" class="journal-excerpt muted">{{ group.journal.body }}</span>
      </RouterLink>

      <ul v-if="group.items.length" class="visit-list">
        <li v-for="visit in group.items" :key="visit.id">
          <RouterLink :to="`/visits/${visit.id}`" class="visit-card">
            <div class="visit-card-body">
              <span class="visit-time">{{ formatLocalTime(visit.localTime) }}</span>
              <strong class="visit-place" :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</strong>
              <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" />
              <span v-if="visit.rating" class="muted small">내 별점 ★ {{ visit.rating }} / 5</span>
              <span v-if="visit.companion" class="muted small">함께: {{ visit.companion }}</span>
              <span v-if="visit.place && visit.place.latitude === null" class="muted small">좌표 없음 · 지도에 표시되지 않아요</span>
            </div>
            <div class="visit-thumbs">
              <PhotoThumb
                v-for="photo in visit.photos.slice(0, MAX_THUMBS)"
                :key="photo.id"
                :url="photo.thumbnailUrl"
                :alt="photo.fileName"
                size="sm"
              />
              <span v-if="visit.photos.length > MAX_THUMBS" class="more-count">+{{ visit.photos.length - MAX_THUMBS }}</span>
            </div>
          </RouterLink>
        </li>
      </ul>
    </li>
  </ol>
</template>

<style scoped>
.journal-launch { margin-bottom: 1rem; }
.journal-launch input { padding: .5rem; }
.journal-preview { display: grid; gap: .3rem; margin: 0 0 1rem; padding: .8rem 1rem; border-radius: .6rem; border: 1px solid #dfd4c6; text-decoration: none; }
.journal-excerpt { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
