<script lang="ts">
import { ref as moduleRef } from 'vue'
import type { PlaceSort as Sort } from '../composables/usePlaces'

// Module scope, so the order and category survive opening a place and coming back.
const sort = moduleRef<Sort>('recent')
const category = moduleRef<string | null>(null)
const folder = moduleRef<number | null>(null)
</script>

<script setup lang="ts">
import { onClickOutside, useDebounceFn } from '@vueuse/core'
import { ChevronDown, ChevronRight, Heart, List, Search, Settings2, Star, X, LocateFixed, Map as MapIcon, MapPinOff } from 'lucide-vue-next'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { colorHex, listSavedLists, listSavedPlaces, type SavedList } from '../api/lists'
import { importPlace, searchPlaces, type PlaceCandidate } from '../api/places'
import FolderManagerSheet from '../components/FolderManagerSheet.vue'
import SaveToListSheet from '../components/SaveToListSheet.vue'
import { listVisits } from '../api/visits'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import { createMap, DEFAULT_CENTER, DEFAULT_ZOOM, type LatLng, type MapHandle, type PinMarker } from '../components/map'
import StarScore from '../components/ui/StarScore.vue'
import { thumbnailSrc } from '../composables/useCurrentUser'
import { formatKoreanTime, formatLocalDate, formatShortDate } from '../composables/useDateFilter'
import {
  categoryCounts, groupByPlace, groupByRegion, PLACE_SORTS, sortPlaces, summarizePlace, type PlaceSummary,
} from '../composables/usePlaces'
import type { Visit } from '../types/api'

const route = useRoute()
const router = useRouter()
const mode = computed<'list' | 'map'>(() => route.query.view === 'map' ? 'map' : 'list')
/** 다녀온 곳 (places with visits) or 찜 (places in saved lists, visited or not). */
const tab = computed<'visited' | 'saved'>(() => route.query.tab === 'saved' ? 'saved' : 'visited')

const state = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref('')
const places = ref<PlaceSummary[]>([])
const unplaced = ref<Visit[]>([])
const lists = ref<SavedList[]>([])
/** Place id → ids of the lists holding it. */
const listIdsByPlace = ref(new Map<number, number[]>())
const savedSummaries = ref<PlaceSummary[]>([])
let controller: AbortController | null = null

const listById = computed(() => new Map(lists.value.map((list) => [list.id, list])))
const base = computed(() => {
  if (tab.value === 'visited') return places.value
  return folder.value === null ? savedSummaries.value
    : savedSummaries.value.filter((summary) => listIdsByPlace.value.get(summary.place.id)?.includes(folder.value!))
})
const categories = computed(() => categoryCounts(base.value))
const sortOpen = ref(false)
const sortBox = ref<HTMLElement | null>(null)
onClickOutside(sortBox, () => { sortOpen.value = false })
const sortLabel = computed(() => PLACE_SORTS.find((option) => option.value === sort.value)?.label ?? '')
const sorted = computed(() => sortPlaces(base.value, sort.value)
  .filter((summary) => category.value === null || summary.category.label === category.value))
const regions = computed(() => groupByRegion(sorted.value))
const mapped = computed(() => sorted.value.filter((summary) => summary.hasCoordinates))
const offMapCount = computed(() => sorted.value.length - mapped.value.length)
const visitTotal = computed(() => places.value.reduce((sum, summary) => sum + summary.visits.length, 0) + unplaced.value.length)

async function load() {
  controller?.abort()
  controller = new AbortController()
  const { signal } = controller
  state.value = 'loading'
  try {
    // Every confirmed visit: places without coordinates still belong in the list.
    const [visits, saved, folders] = await Promise.all([
      listVisits({}, signal), listSavedPlaces(signal), listSavedLists(signal),
    ])
    if (signal.aborted) return
    const grouped = groupByPlace(visits)
    places.value = grouped.places
    unplaced.value = grouped.unplaced
    lists.value = folders
    listIdsByPlace.value = new Map(saved.map((item) => [item.place.id, item.listIds]))
    // A saved place shows its visits when it has any.
    const visited = new Map(grouped.places.map((summary) => [summary.place.id, summary]))
    savedSummaries.value = saved.map((item) => visited.get(item.place.id) ?? summarizePlace(item.place, []))
    if (folder.value !== null && !folders.some((list) => list.id === folder.value)) folder.value = null
    if (category.value && !categories.value.some((item) => item.label === category.value)) category.value = null
    state.value = 'ready'
  } catch (error) {
    if (signal.aborted) return
    loadError.value = errorMessage(error)
    state.value = 'error'
  }
}

function setQuery(next: { view?: 'list' | 'map'; tab?: 'visited' | 'saved' }) {
  const view = next.view ?? mode.value
  const nextTab = next.tab ?? tab.value
  void router.replace({ query: { ...(view === 'map' ? { view: 'map' } : {}), ...(nextTab === 'saved' ? { tab: 'saved' } : {}) } })
}

function setMode(next: 'list' | 'map') {
  setQuery({ view: next })
}

function setTab(next: 'visited' | 'saved') {
  category.value = null
  setQuery({ tab: next })
}

/** Kakao ids of saved places, to mark search results already saved. */
const savedProviderIds = computed(() => new Set(savedSummaries.value
  .map((summary) => summary.place.providerUrl?.split('/').pop())
  .filter((id): id is string => !!id)))

function foldersOf(summary: PlaceSummary): SavedList[] {
  return (listIdsByPlace.value.get(summary.place.id) ?? []).map((id) => listById.value.get(id)).filter((list): list is SavedList => !!list)
}

function pinColor(summary: PlaceSummary): string | undefined {
  // With a folder chosen, its pins wear that folder's color even if the place is in other folders too.
  const chosen = tab.value === 'saved' && folder.value !== null ? listById.value.get(folder.value) : undefined
  if (chosen && listIdsByPlace.value.get(summary.place.id)?.includes(chosen.id)) return colorHex(chosen.color)
  const first = foldersOf(summary)[0]
  return first ? colorHex(first.color) : undefined
}

/** 다녀온 곳 pins are all black; 찜 pins wear their folder color. */
const VISITED_PIN = '#191f28'
function mapPinColor(summary: PlaceSummary): string | undefined {
  return tab.value === 'visited' ? VISITED_PIN : pinColor(summary)
}

function visitSummary(summary: PlaceSummary): string {
  if (summary.visits.length === 0) return '아직 안 가 봤어요'
  const latest = summary.latestDate ? ` · 최근 ${formatShortDate(summary.latestDate)}` : ''
  return `기록 ${summary.visits.length}번${latest}`
}

function categoryText(summary: PlaceSummary): string {
  return summary.category.detail ?? summary.category.label
}

// ---------------------------------------------------------------- map mode

const mapContainer = ref<HTMLDivElement | null>(null)
const rail = ref<HTMLDivElement | null>(null)
const selectedIndex = ref(0)
let map: MapHandle | null = null
let mapToken = 0

function positionOf(summary: PlaceSummary): LatLng {
  return { latitude: summary.place.latitude!, longitude: summary.place.longitude! }
}

function renderPins() {
  if (!map) return
  const markers: PinMarker[] = mapped.value.map((summary, index) => ({
    position: positionOf(summary),
    count: summary.visits.length,
    selected: index === selectedIndex.value,
    label: summary.place.name,
    onClick: () => selectCard(index, true),
    color: mapPinColor(summary),
  }))
  map.setPins(markers)
}

function fitAll() {
  if (!map) return
  const positions = mapped.value.map(positionOf)
  if (positions.length === 1) map.setView(positions[0], 14)
  else if (positions.length > 1) map.fitTo(positions, 15)
  else map.setView(DEFAULT_CENTER, DEFAULT_ZOOM)
}

function focusSelected() {
  const summary = mapped.value[selectedIndex.value]
  if (map && summary) map.setView(positionOf(summary), Math.max(map.getZoom(), 13))
}

/** Pin tap: scroll the card rail to that place. */
function selectCard(index: number, fromPin: boolean) {
  selectedIndex.value = index
  renderPins()
  if (fromPin) {
    const card = rail.value?.children[index] as HTMLElement | undefined
    card?.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' })
  }
  focusSelected()
}

/** Card swipe: the card nearest the rail's centre becomes the selected place. */
const onRailScroll = useDebounceFn(() => {
  const el = rail.value
  if (!el) return
  const centre = el.scrollLeft + el.clientWidth / 2
  let nearest = 0
  let best = Infinity
  Array.from(el.children).forEach((child, index) => {
    const card = child as HTMLElement
    const distance = Math.abs(card.offsetLeft + card.offsetWidth / 2 - centre)
    if (distance < best) {
      best = distance
      nearest = index
    }
  })
  if (nearest !== selectedIndex.value) selectCard(nearest, false)
}, 120)

async function openMap() {
  const token = ++mapToken
  await nextTick()
  if (!mapContainer.value || map) return
  const created = await createMap(mapContainer.value, { center: DEFAULT_CENTER, zoom: DEFAULT_ZOOM })
  if (token !== mapToken || mode.value !== 'map') {
    created.destroy()
    return
  }
  map = created
  selectedIndex.value = 0
  renderPins()
  fitAll()
}

function closeMap() {
  mapToken += 1
  map?.destroy()
  map = null
}

watch([mode, state], ([next, loaded]) => {
  if (next === 'map' && loaded === 'ready') void openMap()
  else if (next !== 'map') closeMap()
}, { immediate: true })

watch([sort, category, folder, tab], () => {
  selectedIndex.value = 0
  rail.value?.scrollTo({ left: 0 })
  renderPins()
})

// ---------------------------------------------------------------- location search (map mode)
// Finds places on Kakao, including ones never visited, so they can be saved to a list.

const searchQuery = ref('')
const results = ref<PlaceCandidate[] | null>(null)
const searchState = ref<'idle' | 'loading' | 'error'>('idle')
const searchError = ref('')
const resultIndex = ref(0)
let searchController: AbortController | null = null

async function search() {
  const q = searchQuery.value.trim()
  if (!q) return
  searchController?.abort()
  const request = new AbortController()
  searchController = request
  searchState.value = 'loading'
  try {
    const { items } = await searchPlaces({ mode: 'keyword', q }, request.signal)
    results.value = items
    searchState.value = 'idle'
    resultIndex.value = 0
    ;(document.activeElement as HTMLElement | null)?.blur()
    await nextTick()
    resultRail.value?.scrollTo({ left: 0 })
    focusResult(0)
  } catch (error) {
    if (request.signal.aborted) return
    searchError.value = isApiError(error, 'PLACE_SEARCH_DISABLED')
      ? '장소 검색이 꺼져 있어요. 카카오 REST API 키를 설정하면 쓸 수 있어요.'
      : errorMessage(error)
    searchState.value = 'error'
  }
}

function clearSearch() {
  searchController?.abort()
  searchQuery.value = ''
  results.value = null
  searchState.value = 'idle'
  map?.setRing(null)
}

function focusResult(index: number) {
  const result = results.value?.[index]
  if (!result || !map) return
  resultIndex.value = index
  map.setRing(result)
  map.setView(result, 16)
}

const resultRail = ref<HTMLDivElement | null>(null)
const onResultScroll = useDebounceFn(() => {
  const el = resultRail.value
  if (!el) return
  const centre = el.scrollLeft + el.clientWidth / 2
  let nearest = 0
  let best = Infinity
  Array.from(el.children).forEach((child, index) => {
    const card = child as HTMLElement
    const distance = Math.abs(card.offsetLeft + card.offsetWidth / 2 - centre)
    if (distance < best) {
      best = distance
      nearest = index
    }
  })
  if (nearest !== resultIndex.value) focusResult(nearest)
}, 120)

function onSearchKeydown(event: KeyboardEvent) {
  // Enter while a Korean syllable is composing only commits it.
  if (event.isComposing || event.keyCode === 229) event.preventDefault()
}

// ---------------------------------------------------------------- save sheet

const managing = ref(false)
const sheetOpen = ref(false)
const sheetPlace = ref<{ id: number; name: string; listIds: number[] } | null>(null)
const importing = ref(false)

/** A search result becomes one of the user's places first, then goes into lists. */
async function saveResult(result: PlaceCandidate) {
  if (!result.providerPlaceId || importing.value) return
  importing.value = true
  try {
    const place = await importPlace({
      mode: 'keyword', q: searchQuery.value.trim(), providerPlaceId: result.providerPlaceId,
      name: result.name, latitude: result.latitude, longitude: result.longitude,
    })
    sheetPlace.value = { id: place.id, name: place.name, listIds: listIdsByPlace.value.get(place.id) ?? [] }
    sheetOpen.value = true
  } catch (error) {
    searchError.value = errorMessage(error)
    searchState.value = 'error'
  } finally {
    importing.value = false
  }
}

function openSave(summary: PlaceSummary) {
  sheetPlace.value = { id: summary.place.id, name: summary.place.name, listIds: listIdsByPlace.value.get(summary.place.id) ?? [] }
  sheetOpen.value = true
}

async function onSaved() {
  await load()
  if (mode.value === 'map') renderPins()
}

function searchOnMap() {
  setMode('map')
  void nextTick(() => document.querySelector<HTMLInputElement>('.map-search input')?.focus())
}

void load()
onBeforeUnmount(() => {
  controller?.abort()
  searchController?.abort()
  closeMap()
})
</script>

<template>
  <h1 class="sr-only">Places</h1>

  <!-- ============================================================ list -->
  <template v-if="mode === 'list'">
    <header class="places-head">
      <div class="segmented places-tabs" role="group" aria-label="장소 보기">
        <button type="button" :aria-pressed="tab === 'visited'" @click="setTab('visited')">
          <Star :size="16" aria-hidden="true" /> 다녀온 곳 <span class="tnum">{{ places.length }}</span>
        </button>
        <button type="button" :aria-pressed="tab === 'saved'" @click="setTab('saved')">
          <Heart :size="16" aria-hidden="true" /> 찜 <span class="tnum">{{ savedSummaries.length }}</span>
        </button>
      </div>
      <!-- Both tabs: tabs → filter chips → count and sort. -->
      <div v-if="tab === 'visited' && categories.length" class="chip-row" role="group" aria-label="장소 분류">
        <button type="button" class="chip" :aria-pressed="category === null" @click="category = null">
          전체 <span class="chip-count tnum">{{ places.length }}</span>
        </button>
        <button v-for="item in categories" :key="item.label" type="button" class="chip"
          :aria-pressed="category === item.label" @click="category = item.label">
          {{ item.label }} <span class="chip-count tnum">{{ item.count }}</span>
        </button>
      </div>
      <div v-if="tab === 'saved'" class="chip-row" role="group" aria-label="찜 폴더">
        <button type="button" class="chip" :aria-pressed="folder === null" @click="folder = null">
          전체 <span class="chip-count tnum">{{ savedSummaries.length }}</span>
        </button>
        <button v-for="list in lists" :key="list.id" type="button" class="chip"
          :aria-pressed="folder === list.id" @click="folder = list.id">
          <span class="folder-dot" :style="{ background: colorHex(list.color) }" aria-hidden="true"></span>
          {{ list.name }} <span class="chip-count tnum">{{ list.placeCount }}</span>
        </button>
        <button type="button" class="chip chip-manage" @click="managing = true">
          <Settings2 :size="15" aria-hidden="true" /> {{ lists.length ? '폴더 관리' : '폴더 만들기' }}
        </button>
      </div>
      <div class="places-head-row">
        <p class="places-count tnum">
          <template v-if="tab === 'visited'">
            장소 <strong>{{ places.length }}</strong>곳
            <span class="muted">· 기록 {{ visitTotal }}개</span>
          </template>
          <template v-else>찜한 장소 <strong>{{ base.length }}</strong>곳</template>
        </p>
        <div ref="sortBox" class="sort-select" @keydown.esc="sortOpen = false">
          <button type="button" class="sort-button" aria-haspopup="listbox" :aria-expanded="sortOpen" @click="sortOpen = !sortOpen">
            <span class="sr-only">정렬: </span>{{ sortLabel }}<ChevronDown :size="14" aria-hidden="true" />
          </button>
          <div v-if="sortOpen" class="pop-menu sort-menu" role="listbox" aria-label="정렬">
            <button v-for="option in PLACE_SORTS" :key="option.value" type="button" role="option" class="pop-option"
              :aria-selected="sort === option.value" @click="sort = option.value; sortOpen = false">{{ option.label }}</button>
          </div>
        </div>
      </div>
    </header>

    <StateMessage v-if="state === 'loading'" kind="loading" title="장소를 불러오는 중이에요" />
    <StateMessage v-else-if="state === 'error'" kind="error" title="장소를 불러오지 못했어요" :description="loadError" @retry="load" />
    <StateMessage v-else-if="tab === 'visited' && places.length === 0 && unplaced.length === 0" kind="empty"
      title="아직 다녀온 곳이 없어요" description="사진을 올려 기록을 남기면 장소가 모여요." />
    <StateMessage v-else-if="tab === 'saved' && base.length === 0" kind="empty"
      :title="savedSummaries.length ? '이 폴더에 찜한 장소가 없어요' : '아직 찜한 장소가 없어요'"
      description="지도에서 가고 싶은 곳을 찾아 찜해 보세요.">
      <button type="button" class="button button-primary" @click="searchOnMap"><Search :size="18" aria-hidden="true" /> 지도에서 찾기</button>
    </StateMessage>

    <template v-else>
      <section v-for="group in regions" :key="group.region" class="region">
        <header class="group-header">
          <h2>{{ group.region }} <span class="region-count tnum">{{ group.places.length }}곳</span></h2>
        </header>
      <ul class="place-list">
        <li v-for="summary in group.places" :key="summary.place.id">
          <RouterLink :to="`/places/${summary.place.id}`" class="place-card press" :class="{ 'is-compact': !summary.visits.length }">
            <div v-if="summary.visits.length" class="place-photos" :data-count="Math.max(summary.photos.length, 1)">
              <img v-for="photo in summary.photos" :key="photo.id" :src="thumbnailSrc(photo.thumbnailUrl)" alt="" loading="lazy" decoding="async" />
              <span v-if="summary.photos.length === 0" class="place-photos-empty">사진 없음</span>
            </div>
            <div class="place-body">
              <div class="place-title-row">
                <h3 class="place-name">
                  <span v-for="list in foldersOf(summary)" :key="list.id" class="folder-dot" :style="{ background: colorHex(list.color) }" :title="list.name" aria-hidden="true"></span>
                  {{ summary.place.name }}
                </h3>
                <StarScore v-if="summary.rating !== null" :value="summary.rating.toFixed(1)" :size="16" class="place-rating" />
              </div>
              <p class="place-meta tnum">
                <span class="place-category">{{ categoryText(summary) }}</span>
                <span aria-hidden="true">·</span>
                {{ visitSummary(summary) }}
                <span v-if="!summary.hasCoordinates" class="place-tag"><MapPinOff :size="12" aria-hidden="true" /> 지도에 없음</span>
              </p>
              <p v-if="summary.latestNote" class="place-note">“{{ summary.latestNote }}”</p>
              <p v-if="!summary.visits.length && summary.place.address" class="place-address">{{ summary.place.address }}</p>
            </div>
          </RouterLink>
          <button type="button" class="card-save" :class="{ 'is-saved': foldersOf(summary).length }"
            :style="{ color: pinColor(summary) }" :aria-label="`${summary.place.name} 찜 폴더 정하기`" @click="openSave(summary)">
            <Heart :size="20" :fill="foldersOf(summary).length ? 'currentColor' : 'none'" aria-hidden="true" />
          </button>
        </li>
      </ul>
      </section>

      <section v-if="tab === 'visited' && unplaced.length && category === null" class="unplaced" aria-labelledby="unplaced-title">
        <h2 id="unplaced-title" class="unplaced-title">장소를 정하지 않은 기록 <span class="tnum muted">{{ unplaced.length }}</span></h2>
        <ul class="cell-list">
          <li v-for="visit in unplaced" :key="visit.id">
            <RouterLink :to="`/visits/${visit.id}`" class="cell">
              <span class="cell-thumb"><PhotoThumb :url="visit.photos[0]?.thumbnailUrl ?? null" alt="" size="sm" /></span>
              <span class="cell-main">
                <span class="cell-title tnum">{{ formatLocalDate(visit.localDate) }}</span>
                <span class="cell-sub tnum">{{ formatKoreanTime(visit.localTime) }} · 사진 {{ visit.photos.length }}장</span>
              </span>
              <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
            </RouterLink>
          </li>
        </ul>
      </section>
      <div class="places-end" aria-hidden="true"></div>
    </template>

    <button v-if="state === 'ready' && (mapped.length || tab === 'saved')" type="button" class="mode-pill" @click="setMode('map')">
      <MapIcon :size="18" aria-hidden="true" /> 지도
    </button>
  </template>

  <!-- ============================================================ map -->
  <div v-else class="places-map">
    <div ref="mapContainer" class="places-map-canvas" role="application" aria-label="장소 지도"></div>

    <div class="places-map-top">
      <form class="map-search" role="search" aria-label="장소 찾기" @submit.prevent="search">
        <Search class="map-search-icon" :size="20" aria-hidden="true" />
        <input v-model="searchQuery" type="text" maxlength="100" enterkeyhint="search" placeholder="가고 싶은 장소 찾기"
          aria-label="검색어" @keydown.enter="onSearchKeydown" />
        <button v-if="searchQuery || results" type="button" class="map-search-clear" aria-label="검색 지우기" @click="clearSearch">
          <X :size="18" aria-hidden="true" />
        </button>
      </form>
      <!-- The 다녀온 곳/찜 switch stays put; the filter chips beside it scroll sideways. -->
      <div v-if="!results" class="map-filter-bar">
      <div class="map-tabs" role="group" aria-label="장소 보기">
        <button type="button" :aria-pressed="tab === 'visited'" @click="setTab('visited')">
          <Star :size="16" aria-hidden="true" /> 다녀온 곳
        </button>
        <button type="button" :aria-pressed="tab === 'saved'" @click="setTab('saved')">
          <Heart :size="16" aria-hidden="true" /> 찜
        </button>
      </div>
      <div v-if="tab === 'saved' ? lists.length : categories.length" class="chip-row map-filters" role="group"
        :aria-label="tab === 'saved' ? '찜 폴더' : '장소 분류'">
        <template v-if="tab === 'saved'">
          <button v-for="list in lists" :key="list.id" type="button" class="chip chip-float"
            :aria-pressed="folder === list.id" @click="folder = folder === list.id ? null : list.id">
            <span class="folder-dot" :style="{ background: colorHex(list.color) }" aria-hidden="true"></span>{{ list.name }}
          </button>
        </template>
        <template v-else>
          <button v-for="item in categories" :key="item.label" type="button" class="chip chip-float"
            :aria-pressed="category === item.label" @click="category = category === item.label ? null : item.label">{{ item.label }} {{ item.count }}</button>
        </template>
      </div>
      </div>
      <p v-if="searchState === 'loading'" class="map-toast" role="status">찾는 중이에요…</p>
      <p v-else-if="searchState === 'error'" class="map-toast" role="alert">{{ searchError }}</p>
      <p v-else-if="results && results.length === 0" class="map-toast">검색 결과가 없어요</p>
      <p v-if="state === 'loading'" class="map-toast" role="status">장소를 불러오는 중이에요…</p>
      <p v-else-if="state === 'error'" class="map-toast" role="alert">
        장소를 불러오지 못했어요. <button type="button" class="link-button" @click="load">다시 시도</button>
      </p>
      <p v-else-if="!results && offMapCount > 0" class="map-toast">좌표가 없는 {{ offMapCount }}곳은 목록에서 볼 수 있어요</p>
    </div>

    <button type="button" class="map-fab" aria-label="모든 장소가 보이게 지도 맞추기" @click="fitAll">
      <LocateFixed :size="22" aria-hidden="true" />
    </button>

    <div v-if="results && results.length" ref="resultRail" class="place-rail" aria-label="검색 결과" @scroll.passive="onResultScroll">
      <div v-for="(result, index) in results" :key="result.providerPlaceId ?? index" class="rail-card is-result"
        :class="{ 'is-selected': index === resultIndex }" @click="focusResult(index)">
        <span class="rail-body">
          <span class="rail-name">{{ result.name }}</span>
          <span v-if="result.category" class="rail-meta">{{ result.category.split('>').pop()?.trim() }}</span>
          <span class="rail-meta">{{ result.address }}</span>
        </span>
        <button v-if="result.providerPlaceId" type="button" class="button button-small button-tonal rail-save"
          :class="{ 'is-saved': savedProviderIds.has(result.providerPlaceId) }" :disabled="importing" @click.stop="saveResult(result)">
          <Heart :size="15" :fill="savedProviderIds.has(result.providerPlaceId) ? 'currentColor' : 'none'" aria-hidden="true" />
          {{ savedProviderIds.has(result.providerPlaceId) ? '찜함' : '찜' }}
        </button>
      </div>
    </div>
    <div v-else-if="mapped.length" ref="rail" class="place-rail" aria-label="지도의 장소" @scroll.passive="onRailScroll">
      <RouterLink v-for="(summary, index) in mapped" :key="summary.place.id" :to="`/places/${summary.place.id}`"
        class="rail-card" :class="{ 'is-selected': index === selectedIndex }">
        <span v-if="summary.visits.length" class="rail-photo"><PhotoThumb :url="summary.photos[0]?.thumbnailUrl ?? null" alt="" size="md" /></span>
        <span v-else class="rail-photo rail-wish" :style="{ color: pinColor(summary) }">
          <Heart :size="26" fill="currentColor" aria-hidden="true" />
          <span>{{ categoryText(summary) }}</span>
        </span>
        <span class="rail-body">
          <span class="rail-name">{{ summary.place.name }}</span>
          <span class="rail-meta tnum">{{ visitSummary(summary) }}</span>
          <span v-if="!summary.visits.length && summary.place.address" class="rail-meta rail-address">{{ summary.place.address }}</span>
          <StarScore v-if="summary.rating !== null" :value="summary.rating.toFixed(1)" />
        </span>
      </RouterLink>
    </div>

    <button type="button" class="mode-pill is-map" @click="setMode('list')">
      <List :size="18" aria-hidden="true" /> 목록
    </button>
  </div>

  <FolderManagerSheet v-model:open="managing" :lists="lists" @changed="onSaved" />
  <SaveToListSheet v-if="sheetPlace" v-model:open="sheetOpen" :place-id="sheetPlace.id" :place-name="sheetPlace.name"
    :list-ids="sheetPlace.listIds" @saved="onSaved" />
</template>

<style scoped>
/* ---------- list ---------- */
.places-head { display: grid; gap: 12px; margin: 4px 0 4px; }
.places-tabs button { display: inline-flex; align-items: center; justify-content: center; gap: 5px; }
.places-tabs button span { margin-left: 2px; color: var(--text-3); font-weight: 500; }
.folder-dot { display: inline-block; flex: none; width: 9px; height: 9px; margin-right: 2px; border-radius: 50%; vertical-align: middle; }
.place-list > li { position: relative; }
.card-save {
  position: absolute; top: 10px; right: 10px; display: grid; place-items: center; width: 38px; height: 38px;
  border: 0; border-radius: 50%; background: rgba(255, 255, 255, .92); color: var(--text-3); box-shadow: 0 2px 8px rgba(0, 0, 0, .12); cursor: pointer;
}
.card-save:not(.is-saved) { color: var(--text-3) !important; }
.chip-manage { color: var(--text-3); }
.rail-wish { display: grid; place-items: center; align-content: center; gap: 4px; border-radius: 12px; background: var(--fill); font-size: 11px; font-weight: 700; }
.rail-wish span { color: var(--text-3); }
.rail-address { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.map-search {
  display: flex; align-items: center; gap: 8px; height: 50px; padding: 0 6px 0 16px;
  border-radius: 16px; background: var(--card); box-shadow: var(--shadow-float);
}
.map-search-icon { flex: none; color: var(--text-3); }
.map-search input { flex: 1; min-width: 0; min-height: 0; height: 100%; padding: 0; border: 0; background: none; box-shadow: none; font-size: 16px; }
.map-search input:focus { box-shadow: none; background: none; }
.map-search-clear { flex: none; display: grid; place-items: center; width: 32px; height: 32px; border: 0; border-radius: 50%; background: var(--fill); color: var(--text-3); cursor: pointer; }
.rail-card.is-result { justify-content: space-between; min-height: 84px; cursor: pointer; }
.rail-card.is-result .rail-meta { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.rail-save { flex: none; display: inline-flex; align-items: center; gap: 4px; }
.rail-save.is-saved { background: var(--red-soft); color: var(--red); }
.place-card.is-compact .place-body { padding-right: 60px; }
.place-card.is-compact + .card-save { top: 50%; transform: translateY(-50%); box-shadow: none; background: var(--fill); }
.place-address { margin: 6px 0 0; color: var(--text-3); font-size: 13px; }
.places-head-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.sort-select { position: relative; }
.sort-button { display: inline-flex; align-items: center; gap: 2px; min-height: 32px; padding: 0 0 0 6px; border: 0; background: none; color: var(--text-2); font: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
.sort-button svg { color: var(--text-3); transition: transform .15s; }
.sort-button[aria-expanded="true"] svg { transform: rotate(180deg); }
.sort-menu { right: 0; min-width: 140px; }
.chip-count { color: var(--text-3); font-weight: 500; }
.chip[aria-pressed="true"] .chip-count { color: rgba(255, 255, 255, .7); }
.region-count { margin-left: 4px; color: var(--text-3); font-size: 14px; font-weight: 500; }
.place-category { color: var(--text-2); font-weight: 600; }
.places-count { margin: 0; color: var(--text-2); font-size: 15px; }
.places-count strong { color: var(--text); font-size: 17px; }

.place-list { display: grid; gap: 14px; margin: 0; padding: 0; list-style: none; }
.place-card { display: block; overflow: hidden; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }

.place-photos { display: grid; gap: 2px; aspect-ratio: 16 / 9; background: var(--fill); }
.place-photos img { width: 100%; height: 100%; min-height: 0; object-fit: cover; }
.place-photos[data-count="2"] { grid-template-columns: 1fr 1fr; }
.place-photos[data-count="3"] { grid-template-columns: 2fr 1fr; grid-template-rows: 1fr 1fr; }
.place-photos[data-count="3"] img:first-child { grid-row: span 2; }
.place-photos-empty { display: grid; place-items: center; color: var(--text-4); font-size: 14px; }

.place-body { padding: 14px 18px 16px; }
.place-title-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.place-name { min-width: 0; margin: 0; overflow: hidden; font-size: 18px; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
.place-rating { flex: none; font-size: 15px; }
.place-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; margin: 4px 0 0; color: var(--text-3); font-size: 14px; }
.place-tag { display: inline-flex; align-items: center; gap: 3px; padding: 2px 8px; border-radius: 999px; background: var(--fill); color: var(--text-3); font-size: 12px; font-weight: 600; }
.place-note { display: -webkit-box; margin: 8px 0 0; overflow: hidden; color: var(--text-2); font-size: 15px; line-height: 1.5; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }

.unplaced { margin-top: 28px; }
/* Room for the floating 지도 button under the last card. */
.places-end { height: 64px; }
.unplaced-title { margin: 0 2px 10px; font-size: 17px; font-weight: 700; }

.mode-pill {
  position: fixed; left: 50%; bottom: calc(var(--tabbar-h) + 16px + env(safe-area-inset-bottom, 0px)); z-index: 40;
  display: inline-flex; align-items: center; gap: 6px; height: 44px; padding: 0 18px;
  border: 0; border-radius: 999px; background: var(--text); color: #fff; box-shadow: var(--shadow-float);
  font: inherit; font-size: 15px; font-weight: 700; cursor: pointer; transform: translateX(-50%);
}
.mode-pill:active { transform: translateX(-50%) scale(.96); }
.mode-pill.is-map { position: absolute; bottom: 16px; }

/* ---------- map ---------- */
.places-map { position: relative; height: calc(100dvh - var(--tabbar-h) - env(safe-area-inset-bottom, 0px)); overflow: hidden; background: var(--fill); }
.places-map-canvas { position: absolute; inset: 0; z-index: 0; }
.places-map-top {
  position: absolute; top: 0; left: 0; right: 0; z-index: 10;
  display: grid; gap: 10px; padding: calc(env(safe-area-inset-top, 0px) + 12px) 16px 0; pointer-events: none;
}
.places-map-top > * { pointer-events: auto; }
.places-map-top .chip-row { margin: 0 -16px; padding: 2px 16px 6px; }
.chip-float { box-shadow: var(--shadow-float); }
/* The 다녀온 곳/찜 switch is a different control from the filter chips beside it: fixed, squarer, same height. */
.map-filter-bar { display: flex; align-items: center; gap: 8px; margin: 0 -16px; padding-left: 16px; }
.map-tabs {
  flex: none; display: inline-flex; gap: 2px; height: 36px; padding: 3px; border-radius: 12px;
  background: var(--card); box-shadow: var(--shadow-float);
}
.map-tabs button {
  display: inline-flex; align-items: center; gap: 4px; padding: 0 10px; border: 0; border-radius: 9px;
  background: transparent; color: var(--text-2); font-size: 14px; font-weight: 700; cursor: pointer;
}
.map-tabs button[aria-pressed="true"] { background: var(--text); color: var(--card); }
.places-map-top .map-filters { flex: 1; min-width: 0; margin: 0; padding: 6px 16px 6px 2px; }
.chip-float:not([aria-pressed="true"]) { background: var(--card); }
.map-toast { justify-self: center; margin: 0; padding: 10px 16px; border-radius: 999px; background: rgba(25, 31, 40, .88); color: #fff; font-size: 14px; font-weight: 500; text-align: center; }
.map-toast .link-button { padding: 0; color: #8ec5ff; }

.map-fab {
  position: absolute; right: 16px; bottom: 212px; z-index: 9;
  display: grid; place-items: center; width: 48px; height: 48px; border: 0; border-radius: 50%;
  background: var(--card); color: var(--text-2); box-shadow: var(--shadow-float); cursor: pointer;
}

.place-rail {
  position: absolute; left: 0; right: 0; bottom: 72px; z-index: 20;
  display: flex; gap: 10px; padding: 4px 16px 8px; overflow-x: auto;
  scroll-snap-type: x mandatory; scrollbar-width: none; overscroll-behavior-x: contain;
}
.place-rail::-webkit-scrollbar { display: none; }
.rail-card {
  flex: 0 0 82%; display: flex; gap: 12px; align-items: center; padding: 12px;
  border: 2px solid transparent; border-radius: 18px; background: var(--card); color: var(--text);
  box-shadow: var(--shadow-float); text-decoration: none; scroll-snap-align: center;
}
.rail-card.is-selected { border-color: var(--primary); }
.rail-photo { flex: none; width: 84px; height: 84px; }
.rail-photo :deep(.thumb) { display: block; width: 100%; height: 100%; overflow: hidden; border-radius: 12px; }
.rail-photo :deep(img) { width: 100%; height: 100%; object-fit: cover; }
.rail-body { display: grid; gap: 3px; min-width: 0; }
.rail-name { overflow: hidden; font-size: 16px; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
.rail-meta { color: var(--text-3); font-size: 13px; }
</style>
