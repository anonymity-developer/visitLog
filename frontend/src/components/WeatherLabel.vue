<script setup lang="ts">
import { computed } from 'vue'
import type { VisitWeather } from '../composables/useVisitWeather'

const props = defineProps<{ weather: VisitWeather; full?: boolean; region?: string | null }>()
const sky = computed(() => {
  const code = props.weather.code
  if (code === 0) return ['☀', '맑음']
  if (code <= 2) return ['⛅', '구름 조금']
  if (code === 3) return ['☁', '흐림']
  if (code <= 48) return ['🌫', '안개']
  if ((code >= 71 && code <= 77) || code === 85 || code === 86) return ['❄', '눈']
  if (code >= 95) return ['⛈', '뇌우']
  return ['🌧', '비']
})
</script>

<template>
  <span class="weather-summary">
    <span aria-hidden="true">{{ sky[0] }}</span> {{ sky[1] }} · {{ weather.lowC }}° / {{ weather.highC }}°
    <template v-if="weather.provisional"> · 예보 포함</template>
    <template v-if="full">
      <span v-if="region"> · {{ region }} 일대</span> ·
      <a href="https://open-meteo.com/" target="_blank" rel="noopener noreferrer">Open-Meteo</a>
    </template>
  </span>
</template>

<style scoped>
.weather-summary {
  display: inline-block;
  color: var(--muted);
  font-size: 0.875rem;
  line-height: 1.5;
}
</style>
