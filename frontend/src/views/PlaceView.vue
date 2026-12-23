<script setup lang="ts">
import { ChevronRight, ExternalLink, Heart, MapPinOff, Plus, Users } from 'lucide-vue-next'
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import { RouterLink } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { colorHex, getPlaceDetail, listSavedLists, type SavedList } from '../api/lists'
import SaveToListSheet from '../components/SaveToListSheet.vue'
import { listVisits } from '../api/visits'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { createMap, type MapHandle } from '../components/map'
import StarScore from '../components/ui/StarScore.vue'
import { thumbnailSrc } from '../composables/useCurrentUser'
import { formatDayHeading, formatKoreanTime, formatShortDate } from '../composables/useDateFilter'
import { compareVisitsNewest, summarizePlace, type PlaceSummary } from '../composables/usePlaces'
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
const order = ref<'newest' | 'oldest'>('newest')
const listIds = ref<number[]>([])
const lists = ref<SavedList[]>([])
const saving = ref(false)
const savedLists = computed(() => lists.value.filter((list) => listIds.value.includes(list.id)))
const saveColor = computed(() => savedLists.value[0] ? colorHex(savedLists.value[0].color) : undefined)

async function onSaved(ids: number[]) {
  listIds.value = ids
  lists.value = await listSavedLists().catch(() => lists.value)
}

/** Dated visits, oldest first: the basis for "N번째 방문" and the visit flow. */
const datedOldest = computed(() => (summary.value?.visits ?? []).filter((visit) => visit.localDate).sort((a, b) => compareVisitsNewest(b, a)))
const ordinal = computed(() => new Map(datedOldest.value.map((visit, index) => [visit.id, index + 1])))
const reviews = computed(() => {
  const list = summary.value?.visits ?? []
  return order.value === 'newest' ? list : [...list].sort((a, b) => compareVisitsNewest(b, a))
})

/** First and latest visit, and the average gap in days when there are two or more dated visits. */
const flow = computed(() => {
  const dated = datedOldest.value
  if (!dated.length) return null
  const first = dated[0].localDate!
  const latest = dated[dated.length - 1].localDate!
  const days = (Date.parse(latest) - Date.parse(first)) / 86_400_000
  const gap = dated.length > 1 && days > 0 ? Math.round(days / (dated.length - 1)) : null
  return { first, latest, gap }
})

function gapText(days: number): string {
  if (days < 14) return `평균 ${days}일마다`
  if (days < 60) return `평균 ${Math.round(days / 7)}주마다`
  return `평균 ${Math.round(days / 30)}달마다`
}

async function load() {
  state.value = 'loading'
  try {
    // The place itself answers even with no visits (a place only saved to a list).
    const [detail, visits, folders] = await Promise.all([
      getPlaceDetail(props.placeId, controller.signal),
      listVisits({ placeId: props.placeId }, controller.signal),
      listSavedLists(controller.signal),
    ])
    summary.value = summarizePlace(detail.place, visits, 0)
    listIds.value = detail.listIds
    lists.value = folders
    state.value = 'ready'
    await showMap()
  } catch (error) {
    if (controller.signal.aborted) return
    if (isApiError(error, 'NOT_FOUND')) {
      state.value = 'not-found'
      return
    }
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
  map.setPins([{ position, count: current.visits.length, selected: !saveColor.value, label: current.place.name, onClick: () => undefined, color: saveColor.value }])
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
  <StateMessage v-else-if="state === 'not-found'" kind="empty" title="장소를 찾을 수 없어요"
    description="삭제됐거나 다른 사용자의 장소일 수 있어요.">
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
      <p v-if="savedLists.length" class="saved-in">
        <span v-for="list in savedLists" :key="list.id" class="saved-chip">
          <span class="saved-dot" :style="{ background: colorHex(list.color) }" aria-hidden="true"></span>{{ list.name }}
        </span>
      </p>
      <div class="place-actions">
        <button type="button" class="button save-button" :class="{ 'is-saved': listIds.length }" :style="{ color: saveColor }"
          @click="saving = true">
          <Heart :size="18" :fill="listIds.length ? 'currentColor' : 'none'" aria-hidden="true" />
          {{ listIds.length ? `찜 ${listIds.length}` : '찜하기' }}
        </button>
        <a v-if="place.providerUrl" :href="place.providerUrl" target="_blank" rel="noopener noreferrer" class="button button-tonal">
          카카오맵 리뷰 <ExternalLink :size="16" aria-hidden="true" />
        </a>
      </div>
    </section>

    <StateMessage v-if="summary.visits.length === 0" kind="empty" title="아직 다녀온 기록이 없어요"
      description="다녀왔다면 사진을 올려 이곳의 첫 리뷰를 남겨 보세요.">
      <RouterLink :to="{ path: '/upload', query: { placeId: place.id } }" class="button button-primary">다녀왔어요 · 기록 남기기</RouterLink>
    </StateMessage>

    <template v-else>
    <section class="visit-summary" aria-label="내 방문 요약">
      <dl class="visit-stats tnum">
        <div><dt>방문</dt><dd>{{ summary.visits.length }}<small>번</small></dd></div>
        <div>
          <dt>내 별점</dt>
          <dd><StarScore v-if="summary.rating !== null" :value="summary.rating.toFixed(1)" :size="17" /><span v-else class="muted">-</span></dd>
        </div>
        <div><dt>첫 방문</dt><dd class="is-date">{{ flow ? formatShortDate(flow.first) : '-' }}</dd></div>
        <div><dt>최근 방문</dt><dd class="is-date">{{ flow ? formatShortDate(flow.latest) : '-' }}</dd></div>
      </dl>
      <p v-if="flow?.gap" class="visit-gap">{{ gapText(flow.gap) }} 다녀갔어요</p>
    </section>

    <div class="feed-head">
      <h2 class="section-title">내 리뷰 <span class="count tnum">{{ summary.visits.length }}</span></h2>
      <ListOrderToggle v-if="summary.visits.length > 1" v-model="order" aria-label="리뷰 정렬" />
    </div>
    <RouterLink :to="{ path: '/upload', query: { placeId: place.id } }" class="again-link press">
      <Plus :size="18" aria-hidden="true" /> 또 다녀왔어요 · 기록 남기기
    </RouterLink>
    <ol class="visit-feed">
      <li v-for="visit in reviews" :key="visit.id" class="visit-entry">
        <header class="visit-entry-head">
          <span class="visit-entry-when">
            <RouterLink v-if="visit.localDate" :to="{ name: 'day', params: { localDate: visit.localDate } }" class="visit-entry-date">
              {{ formatDayHeading(visit.localDate) }}
            </RouterLink>
            <span v-else class="visit-entry-date">날짜 미정</span>
            <span v-if="ordinal.get(visit.id)" class="visit-ordinal tnum">{{ ordinal.get(visit.id) === 1 ? '첫 방문' : `${ordinal.get(visit.id)}번째 방문` }}</span>
          </span>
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

    <SaveToListSheet v-model:open="saving" :place-id="place.id" :place-name="place.name" :list-ids="listIds" @saved="onSaved" />
  </template>
</template>

<style scoped>
.place-hero { display: grid; gap: 6px; margin-bottom: 24px; }
.place-map { height: 180px; margin-bottom: 12px; overflow: hidden; border-radius: var(--r-card); background: var(--fill); }
.place-map.is-empty { display: flex; align-items: center; justify-content: center; gap: 6px; height: 72px; color: var(--text-3); font-size: 14px; }
.place-actions { display: flex; gap: 8px; margin-top: 10px; }
.place-actions .button { flex: 1 1 0; min-width: 0; }
.save-button { background: var(--card); }
.save-button:not(.is-saved) { color: var(--text-2) !important; }
.saved-in { display: flex; flex-wrap: wrap; gap: 6px; margin: 4px 0 0; }
.saved-chip { display: inline-flex; align-items: center; gap: 5px; padding: 3px 10px; border-radius: 999px; background: var(--card); color: var(--text-2); font-size: 13px; font-weight: 600; }
.saved-dot { width: 8px; height: 8px; border-radius: 50%; }
.place-title { margin: 0; font-size: 26px; font-weight: 800; letter-spacing: -.02em; }
.place-category { margin: 0; color: var(--text-2); font-size: 14px; font-weight: 600; }
.place-address { margin: 0; color: var(--text-3); font-size: 14px; }


.visit-summary { margin-bottom: 24px; padding: 18px; border-radius: var(--r-card); background: var(--card); }
.visit-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin: 0; }
.visit-stats > div { display: grid; gap: 4px; min-width: 0; text-align: center; }
.visit-stats > div + div { border-left: 1px solid var(--divider); }
.visit-stats dt { color: var(--text-3); font-size: 12px; font-weight: 500; }
.visit-stats dd { margin: 0; color: var(--text); font-size: 18px; font-weight: 700; }
.visit-stats dd small { margin-left: 1px; font-size: 13px; font-weight: 600; }
.visit-stats dd.is-date { padding-top: 3px; font-size: 14px; white-space: nowrap; }
.visit-gap { margin: 14px 0 0; padding-top: 12px; border-top: 1px solid var(--divider); color: var(--text-2); font-size: 14px; text-align: center; }

.again-link { display: flex; align-items: center; justify-content: center; gap: 6px; margin-bottom: 12px; padding: 14px; border: 1px dashed var(--fill-strong); border-radius: var(--r-card); color: var(--primary); font-size: 15px; font-weight: 700; text-decoration: none; }
.feed-head { display: flex; align-items: center; justify-content: space-between; margin: 0 2px 10px; }
.feed-head .section-title { margin: 0; }
.visit-entry-when { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; min-width: 0; }
.visit-ordinal { padding: 2px 8px; border-radius: 999px; background: var(--primary-soft); color: var(--primary); font-size: 12px; font-weight: 700; }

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
