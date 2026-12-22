<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createMap, DEFAULT_CENTER, DEFAULT_ZOOM, type MapHandle } from './map'

const props = defineProps<{
  latitude: number | null
  longitude: number | null
  preview?: { latitude: number; longitude: number } | null
}>()

const emit = defineEmits<{ change: [latitude: number | null, longitude: number | null] }>()

const container = ref<HTMLDivElement | null>(null)
let map: MapHandle | null = null
let unmounted = false

function syncMarker() {
  if (!map) return
  map.setPoint(props.latitude === null || props.longitude === null
    ? null
    : { latitude: props.latitude, longitude: props.longitude })
}

function showPreview() {
  if (!map) return
  map.setRing(props.preview ?? null)
  if (props.preview) map.setView(props.preview, 15)
}

onMounted(async () => {
  if (!container.value) return
  const created = await createMap(container.value, { center: DEFAULT_CENTER, zoom: DEFAULT_ZOOM, cursor: 'crosshair' })
  if (unmounted) {
    created.destroy()
    return
  }
  map = created
  map.onClick(({ latitude, longitude }) => {
    emit('change', Number(latitude.toFixed(6)), Number(longitude.toFixed(6)))
  })
  syncMarker()
  if (props.latitude !== null && props.longitude !== null) {
    map.setView({ latitude: props.latitude, longitude: props.longitude }, 15)
  }
  showPreview()
  await nextTick()
  map?.relayout()
})

watch(() => [props.latitude, props.longitude], syncMarker)
watch(() => props.preview, showPreview)

onBeforeUnmount(() => {
  unmounted = true
  map?.destroy()
  map = null
})
</script>

<template>
  <div class="location-picker">
    <div ref="container" class="mini-map" data-vaul-no-drag role="application" aria-label="지도에서 위치를 눌러 좌표 지정"></div>
    <p class="small muted">
      <template v-if="latitude !== null && longitude !== null">
        좌표 {{ latitude.toFixed(5) }}, {{ longitude.toFixed(5) }}
        <button type="button" class="link-button" @click="emit('change', null, null)">좌표 지우기</button>
      </template>
      <template v-else>지도를 눌러 위치를 고르세요. 좌표 없이 만들면 지도에는 표시되지 않아요.</template>
    </p>
  </div>
</template>
