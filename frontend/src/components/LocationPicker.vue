<script setup lang="ts">
import * as L from 'leaflet'
import 'leaflet/dist/leaflet.css'
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createTileLayer, DEFAULT_CENTER, DEFAULT_ZOOM } from './leaflet'

const props = defineProps<{
  latitude: number | null
  longitude: number | null
  preview?: { latitude: number; longitude: number } | null
}>()

const emit = defineEmits<{ change: [latitude: number | null, longitude: number | null] }>()

const container = ref<HTMLDivElement | null>(null)
let map: L.Map | null = null
let marker: L.CircleMarker | null = null
let previewMarker: L.CircleMarker | null = null

function syncMarker() {
  if (!map) return
  if (props.latitude === null || props.longitude === null) {
    marker?.remove()
    marker = null
    return
  }
  const position = L.latLng(props.latitude, props.longitude)
  if (marker) marker.setLatLng(position)
  else marker = L.circleMarker(position, { radius: 9, color: '#1f5a3a', weight: 3, fillColor: '#3f8d5d', fillOpacity: 0.85 }).addTo(map)
}

function showPreview() {
  if (!map) return
  previewMarker?.remove()
  previewMarker = null
  if (!props.preview) return
  const position = L.latLng(props.preview.latitude, props.preview.longitude)
  previewMarker = L.circleMarker(position, { radius: 10, color: '#634098', dashArray: '3 3', fill: false,
    interactive: false }).addTo(map)
  map.setView(position, 15)
}

onMounted(async () => {
  if (!container.value) return
  map = L.map(container.value, { center: DEFAULT_CENTER, zoom: DEFAULT_ZOOM })
  createTileLayer().addTo(map)
  map.on('click', (event: L.LeafletMouseEvent) => {
    const { lat, lng } = event.latlng.wrap()
    emit('change', Number(lat.toFixed(6)), Number(lng.toFixed(6)))
  })
  syncMarker()
  if (props.latitude !== null && props.longitude !== null) map.setView([props.latitude, props.longitude], 15)
  showPreview()
  await nextTick()
  map.invalidateSize()
})

watch(() => [props.latitude, props.longitude], syncMarker)
watch(() => props.preview, showPreview)

onBeforeUnmount(() => {
  map?.remove()
  map = null
  marker = null
  previewMarker = null
})
</script>

<template>
  <div class="location-picker">
    <div ref="container" class="mini-map" role="application" aria-label="지도에서 위치를 눌러 좌표 지정"></div>
    <p class="small muted">
      <template v-if="latitude !== null && longitude !== null">
        좌표 {{ latitude.toFixed(5) }}, {{ longitude.toFixed(5) }}
        <button type="button" class="link-button" @click="emit('change', null, null)">좌표 지우기</button>
      </template>
      <template v-else>지도를 눌러 위치를 고르세요. 좌표 없이 만들면 지도에는 표시되지 않아요.</template>
    </p>
  </div>
</template>
