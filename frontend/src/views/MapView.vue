<script setup lang="ts">
import * as L from 'leaflet'
import 'leaflet/dist/leaflet.css'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { errorMessage } from '../api/client'
import { listMapPins, listVisits } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import { createTileLayer, DEFAULT_CENTER, DEFAULT_ZOOM } from '../components/leaflet'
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
let map: L.Map | null = null
let markerLayer: L.LayerGroup | null = null
let controller: AbortController | null = null

const selectedPin = computed(() => pins.value.find((pin) => pin.place.id === selectedPlaceId.value) ?? null)

function pinIcon(count: number, selected: boolean): L.DivIcon {
  // Only a number goes into the HTML; place names never do (they are user input).
  return L.divIcon({
    className: 'map-pin',
    html: `<span class="map-pin-body${selected ? ' is-selected' : ''}"><span class="map-pin-count">${Number(count)}</span></span>`,
    iconSize: [36, 44],
    iconAnchor: [18, 42],
  })
}

function renderMarkers(fit: boolean) {
  if (!map || !markerLayer) return
  markerLayer.clearLayers()
  const bounds: L.LatLngTuple[] = []
  for (const pin of pins.value) {
    const { latitude, longitude } = pin.place
    if (latitude === null || longitude === null) continue
    const marker = L.marker([latitude, longitude], {
      icon: pinIcon(pin.visitCount, pin.place.id === selectedPlaceId.value),
      title: `${pin.place.name} · 방문 ${pin.visitCount}번`,
      alt: pin.place.name,
      keyboard: true,
    })
    const tooltip = document.createElement('span')
    tooltip.textContent = pin.place.name // textContent: safe for user-entered names
    marker.bindTooltip(tooltip, { direction: 'top', offset: [0, -40] })
    marker.on('click', () => selectPin(pin.place.id, false))
    marker.addTo(markerLayer)
    bounds.push([latitude, longitude])
  }
  if (!fit) return
  if (bounds.length === 1) map.setView(bounds[0], 14)
  else if (bounds.length > 1) map.fitBounds(bounds, { padding: [40, 40], maxZoom: 15 })
  else map.setView(DEFAULT_CENTER, DEFAULT_ZOOM)
}

function selectPin(placeId: number, pan: boolean) {
  selectedPlaceId.value = placeId
  renderMarkers(false)
  const pin = selectedPin.value
  if (pan && map && pin && pin.place.latitude !== null && pin.place.longitude !== null) {
    map.setView([pin.place.latitude, pin.place.longitude], Math.max(map.getZoom(), 13))
  }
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

onMounted(() => {
  if (!container.value) return
  map = L.map(container.value, { center: DEFAULT_CENTER, zoom: DEFAULT_ZOOM })
  createTileLayer().addTo(map)
  markerLayer = L.layerGroup().addTo(map)
  watch(filter.query, load, { immediate: true, deep: true })
})

onBeforeUnmount(() => {
  controller?.abort()
  map?.remove()
  map = null
  markerLayer = null
})
</script>

<template>
  <section class="page-head">
    <h1>지도</h1>
    <p>확정한 방문을 장소별 핀으로 보여 드려요. 같은 장소의 다른 날 방문은 핀 하나에 모여요.</p>
  </section>

  <DateFilterBar link-to="/timeline" />

  <p v-if="state === 'ready' && offMapCount > 0" class="hint" role="note">
    이 기간 방문 {{ totalCount }}개 중 {{ offMapCount }}개는 장소가 정해지지 않았거나 좌표가 없어 지도에 없어요.
    <RouterLink to="/timeline">타임라인</RouterLink>에서 볼 수 있어요.
  </p>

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
        <ul class="pin-visits">
          <li v-for="visit in selectedPin.visits" :key="visit.id">
            <RouterLink :to="`/visits/${visit.id}`" class="pin-visit">
              <PhotoThumb :url="visit.coverThumbnailUrl" :alt="`${formatLocalDate(visit.localDate)} 방문 대표 사진`" size="sm" />
              <span>
                <strong>{{ formatLocalDate(visit.localDate) }}</strong>
                <span class="muted small">{{ formatLocalTime(visit.localTime) }}</span>
              </span>
            </RouterLink>
          </li>
        </ul>
      </template>
      <template v-else-if="state === 'ready' && pins.length > 0">
        <h2 class="map-panel-title">장소 {{ pins.length }}곳</h2>
        <p class="small muted">핀이나 아래 장소를 누르면 날짜별 방문이 열려요.</p>
        <ul class="pin-list">
          <li v-for="pin in pins" :key="pin.place.id">
            <button type="button" class="pin-list-item" @click="selectPin(pin.place.id, true)">
              <span>{{ pin.place.name }}</span>
              <span class="badge">{{ pin.visitCount }}</span>
            </button>
          </li>
        </ul>
      </template>
    </aside>
  </div>
</template>
