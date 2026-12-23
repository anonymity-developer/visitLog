<script setup lang="ts">
import { ChevronRight } from 'lucide-vue-next'
import { RouterLink, type RouteLocationRaw } from 'vue-router'
import PhotoThumb from './PhotoThumb.vue'
import StarScore from './ui/StarScore.vue'

/** One visit (or one place of a day) in a cell list: thumbnail, place, when, one line of the note, rating. */
defineProps<{
  to: RouteLocationRaw
  cover: string | null
  /** Place name; null shows 장소 미정. */
  title: string | null
  sub: string
  note?: string | null
  rating?: number | null
}>()

function score(value: number) {
  return Number.isInteger(value) ? String(value) : value.toFixed(1)
}
</script>

<template>
  <RouterLink :to="to" class="cell">
    <span class="cell-thumb"><PhotoThumb :url="cover" alt="" size="sm" /></span>
    <span class="cell-main">
      <span class="cell-title" :class="{ 'is-unknown': !title }">{{ title ?? '장소 미정' }}</span>
      <span class="cell-sub tnum">{{ sub }}</span>
      <span v-if="note" class="visit-row-note">{{ note }}</span>
    </span>
    <StarScore v-if="rating != null" :value="score(rating)" class="visit-row-rating" />
    <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
  </RouterLink>
</template>

<style scoped>
.is-unknown { color: var(--text-3); }
.visit-row-note { display: block; overflow: hidden; color: var(--text-2); font-size: 13px; text-overflow: ellipsis; white-space: nowrap; }
.visit-row-rating { flex: none; }
</style>
