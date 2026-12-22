<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { searchPlaces, type PlaceCandidate, type PlaceSearch } from '../api/places'
import { listMapPins, listVisits } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import { createMap, DEFAULT_CENTER, DEFAULT_ZOOM, type LatLng, type MapHandle, type PinMarker } from '../components/map'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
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

/** Average of the owner's own ratings at a place; external ratings are never mixed in. */
function myRating(pin: MapPin): { average: string; count: number } | null {
  const scores = pin.visits.map((visit) => visit.rating).filter((rating): rating is number => rating !== null)
  if (scores.length === 0) return null
  const average = scores.reduce((sum, score) => sum + score, 0) / scores.length
  return { average: average.toFixed(1), count: scores.length }
}

// Location search: moves the map only. Saving a place still happens in the draft's place picker.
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
    renderMarkers(false)
    if (items.length > 0) focusResult(items[0])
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
  searchResults.value = null
  focusedResult.value = null
  searchState.value = 'idle'
  map?.setRing(null)
}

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
  <section class="page-head">
    <h1>지도</h1>
  </section>

  <DateFilterBar link-to="/timeline" />

  <p v-if="state === 'ready' && offMapCount > 0" class="hint" role="note">
    이 기간 방문 {{ totalCount }}개 중 {{ offMapCount }}개는 장소가 정해지지 않았거나 좌표가 없어 지도에 없어요.
    <RouterLink to="/timeline">타임라인</RouterLink>에서 볼 수 있어요.
  </p>

  <form class="map-search" role="search" aria-label="지도에서 위치 찾기" @submit.prevent="searchLocation">
    <select v-model="searchMode" aria-label="검색 방식">
      <option value="keyword">장소명</option>
      <option value="address">주소</option>
    </select>
    <input v-model="searchQuery" type="text" maxlength="100" enterkeyhint="search"
      :placeholder="searchMode === 'keyword' ? '가게·관광지 이름' : '도로명·지번 주소'" aria-label="검색어"
      @keydown.enter="($event.isComposing || $event.keyCode === 229) && $event.preventDefault()" />
    <button type="submit" class="button button-primary" :disabled="searchState === 'loading' || !searchQuery.trim()">
      {{ searchState === 'loading' ? '찾는 중…' : '찾기' }}
    </button>
  </form>
  <p v-if="searchState === 'error'" class="hint" role="alert">{{ searchError }}</p>

  <div class="map-layout">
    <div class="map-frame">
      <div ref="container" class="map" role="application" aria-label="방문 지도"></div>
      <div v-if="state === 'loading'" class="map-overlay"><StateMessage kind="loading" title="지도를 불러오는 중이에요" /></div>
      <div v-else-if="!filter.isValid.value" class="map-overlay"><StateMessage kind="empty" title="날짜 범위를 확인해 주세요" /></div>
      <div v-else-if="state === 'error'" class="map-overlay">
        <StateMessage kind="error" title="지도를 불러오지 못했어요" :description="loadError" @retry="load" />
      </div>
      <div v-else-if="pins.length === 0" class="map-overlay">
        <StateMessage
          kind="empty"
          title="지도에 표시할 방문이 없어요"
          description="좌표가 있는 장소로 확정한 방문만 핀으로 보여요. 좌표 없는 방문은 타임라인에서 볼 수 있어요."
        />
      </div>
    </div>

    <aside class="map-panel" aria-label="장소별 방문">
      <template v-if="selectedPin">
        <header class="map-panel-head">
          <h2>{{ selectedPin.place.name }}</h2>
          <span class="badge">방문 {{ selectedPin.visitCount }}번</span>
          <button type="button" class="link-button" @click="selectedPlaceId = null; renderMarkers(false)">목록으로</button>
        </header>
        <p class="pin-meta small">
          <template v-if="myRating(selectedPin)">
            내 별점 ★ {{ myRating(selectedPin)!.average }} <span class="muted">({{ myRating(selectedPin)!.count }}번 평가)</span>
          </template>
          <span v-else class="muted">아직 매긴 별점이 없어요.</span>
          <a v-if="selectedPin.place.providerUrl" :href="selectedPin.place.providerUrl" target="_blank" rel="noopener noreferrer">
            카카오맵에서 보기
          </a>
        </p>
        <ul class="pin-visits">
          <li v-for="visit in selectedPin.visits" :key="visit.id">
            <RouterLink :to="`/visits/${visit.id}`" class="pin-visit">
              <PhotoThumb :url="visit.coverThumbnailUrl" :alt="`${formatLocalDate(visit.localDate)} 방문 대표 사진`" size="sm" />
              <span>
                <strong>{{ formatLocalDate(visit.localDate) }}</strong>
                <span class="muted small">{{ formatLocalTime(visit.localTime) }}<template v-if="visit.rating"> · ★ {{ visit.rating }}</template></span>
              </span>
            </RouterLink>
          </li>
        </ul>
      </template>
      <template v-else-if="searchResults">
        <header class="map-panel-head">
          <h2>검색 결과 {{ searchResults.length }}곳</h2>
          <button type="button" class="link-button" @click="clearSearch">닫기</button>
        </header>
        <p v-if="searchResults.length === 0" class="small muted">검색 결과가 없어요. 다른 이름이나 주소로 찾아 보세요.</p>
        <ul class="pin-list">
          <li v-for="(result, index) in searchResults" :key="result.providerPlaceId ?? index">
            <button type="button" class="pin-list-item" :aria-pressed="focusedResult === result" @click="focusResult(result)">
              <span>
                <span>{{ result.name }}</span>
                <span class="muted small search-address">{{ result.address }}</span>
              </span>
            </button>
            <a v-if="result.providerUrl" class="small search-link" :href="result.providerUrl" target="_blank"
              rel="noopener noreferrer" :aria-label="`${result.name} 카카오맵에서 평점·리뷰 보기`">카카오맵 평점·리뷰 보기</a>
          </li>
        </ul>
      </template>
      <template v-else-if="state === 'ready' && pins.length > 0">
        <h2 class="map-panel-title">장소 {{ pins.length }}곳</h2>
        <ul class="pin-list">
          <li v-for="pin in pins" :key="pin.place.id">
            <button type="button" class="pin-list-item" @click="selectPin(pin.place.id, true)">
              <span>{{ pin.place.name }}</span>
              <span class="pin-list-side">
                <span v-if="myRating(pin)" class="small muted">★ {{ myRating(pin)!.average }}</span>
                <span class="badge">{{ pin.visitCount }}</span>
              </span>
            </button>
          </li>
        </ul>
      </template>
    </aside>
  </div>
</template>
