<script setup lang="ts">
import { computed } from 'vue'
import type { VisitWeather } from '../composables/useVisitWeather'

/** `compact`: icon, optional region and rounded temperatures only, for a one-line header. */
const props = defineProps<{ weather: VisitWeather; full?: boolean; compact?: boolean; region?: string | null }>()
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
  <span v-if="compact" class="weather-summary" :title="`${region ? region + ' ' : ''}${sky[1]} ${weather.lowC}° / ${weather.highC}°`">
    <template v-if="region">{{ region }}&nbsp;</template><span aria-hidden="true">{{ sky[0] }}</span><span class="sr-only">{{ sky[1] }}</span>
    {{ Math.round(weather.lowC) }}° / {{ Math.round(weather.highC) }}°
  </span>
  <span v-else class="weather-summary">
    <span aria-hidden="true">{{ sky[0] }}</span> {{ sky[1] }} · {{ weather.lowC }}° / {{ weather.highC }}°
    <template v-if="full">
      <span v-if="region"> · {{ region }} 일대</span> ·
      <span class="weather-source">Open-Meteo</span>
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
