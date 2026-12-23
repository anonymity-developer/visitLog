<script setup lang="ts">
import { ChevronRight, ExternalLink, MapPinOff, Users } from 'lucide-vue-next'
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { errorMessage } from '../api/client'
import { listVisits } from '../api/visits'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { createMap, type MapHandle } from '../components/map'
import StarScore from '../components/ui/StarScore.vue'
import { thumbnailSrc } from '../composables/useCurrentUser'
import { formatDayHeading, formatKoreanTime } from '../composables/useDateFilter'
import { summarizePlace, type PlaceSummary } from '../composables/usePlaces'
import { useVisitWeather } from '../composables/useVisitWeather'

const props = defineProps<{ placeId: number }>()

const state = ref<'loading' | 'ready' | 'not-found' | 'error'>('loading')
const loadError = ref('')
const summary = ref<PlaceSummary | null>(null)
const mapContainer = ref<HTMLDivElement | null>(null)
let map: MapHandle | null = null
let unmounted = false
const controller = new AbortController()

const weather = useVisitWeather(() => summary.value?.visits.map((visit) => visit.id) ?? [])
const place = computed(() => summary.value?.place ?? null)

async function load() {
  state.value = 'loading'
  try {
    const visits = await listVisits({ placeId: props.placeId }, controller.signal)
    const first = visits.find((visit) => visit.place)?.place
    if (!first) {
      state.value = 'not-found'
      return
    }
    summary.value = summarizePlace(first, visits, 0)
    state.value = 'ready'
    await showMap()
  } catch (error) {
    if (controller.signal.aborted) return
    loadError.value = errorMessage(error)
    state.value = 'error'
  }
}

async function showMap() {
  await nextTick()
  const current = summary.value
  if (!mapContainer.value || !current?.hasCoordinates) return
  const position = { latitude: current.place.latitude!, longitude: current.place.longitude! }
  const created = await createMap(mapContainer.value, { center: position, zoom: 16 })
  if (unmounted) {
    created.destroy()
    return
  }
  map = created
  map.setPins([{ position, count: current.visits.length, selected: true, label: current.place.name, onClick: () => undefined }])
  map.setView(position, 16)
}

void load()
onBeforeUnmount(() => {
  unmounted = true
  controller.abort()
  map?.destroy()
})
</script>

<template>
  <StateMessage v-if="state === 'loading'" kind="loading" title="장소를 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'not-found'" kind="empty" title="이 장소의 기록이 없어요"
    description="기록이 삭제됐거나 다른 장소로 옮겨졌을 수 있어요.">
    <RouterLink to="/places" class="button">Places로</RouterLink>
  </StateMessage>
  <StateMessage v-else-if="state === 'error'" kind="error" title="장소를 불러오지 못했어요" :description="loadError" @retry="load" />

  <template v-else-if="summary && place">
    <section class="place-hero">
      <div v-if="summary.hasCoordinates" ref="mapContainer" class="place-map" role="img" :aria-label="`${place.name} 위치 지도`"></div>
      <div v-else class="place-map is-empty"><MapPinOff :size="20" aria-hidden="true" /> 좌표가 없어 지도에 표시되지 않아요</div>
      <h1 class="place-title">{{ place.name }}</h1>
      <p class="place-category">
        {{ summary.category.label }}<template v-if="summary.category.detail"> · {{ summary.category.detail }}</template>
      </p>
      <p v-if="place.address" class="place-address">{{ place.address }}</p>
      <div class="place-stats tnum">
        <span><strong>{{ summary.visits.length }}</strong>번 기록</span>
        <span v-if="summary.rating !== null" class="place-stat-score">내 별점 <StarScore :value="summary.rating.toFixed(1)" :size="16" /></span>
        <span v-if="summary.latestDate">최근 {{ formatDayHeading(summary.latestDate) }}</span>
      </div>
      <a v-if="place.providerUrl" :href="place.providerUrl" target="_blank" rel="noopener noreferrer" class="button button-tonal button-block">
        카카오맵에서 평점·리뷰 보기 <ExternalLink :size="16" aria-hidden="true" />
      </a>
    </section>

    <h2 class="feed-title">이곳의 기록</h2>
    <ol class="visit-feed">
      <li v-for="visit in summary.visits" :key="visit.id" class="visit-entry">
        <header class="visit-entry-head">
          <RouterLink v-if="visit.localDate" :to="{ name: 'day', params: { localDate: visit.localDate } }" class="visit-entry-date">
            {{ formatDayHeading(visit.localDate) }}
          </RouterLink>
          <span v-else class="visit-entry-date">날짜 미정</span>
          <StarScore v-if="visit.rating" :value="visit.rating" :size="15" />
        </header>
        <p class="visit-entry-sub tnum">
          {{ formatKoreanTime(visit.localTime) }} · 사진 {{ visit.photos.length }}장
          <template v-if="visit.companion"> · <Users :size="13" aria-hidden="true" /> {{ visit.companion }}</template>
        </p>
        <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" class="visit-entry-weather" />

        <div v-if="visit.photos.length" class="visit-entry-photos">
          <img v-for="photo in visit.photos" :key="photo.id" :src="thumbnailSrc(photo.thumbnailUrl)" alt="" loading="lazy" decoding="async" />
        </div>
        <p v-if="visit.note" class="visit-entry-note pre-line">{{ visit.note }}</p>

        <RouterLink :to="`/visits/${visit.id}`" class="visit-entry-link">
          기록 보기 <ChevronRight :size="16" aria-hidden="true" />
        </RouterLink>
      </li>
    </ol>
  </template>
</template>

<style scoped>
.place-hero { display: grid; gap: 6px; margin-bottom: 24px; }
.place-map { height: 180px; margin-bottom: 12px; overflow: hidden; border-radius: var(--r-card); background: var(--fill); }
.place-map.is-empty { display: flex; align-items: center; justify-content: center; gap: 6px; height: 72px; color: var(--text-3); font-size: 14px; }
.place-title { margin: 0; font-size: 26px; font-weight: 800; letter-spacing: -.02em; }
.place-category { margin: 0; color: var(--text-2); font-size: 14px; font-weight: 600; }
.place-address { margin: 0; color: var(--text-3); font-size: 14px; }
.place-stats { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 6px 0 10px; color: var(--text-2); font-size: 14px; }
.place-stats strong { color: var(--text); font-size: 16px; }
.place-stat-score { display: inline-flex; align-items: center; gap: 4px; }

.feed-title { margin: 0 2px 10px; font-size: 17px; font-weight: 700; }
.visit-feed { display: grid; gap: 14px; margin: 0; padding: 0; list-style: none; }
.visit-entry { padding: 18px; border-radius: var(--r-card); background: var(--card); }
.visit-entry-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.visit-entry-date { color: var(--text); font-size: 17px; font-weight: 700; text-decoration: none; }
a.visit-entry-date:active { color: var(--primary); }
.visit-entry-sub { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; margin: 4px 0 0; color: var(--text-3); font-size: 13px; }
.visit-entry-weather { display: block; margin-top: 2px; color: var(--text-3); font-size: 13px; }
.visit-entry-photos {
  display: flex; gap: 6px; margin: 12px -18px 0; padding: 0 18px; overflow-x: auto;
  scroll-snap-type: x mandatory; scrollbar-width: none;
}
.visit-entry-photos::-webkit-scrollbar { display: none; }
.visit-entry-photos img { flex: none; width: 72%; max-width: 260px; aspect-ratio: 4 / 3; border-radius: 14px; object-fit: cover; scroll-snap-align: start; }
.visit-entry-photos img:only-child { width: 100%; max-width: none; }
.visit-entry-note { margin: 12px 0 0; color: var(--text); font-size: 15px; line-height: 1.6; }
.visit-entry-link { display: inline-flex; align-items: center; gap: 2px; margin-top: 12px; color: var(--text-3); font-size: 14px; font-weight: 600; text-decoration: none; }
</style>
