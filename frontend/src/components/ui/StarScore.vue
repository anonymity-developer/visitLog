<script setup lang="ts">
import { Star } from 'lucide-vue-next'

defineProps<{ value: number | string; size?: number }>()
</script>

<template>
  <span class="star-score">
    <Star class="star" :size="size ?? 14" fill="currentColor" stroke-width="0" aria-hidden="true" />
    <span class="tnum">{{ value }}</span>
  </span>
</template>

<style scoped>
.star-score { display: inline-flex; align-items: center; gap: 3px; font-weight: 600; }
</style>
