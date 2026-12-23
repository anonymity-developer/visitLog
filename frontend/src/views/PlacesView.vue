<script lang="ts">
import { ref as moduleRef } from 'vue'
import type { PlaceSort as Sort } from '../composables/usePlaces'

// Module scope, so the order and category survive opening a place and coming back.
const sort = moduleRef<Sort>('recent')
const category = moduleRef<string | null>(null)
</script>

<script setup lang="ts">
import { useDebounceFn } from '@vueuse/core'
import { ChevronDown, ChevronRight, List, LocateFixed, Map as MapIcon, MapPinOff } from 'lucide-vue-next'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { errorMessage } from '../api/client'
import { listVisits } from '../api/visits'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import { createMap, DEFAULT_CENTER, DEFAULT_ZOOM, type LatLng, type MapHandle, type PinMarker } from '../components/map'
import StarScore from '../components/ui/StarScore.vue'
import { thumbnailSrc } from '../composables/useCurrentUser'
import { formatKoreanTime, formatLocalDate, formatShortDate } from '../composables/useDateFilter'
import {
  categoryCounts, groupByPlace, groupByRegion, PLACE_SORTS, sortPlaces, type PlaceSummary,
} from '../composables/usePlaces'
import type { Visit } from '../types/api'

const route = useRoute()
const router = useRouter()
const mode = computed<'list' | 'map'>(() => route.query.view === 'map' ? 'map' : 'list')

const state = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref('')
const places = ref<PlaceSummary[]>([])
const unplaced = ref<Visit[]>([])
let controller: AbortController | null = null

const categories = computed(() => categoryCounts(places.value))
const sorted = computed(() => sortPlaces(places.value, sort.value)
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
    const grouped = groupByPlace(await listVisits({}, signal))
    if (signal.aborted) return
    places.value = grouped.places
    unplaced.value = grouped.unplaced
    if (category.value && !grouped.places.some((summary) => summary.category.label === category.value)) category.value = null
    state.value = 'ready'
  } catch (error) {
    if (signal.aborted) return
    loadError.value = errorMessage(error)
    state.value = 'error'
  }
}

function setMode(next: 'list' | 'map') {
  void router.replace({ query: next === 'map' ? { view: 'map' } : {} })
}

function visitSummary(summary: PlaceSummary): string {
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

watch([sort, category], () => {
  selectedIndex.value = 0
  rail.value?.scrollTo({ left: 0 })
  renderPins()
})

void load()
onBeforeUnmount(() => {
  controller?.abort()
  closeMap()
})
</script>

<template>
  <h1 class="sr-only">Places</h1>

  <!-- ============================================================ list -->
  <template v-if="mode === 'list'">
    <header class="places-head">
      <div class="places-head-row">
        <p class="places-count tnum">
          장소 <strong>{{ places.length }}</strong>곳
          <span class="muted">· 기록 {{ visitTotal }}개</span>
        </p>
        <label class="sort-select">
          <span class="sr-only">정렬</span>
          <select v-model="sort">
            <option v-for="option in PLACE_SORTS" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
          <ChevronDown :size="14" aria-hidden="true" />
        </label>
      </div>
      <div v-if="categories.length > 1" class="chip-row" role="group" aria-label="장소 분류">
        <button type="button" class="chip" :aria-pressed="category === null" @click="category = null">
          전체 <span class="chip-count tnum">{{ places.length }}</span>
        </button>
        <button v-for="item in categories" :key="item.label" type="button" class="chip"
          :aria-pressed="category === item.label" @click="category = item.label">
          {{ item.label }} <span class="chip-count tnum">{{ item.count }}</span>
        </button>
      </div>
    </header>

    <StateMessage v-if="state === 'loading'" kind="loading" title="장소를 불러오는 중이에요" />
    <StateMessage v-else-if="state === 'error'" kind="error" title="장소를 불러오지 못했어요" :description="loadError" @retry="load" />
    <StateMessage v-else-if="places.length === 0 && unplaced.length === 0" kind="empty"
      title="아직 다녀온 곳이 없어요" description="사진을 올려 기록을 남기면 장소가 모여요." />

    <template v-else>
      <section v-for="group in regions" :key="group.region" class="region">
        <header class="group-header">
          <h2>{{ group.region }} <span class="region-count tnum">{{ group.places.length }}곳</span></h2>
        </header>
      <ul class="place-list">
        <li v-for="summary in group.places" :key="summary.place.id">
          <RouterLink :to="`/places/${summary.place.id}`" class="place-card press">
            <div class="place-photos" :data-count="Math.max(summary.photos.length, 1)">
              <img v-for="photo in summary.photos" :key="photo.id" :src="thumbnailSrc(photo.thumbnailUrl)" alt="" loading="lazy" decoding="async" />
              <span v-if="summary.photos.length === 0" class="place-photos-empty">사진 없음</span>
            </div>
            <div class="place-body">
              <div class="place-title-row">
                <h3 class="place-name">{{ summary.place.name }}</h3>
                <StarScore v-if="summary.rating !== null" :value="summary.rating.toFixed(1)" :size="16" class="place-rating" />
              </div>
              <p class="place-meta tnum">
                <span class="place-category">{{ categoryText(summary) }}</span>
                <span aria-hidden="true">·</span>
                {{ visitSummary(summary) }}
                <span v-if="!summary.hasCoordinates" class="place-tag"><MapPinOff :size="12" aria-hidden="true" /> 지도에 없음</span>
              </p>
              <p v-if="summary.latestNote" class="place-note">“{{ summary.latestNote }}”</p>
            </div>
          </RouterLink>
        </li>
      </ul>
      </section>

      <section v-if="unplaced.length && category === null" class="unplaced" aria-labelledby="unplaced-title">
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

    <button v-if="state === 'ready' && mapped.length" type="button" class="mode-pill" @click="setMode('map')">
      <MapIcon :size="18" aria-hidden="true" /> 지도
    </button>
  </template>

  <!-- ============================================================ map -->
  <div v-else class="places-map">
    <div ref="mapContainer" class="places-map-canvas" role="application" aria-label="장소 지도"></div>

    <div class="places-map-top">
      <div class="chip-row" role="group" aria-label="장소 분류">
        <button type="button" class="chip chip-float" :aria-pressed="category === null" @click="category = null">전체</button>
        <button v-for="item in categories" :key="item.label" type="button" class="chip chip-float"
          :aria-pressed="category === item.label" @click="category = item.label">{{ item.label }} {{ item.count }}</button>
      </div>
      <p v-if="state === 'loading'" class="map-toast" role="status">장소를 불러오는 중이에요…</p>
      <p v-else-if="state === 'error'" class="map-toast" role="alert">
        장소를 불러오지 못했어요. <button type="button" class="link-button" @click="load">다시 시도</button>
      </p>
      <p v-else-if="offMapCount > 0" class="map-toast">좌표가 없는 {{ offMapCount }}곳은 목록에서 볼 수 있어요</p>
    </div>

    <button type="button" class="map-fab" aria-label="모든 장소가 보이게 지도 맞추기" @click="fitAll">
      <LocateFixed :size="22" aria-hidden="true" />
    </button>

    <div v-if="mapped.length" ref="rail" class="place-rail" aria-label="지도의 장소" @scroll.passive="onRailScroll">
      <RouterLink v-for="(summary, index) in mapped" :key="summary.place.id" :to="`/places/${summary.place.id}`"
        class="rail-card" :class="{ 'is-selected': index === selectedIndex }">
        <span class="rail-photo"><PhotoThumb :url="summary.photos[0]?.thumbnailUrl ?? null" alt="" size="md" /></span>
        <span class="rail-body">
          <span class="rail-name">{{ summary.place.name }}</span>
          <span class="rail-meta tnum">{{ visitSummary(summary) }}</span>
          <StarScore v-if="summary.rating !== null" :value="summary.rating.toFixed(1)" />
        </span>
      </RouterLink>
    </div>

    <button type="button" class="mode-pill is-map" @click="setMode('list')">
      <List :size="18" aria-hidden="true" /> 목록
    </button>
  </div>
</template>

<style scoped>
/* ---------- list ---------- */
.places-head { display: grid; gap: 10px; margin: 4px 0 4px; }
.places-head-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.sort-select { position: relative; display: inline-flex; align-items: center; gap: 2px; color: var(--text-2); font-size: 13px; font-weight: 600; }
.sort-select select { min-height: 32px; padding: 0 18px 0 6px; border: 0; background: none; box-shadow: none; color: inherit; font: inherit; appearance: none; cursor: pointer; }
.sort-select svg { position: absolute; right: 0; pointer-events: none; }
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
