<script setup lang="ts">
import { useSwipe } from '@vueuse/core'
import { ChevronLeft, ChevronRight, ExternalLink, LocateFixed, MapPin as MapPinIcon, Search, X } from 'lucide-vue-next'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { searchPlaces, type PlaceCandidate, type PlaceSearch } from '../api/places'
import { listMapPins, listVisits } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import { createMap, DEFAULT_CENTER, DEFAULT_ZOOM, type LatLng, type MapHandle, type PinMarker } from '../components/map'
import StarScore from '../components/ui/StarScore.vue'
import { formatKoreanTime, formatShortDate, useDateFilter } from '../composables/useDateFilter'
import type { MapPin } from '../types/api'

const filter = useDateFilter()
const pins = ref<MapPin[]>([])
const offMapCount = ref(0) // visits in range whose place is missing or has no coordinates
const totalCount = ref(0)
const state = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref('')
const selectedPlaceId = ref<number | null>(null)

const container = ref<HTMLDivElement | null>(null)
let map: MapHandle | null = null
let unmounted = false
let controller: AbortController | null = null

const selectedPin = computed(() => pins.value.find((pin) => pin.place.id === selectedPlaceId.value) ?? null)
const visitTotal = computed(() => pins.value.reduce((sum, pin) => sum + pin.visitCount, 0))

/** Latest known visit date at a place (visits are ordered oldest first, unknown dates last). */
function latestDate(pin: MapPin): string | null {
  return pin.visits.reduce<string | null>((latest, visit) => visit.localDate && (!latest || visit.localDate > latest) ? visit.localDate : latest, null)
}

/** Average of the owner's own ratings at a place; external ratings are never mixed in. */
function myRating(pin: MapPin): { average: string; count: number } | null {
  const scores = pin.visits.map((visit) => visit.rating).filter((rating): rating is number => rating !== null)
  if (scores.length === 0) return null
  const average = scores.reduce((sum, score) => sum + score, 0) / scores.length
  return { average: average.toFixed(1), count: scores.length }
}

// ---------------------------------------------------------------- sheet (peek / full)

const sheetFull = ref(false)
const handle = ref<HTMLElement | null>(null)
const { direction } = useSwipe(handle, {
  threshold: 24,
  onSwipeEnd() {
    if (direction.value === 'up') sheetFull.value = true
    else if (direction.value === 'down') sheetFull.value = false
  },
})

// ---------------------------------------------------------------- location search
// Moves the map only. Saving a place still happens in the draft's place picker.

const searchMode = ref<'keyword' | 'address'>('keyword')
const searchQuery = ref('')
const searchResults = ref<PlaceCandidate[] | null>(null)
const searchState = ref<'idle' | 'loading' | 'error'>('idle')
const searchError = ref('')
const focusedResult = ref<PlaceCandidate | null>(null)
let searchController: AbortController | null = null

async function searchLocation() {
  const q = searchQuery.value.trim()
  if (!q) return
  searchController?.abort()
  const request = new AbortController()
  searchController = request
  searchState.value = 'loading'
  try {
    const search: PlaceSearch = { mode: searchMode.value, q }
    const { items } = await searchPlaces(search, request.signal)
    searchResults.value = items
    searchState.value = 'idle'
    selectedPlaceId.value = null
    sheetFull.value = false
    renderMarkers(false)
    if (items.length > 0) focusResult(items[0])
    ;(document.activeElement as HTMLElement | null)?.blur()
  } catch (error) {
    if (request.signal.aborted) return
    searchError.value = isApiError(error, 'PLACE_SEARCH_DISABLED')
      ? '위치 검색이 꺼져 있어요. 카카오 REST API 키(VISITLOG_PLACE_KAKAO_API_KEY)를 설정하면 쓸 수 있어요.'
      : errorMessage(error)
    searchState.value = 'error'
  }
}

function focusResult(result: PlaceCandidate) {
  focusedResult.value = result
  map?.setRing(result)
  map?.setView(result, 16)
}

function clearSearch() {
  searchController?.abort()
  searchQuery.value = ''
  searchResults.value = null
  focusedResult.value = null
  searchState.value = 'idle'
  map?.setRing(null)
}

function onSearchKeydown(event: KeyboardEvent) {
  // Enter while a Korean syllable is composing only commits it.
  if (event.isComposing || event.keyCode === 229) event.preventDefault()
}

// ---------------------------------------------------------------- pins

function positionOf(pin: MapPin): LatLng | null {
  const { latitude, longitude } = pin.place
  return latitude === null || longitude === null ? null : { latitude, longitude }
}

function renderMarkers(fit: boolean) {
  if (!map) return
  const positions: LatLng[] = []
  const markers: PinMarker[] = []
  for (const pin of pins.value) {
    const position = positionOf(pin)
    if (!position) continue
    positions.push(position)
    markers.push({
      position,
      count: pin.visitCount,
      selected: pin.place.id === selectedPlaceId.value,
      label: pin.place.name,
      onClick: () => selectPin(pin.place.id, false),
    })
  }
  map.setPins(markers)
  if (!fit) return
  if (positions.length === 1) map.setView(positions[0], 14)
  else if (positions.length > 1) map.fitTo(positions, 15)
  else map.setView(DEFAULT_CENTER, DEFAULT_ZOOM)
}

function selectPin(placeId: number, pan: boolean) {
  selectedPlaceId.value = placeId
  renderMarkers(false)
  const position = selectedPin.value && positionOf(selectedPin.value)
  if (pan && map && position) map.setView(position, Math.max(map.getZoom(), 13))
}

function backToList() {
  selectedPlaceId.value = null
  renderMarkers(false)
}

function fitAll() {
  backToList()
  renderMarkers(true)
}

async function load() {
  if (!filter.isValid.value) return
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  state.value = 'loading'
  try {
    // Same filter, same confirmed visits as the timeline. The visit list is only used to explain
    // how many visits cannot appear on the map because their place has no coordinates.
    const [pinResult, visitResult] = await Promise.all([
      listMapPins(filter.query.value, signal),
      listVisits(filter.query.value, signal),
    ])
    pins.value = pinResult
    totalCount.value = visitResult.length
    offMapCount.value = visitResult.filter((visit) => !visit.place || visit.place.latitude === null).length
    if (!pins.value.some((pin) => pin.place.id === selectedPlaceId.value)) selectedPlaceId.value = null
    state.value = 'ready'
    renderMarkers(true)
  } catch (error) {
    if (signal.aborted) return
    loadError.value = errorMessage(error)
    state.value = 'error'
  }
}

onMounted(async () => {
  watch(filter.query, load, { immediate: true, deep: true })
  if (!container.value) return
  const created = await createMap(container.value, { center: DEFAULT_CENTER, zoom: DEFAULT_ZOOM })
  if (unmounted) {
    created.destroy()
    return
  }
  map = created
  if (state.value === 'ready') renderMarkers(true)
  if (focusedResult.value) focusResult(focusedResult.value)
})

onBeforeUnmount(() => {
  unmounted = true
  controller?.abort()
  searchController?.abort()
  map?.destroy()
  map = null
})
</script>

<template>
  <h1 class="sr-only">지도</h1>
  <div class="map-screen">
    <div ref="container" class="map-canvas" role="application" aria-label="기록 지도"></div>

    <!-- Floating search and date chips -->
    <div class="map-top">
      <form class="map-search" role="search" aria-label="지도에서 위치 찾기" @submit.prevent="searchLocation">
        <Search class="map-search-icon" :size="20" aria-hidden="true" />
        <input
          v-model="searchQuery"
          type="text"
          maxlength="100"
          enterkeyhint="search"
          :placeholder="searchMode === 'keyword' ? '장소 이름으로 찾기' : '도로명·지번 주소로 찾기'"
          aria-label="검색어"
          @keydown.enter="onSearchKeydown"
        />
        <button v-if="searchQuery || searchResults" type="button" class="map-search-clear" aria-label="검색 지우기" @click="clearSearch">
          <X :size="18" aria-hidden="true" />
        </button>
        <button
          type="button"
          class="map-search-mode"
          :aria-label="searchMode === 'keyword' ? '주소로 찾기로 바꾸기' : '장소 이름으로 찾기로 바꾸기'"
          @click="searchMode = searchMode === 'keyword' ? 'address' : 'keyword'"
        >{{ searchMode === 'keyword' ? '장소' : '주소' }}</button>
      </form>
      <DateFilterBar link-to="/timeline" floating />
      <p v-if="searchState === 'error'" class="map-toast" role="alert">{{ searchError }}</p>
      <p v-else-if="searchState === 'loading'" class="map-toast" role="status">찾는 중이에요…</p>
      <p v-else-if="state === 'loading'" class="map-toast" role="status">지도를 불러오는 중이에요…</p>
      <p v-else-if="state === 'error'" class="map-toast" role="alert">
        지도를 불러오지 못했어요. <button type="button" class="link-button" @click="load">다시 시도</button>
      </p>
      <p v-else-if="!filter.isValid.value" class="map-toast" role="alert">날짜 범위를 확인해 주세요.</p>
    </div>

    <button type="button" class="map-fab" aria-label="모든 핀이 보이게 지도 맞추기" @click="fitAll">
      <LocateFixed :size="22" aria-hidden="true" />
    </button>

    <!-- Bottom sheet -->
    <section class="map-sheet" :class="{ 'is-full': sheetFull }" aria-label="장소별 기록">
      <button
        ref="handle"
        type="button"
        class="map-sheet-handle"
        :aria-label="sheetFull ? '목록 작게 보기' : '목록 크게 보기'"
        :aria-expanded="sheetFull"
        @click="sheetFull = !sheetFull"
      ><span></span></button>

      <div class="map-sheet-body">
        <!-- Selected place -->
        <template v-if="selectedPin">
          <header class="sheet-row">
            <button type="button" class="icon-button" aria-label="목록으로" @click="backToList"><ChevronLeft :size="22" aria-hidden="true" /></button>
            <h2 class="sheet-heading">{{ selectedPin.place.name }}</h2>
          </header>
          <div class="place-meta">
            <span class="place-score">
              <StarScore v-if="myRating(selectedPin)" :value="myRating(selectedPin)!.average" :size="18" />
              <span v-else class="muted">아직 별점이 없어요</span>
            </span>
            <span class="muted tnum">
              <template v-if="myRating(selectedPin)">내 별점 {{ myRating(selectedPin)!.count }}번 · </template>기록 {{ selectedPin.visitCount }}개
            </span>
          </div>
          <a
            v-if="selectedPin.place.providerUrl"
            :href="selectedPin.place.providerUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="button button-tonal button-block provider-link"
          >카카오맵에서 평점·리뷰 보기 <ExternalLink :size="16" aria-hidden="true" /></a>
          <ul class="sheet-list">
            <li v-for="visit in selectedPin.visits" :key="visit.id">
              <RouterLink :to="`/visits/${visit.id}`" class="cell">
                <span class="cell-thumb"><PhotoThumb :url="visit.coverThumbnailUrl" alt="" size="sm" /></span>
                <span class="cell-main">
                  <span class="cell-title tnum">{{ formatShortDate(visit.localDate) }}</span>
                  <span class="cell-sub tnum">{{ formatKoreanTime(visit.localTime) }}</span>
                </span>
                <span class="cell-side"><StarScore v-if="visit.rating" :value="visit.rating" /></span>
                <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
              </RouterLink>
            </li>
          </ul>
        </template>

        <!-- Search results -->
        <template v-else-if="searchResults">
          <header class="sheet-row">
            <h2 class="sheet-heading">검색 결과 <span class="tnum accent">{{ searchResults.length }}</span></h2>
            <button type="button" class="link-button muted-link" @click="clearSearch">닫기</button>
          </header>
          <p v-if="searchResults.length === 0" class="sheet-empty">검색 결과가 없어요. 다른 이름이나 주소로 찾아 보세요.</p>
          <ul class="sheet-list">
            <li v-for="(result, index) in searchResults" :key="result.providerPlaceId ?? index" class="result-row">
              <button type="button" class="cell" :aria-pressed="focusedResult === result" @click="focusResult(result)">
                <span class="cell-icon" :class="{ 'is-focused': focusedResult === result }"><MapPinIcon :size="20" aria-hidden="true" /></span>
                <span class="cell-main">
                  <span class="cell-title">{{ result.name }}</span>
                  <span class="cell-sub">{{ result.address }}</span>
                </span>
              </button>
              <a
                v-if="result.providerUrl"
                class="result-link"
                :href="result.providerUrl"
                target="_blank"
                rel="noopener noreferrer"
                :aria-label="`${result.name} 카카오맵에서 평점·리뷰 보기`"
              >리뷰</a>
            </li>
          </ul>
        </template>

        <!-- All places -->
        <template v-else>
          <header class="sheet-row">
            <h2 class="sheet-heading">
              장소 <span class="tnum accent">{{ pins.length }}</span>
              <small class="muted tnum">· 기록 {{ visitTotal }}개</small>
            </h2>
          </header>
          <p v-if="state === 'ready' && offMapCount > 0" class="sheet-note">
            이 기간 기록 {{ totalCount }}개 중 {{ offMapCount }}개는 좌표가 없어 지도에 없어요.
            <RouterLink to="/timeline">타임라인에서 보기</RouterLink>
          </p>
          <p v-if="state === 'ready' && pins.length === 0" class="sheet-empty">
            지도에 표시할 기록이 없어요. 좌표가 있는 장소로 확정한 기록만 핀으로 보여요.
          </p>
          <ul class="sheet-list">
            <li v-for="pin in pins" :key="pin.place.id">
              <button type="button" class="cell" @click="selectPin(pin.place.id, true)">
                <span class="cell-thumb"><PhotoThumb :url="pin.visits[0]?.coverThumbnailUrl ?? null" alt="" size="sm" /></span>
                <span class="cell-main">
                  <span class="cell-title">{{ pin.place.name }}</span>
                  <span class="cell-sub tnum">기록 {{ pin.visitCount }}개<template v-if="latestDate(pin)"> · 최근 {{ formatShortDate(latestDate(pin)) }}</template></span>
                </span>
                <span class="cell-side">
                  <StarScore v-if="myRating(pin)" :value="myRating(pin)!.average" />
                </span>
              </button>
            </li>
          </ul>
        </template>
      </div>
    </section>
  </div>
</template>

<style scoped>
.map-screen {
  position: relative;
  height: calc(100dvh - var(--tabbar-h) - env(safe-area-inset-bottom, 0px));
  overflow: hidden;
  background: var(--fill);
}
.map-canvas { position: absolute; inset: 0; z-index: 0; }

.map-top {
  position: absolute; top: 0; left: 0; right: 0; z-index: 10;
  display: grid; grid-template-columns: minmax(0, 1fr); gap: 10px;
  padding: calc(env(safe-area-inset-top, 0px) + 12px) 16px 0;
  pointer-events: none;
}
.map-top > * { pointer-events: auto; }
.map-top :deep(.chip-row) { margin: 0 -16px; padding: 2px 16px 6px; }

.map-search {
  display: flex; align-items: center; gap: 8px; height: 52px; padding: 0 6px 0 16px;
  border-radius: 16px; background: var(--card); box-shadow: var(--shadow-float);
}
.map-search-icon { flex: none; color: var(--text-3); }
.map-search input { flex: 1; min-width: 0; min-height: 0; height: 100%; padding: 0; border: 0; background: none; box-shadow: none; font-size: 16px; }
.map-search input:focus { box-shadow: none; background: none; }
.map-search-clear { flex: none; display: grid; place-items: center; width: 32px; height: 32px; border: 0; border-radius: 50%; background: var(--fill); color: var(--text-3); cursor: pointer; }
.map-search-mode { flex: none; height: 36px; padding: 0 12px; border: 0; border-radius: 10px; background: var(--primary-soft); color: var(--primary); font: inherit; font-size: 13px; font-weight: 700; cursor: pointer; }

.map-toast { justify-self: center; margin: 0; padding: 10px 16px; border-radius: 999px; background: rgba(25, 31, 40, .88); color: #fff; font-size: 14px; font-weight: 500; text-align: center; }
.map-toast .link-button { color: #8ec5ff; padding: 0; }

.map-fab {
  position: absolute; right: 16px; bottom: calc(38% + 16px); z-index: 9;
  display: grid; place-items: center; width: 48px; height: 48px; border: 0; border-radius: 50%;
  background: var(--card); color: var(--text-2); box-shadow: var(--shadow-float); cursor: pointer;
  transition: bottom .3s cubic-bezier(.2, .8, .2, 1);
}
.map-sheet.is-full ~ .map-fab, .map-screen:has(.map-sheet.is-full) .map-fab { opacity: 0; pointer-events: none; }

.map-sheet {
  position: absolute; left: 0; right: 0; bottom: 0; z-index: 20;
  display: flex; flex-direction: column; height: 38%;
  border-radius: 24px 24px 0 0; background: var(--card); box-shadow: 0 -6px 24px rgba(2, 32, 71, .08);
  transition: height .32s cubic-bezier(.2, .8, .2, 1);
}
.map-sheet.is-full { height: calc(100% - 132px); }
.map-sheet-handle { flex: none; display: grid; place-items: center; width: 100%; height: 28px; border: 0; background: none; cursor: grab; touch-action: none; }
.map-sheet-handle span { width: 40px; height: 5px; border-radius: 3px; background: var(--fill-strong); }
.map-sheet-body { flex: 1; overflow-y: auto; padding-bottom: 16px; overscroll-behavior: contain; }

.sheet-row { display: flex; align-items: center; gap: 4px; justify-content: space-between; padding: 0 20px 6px; }
.sheet-row .icon-button + .sheet-heading { flex: 1; }
.sheet-heading { margin: 0; overflow: hidden; font-size: 20px; font-weight: 700; letter-spacing: -.02em; text-overflow: ellipsis; white-space: nowrap; }
.sheet-heading small { font-size: 15px; font-weight: 500; }
.accent { color: var(--primary); }
.icon-button { display: grid; place-items: center; width: 36px; height: 36px; margin-left: -10px; border: 0; border-radius: 10px; background: none; color: var(--text-2); cursor: pointer; }
.icon-button:active { background: var(--fill); }
.muted-link { color: var(--text-3); }

.place-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; padding: 0 20px 14px; font-size: 14px; }
.place-score { font-size: 17px; }
.provider-link { width: auto; margin: 0 20px 8px; }
.sheet-list { margin: 0; padding: 0; list-style: none; }
.sheet-note, .sheet-empty { margin: 0 20px 8px; color: var(--text-3); font-size: 14px; }
.sheet-note { padding: 10px 14px; border-radius: 12px; background: var(--fill); }

.result-row { display: flex; align-items: center; padding-right: 16px; }
.result-row .cell { flex: 1; min-width: 0; }
.result-link { flex: none; padding: 7px 10px; border-radius: 10px; background: var(--fill); color: var(--text-2); font-size: 13px; font-weight: 600; text-decoration: none; }
.cell-icon.is-focused { background: var(--primary-soft); color: var(--primary); }
.cell[aria-pressed="true"] .cell-title { color: var(--primary); }
</style>
