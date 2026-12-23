<script setup lang="ts">
import { MapPin } from 'lucide-vue-next'
import { ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import { importPlace, searchPlaces, type NearbyPlace, type PlaceCandidate } from '../api/places'
import { useToast } from '../composables/useToast'
import type { Place } from '../types/api'

/**
 * "이 근처 장소일까요?": places around the draft's photo location (server mode `suggest`). The user's own saved
 * places come first and are picked directly; a Kakao place is imported like a search result in the place picker.
 */
const props = defineProps<{ draftId: number; disabled?: boolean }>()
const emit = defineEmits<{ picked: [place: Place] }>()

const toast = useToast()
const items = ref<PlaceCandidate[]>([])
const mine = ref<NearbyPlace[]>([])
const saving = ref<string | null>(null)

watch(() => props.draftId, async (draftId, _, onCleanup) => {
  items.value = []
  mine.value = []
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const result = await searchPlaces({ mode: 'suggest', draftId }, controller.signal)
    if (controller.signal.aborted) return
    mine.value = result.mine ?? []
    items.value = result.items.filter((item) => item.providerPlaceId)
  } catch {
    // Suggestions only save a step; the place picker still works.
  }
}, { immediate: true })

/** Last segment of Kakao's category path, e.g. "음식점 > 한식 > 육류,고기" → "육류,고기". */
const shortCategory = (category: string | null) => category?.split('>').pop()?.trim() ?? ''

function pickMine(nearby: NearbyPlace) {
  emit('picked', nearby.place)
  toast.show(`'${nearby.place.name}'으로 지정했어요.`)
}

async function pick(item: PlaceCandidate) {
  if (!item.providerPlaceId || saving.value) return
  saving.value = item.providerPlaceId
  try {
    const place = await importPlace({
      providerPlaceId: item.providerPlaceId,
      mode: 'suggest',
      draftId: props.draftId,
      name: item.name,
      latitude: item.latitude,
      longitude: item.longitude,
      address: item.address,
    })
    emit('picked', place)
    toast.show(`'${place.name}'으로 지정했어요.`)
  } catch (error) {
    toast.show(errorMessage(error), 'error')
  } finally {
    saving.value = null
  }
}
</script>

<template>
  <div v-if="items.length || mine.length" class="nearby" role="group" aria-label="촬영 위치 근처 장소">
    <p class="nearby-title"><MapPin :size="14" aria-hidden="true" /> 이 근처 장소일까요?</p>
    <div class="nearby-list">
      <button v-for="nearby in mine" :key="`mine-${nearby.place.id}`" type="button" class="nearby-item is-mine press"
        :disabled="disabled || saving !== null" @click="pickMine(nearby)">
        <span class="nearby-name">{{ nearby.place.name }}</span>
        <span class="nearby-meta"><span class="nearby-badge">내 장소</span> · <span class="tnum">{{ nearby.distanceMeters }}m</span></span>
      </button>
      <button v-for="item in items" :key="item.providerPlaceId ?? item.name" type="button" class="nearby-item press"
        :disabled="disabled || saving !== null" @click="pick(item)">
        <span class="nearby-name">{{ item.name }}</span>
        <span class="nearby-meta">
          <template v-if="shortCategory(item.category)">{{ shortCategory(item.category) }} · </template>
          <span class="tnum">{{ item.distanceMeters ?? '?' }}m</span>
        </span>
      </button>
    </div>
  </div>
</template>

<style scoped>
.nearby { margin-bottom: 10px; }
.nearby-title { display: flex; align-items: center; gap: 4px; margin: 0 0 8px; color: var(--primary); font-size: 13px; font-weight: 700; }
.nearby-list { display: flex; gap: 8px; overflow-x: auto; padding-bottom: 2px; }
.nearby-item { display: grid; flex: none; gap: 2px; max-width: 200px; padding: 10px 14px; border: 1px solid var(--primary-soft-press); border-radius: 14px; background: var(--primary-soft); color: var(--text); font: inherit; text-align: left; cursor: pointer; }
.nearby-item:disabled { opacity: 0.6; cursor: default; }
.nearby-name { overflow: hidden; font-size: 14px; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
.nearby-item.is-mine { border-color: var(--primary); background: var(--card); }
.nearby-badge { color: var(--primary); font-weight: 700; }
.nearby-meta { overflow: hidden; color: var(--text-3); font-size: 12px; text-overflow: ellipsis; white-space: nowrap; }
</style>
