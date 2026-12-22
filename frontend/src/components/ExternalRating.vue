<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { apiRequest } from '../api/client'
import type { Place } from '../types/api'

const props = defineProps<{ place: Place }>()
const enabled = ref(false)
const status = ref<'idle' | 'loading' | 'unknown' | 'error'>('idle')
const rating = ref<{ rating: number; count: number; sourceUrl: string }>()
let controller: AbortController

watch(() => props.place.id, async () => {
  controller?.abort()
  controller = new AbortController()
  const { signal } = controller
  enabled.value = false
  rating.value = undefined
  status.value = 'idle'
  if (props.place.latitude == null || props.place.longitude == null) return
  try {
    const config = await apiRequest<{ googleMaps: boolean }>('GET', '/places/external-ratings/capabilities', { signal })
    if (!signal.aborted) enabled.value = config.googleMaps
  } catch {
    if (!signal.aborted) enabled.value = false
  }
}, { immediate: true })

async function lookup() {
  const { signal } = controller
  if (status.value === 'loading') return
  status.value = 'loading'
  try {
    const result = await apiRequest<typeof rating.value>('GET', `/places/${props.place.id}/external-rating`, { signal })
    if (signal.aborted) return
    rating.value = result
    status.value = result ? 'idle' : 'unknown'
  } catch {
    if (!signal.aborted) status.value = 'error'
  }
}

onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <div v-if="enabled" class="external-rating">
    <div v-if="rating">
      <strong>외부 장소 평점 ★ {{ rating.rating }} / 5</strong>
      · 평가 {{ rating.count.toLocaleString('ko-KR') }}개
      · <a :href="rating.sourceUrl" class="rating-attribution" translate="no" target="_blank" rel="noopener noreferrer">Google Maps</a>
    </div>
    <template v-else>
      <button v-if="status !== 'unknown'" type="button" class="button button-small" :disabled="status === 'loading'" @click="lookup">
        {{ status === 'loading' ? '평점 조회 중…' : '외부 장소 평점 조회' }}
      </button>
      <p v-if="status === 'unknown'" class="small muted" role="status">이 장소의 확인된 외부 평점이 없어요.</p>
      <p v-else-if="status === 'error'" class="small muted" role="status">외부 평점을 불러오지 못했어요. 다시 조회할 수 있어요.</p>
    </template>
  </div>
</template>

<style scoped>
.external-rating {
  margin-block: 0.75rem;
  border-inline-start: 0; padding: 12px 14px; border-radius: 14px; background: var(--fill);
  padding-inline-start: 0.65rem;
}
.rating-attribution {
  color: #5e5e5e;
  font: 400 0.875rem Roboto, sans-serif;
  white-space: nowrap;
}
</style>
