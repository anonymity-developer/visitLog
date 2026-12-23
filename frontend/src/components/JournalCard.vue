<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink, type RouteLocationRaw } from 'vue-router'
import { moodFor, type Journal } from '../api/journals'

/**
 * A day's journal on its mood's tint, the same card in the Days feed and on the day page.
 * With `to` the whole card is a link and the body is cut to two lines; without it the full body shows.
 * The mood shows only as its emoji (its name is for screen readers).
 */
const props = defineProps<{ journal: Journal; to?: RouteLocationRaw }>()
const mood = computed(() => moodFor(props.journal.mood) ?? null)
</script>

<template>
  <component :is="to ? RouterLink : 'article'" :to="to" class="mood-journal" :class="{ press: to, 'is-link': to }"
    :style="mood ? { background: mood.tint } : undefined">
    <span class="mood-journal-mood" aria-hidden="true">{{ mood?.icon ?? '📔' }}</span>
    <span class="mood-journal-main">
      <span class="sr-only">일기<template v-if="mood">, 감정 {{ mood.label }}</template></span>
      <span class="mood-journal-title">{{ journal.title || '제목 없는 일기' }}</span>
      <span v-if="journal.body" class="mood-journal-body" :class="{ 'is-clamped': to }">{{ journal.body }}</span>
    </span>
  </component>
</template>

<style scoped>
.mood-journal {
  display: flex; gap: 12px; padding: 14px 16px; border-radius: var(--r-card);
  background: #f4efe6; color: var(--text); text-decoration: none;
}
.mood-journal-mood { flex: none; font-size: 26px; line-height: 1.2; }
.mood-journal-main { display: grid; flex: 1; align-content: center; gap: 2px; min-width: 0; }
.mood-journal-title { font-size: 16px; font-weight: 700; }
.mood-journal-body { color: var(--text-2); font-size: 14px; line-height: 1.55; white-space: pre-line; }
.mood-journal-body.is-clamped {
  display: -webkit-box; overflow: hidden; white-space: normal; -webkit-line-clamp: 2; -webkit-box-orient: vertical;
}
</style>
