<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import PhotoThumb from './PhotoThumb.vue'
import { formatLocalTime } from '../composables/useDateFilter'
import type { Photo, Visit } from '../types/api'

const props = defineProps<{ visits: Visit[] }>()
const entries = computed(() => props.visits.flatMap((visit) => {
  const caption = {
    visitId: visit.id,
    name: visit.place?.name ?? '장소 미정',
    time: formatLocalTime(visit.localTime),
  }
  const photos: (Photo | null)[] = visit.photos.length ? visit.photos : [null]
  return photos.map((photo) => ({ ...caption, photo }))
}))
const track = ref<HTMLElement | null>(null)
const atStart = ref(true)
const atEnd = ref(true)

function updateControls() {
  const element = track.value
  if (!element) return
  atStart.value = element.scrollLeft < 2
  atEnd.value = element.scrollLeft + element.clientWidth >= element.scrollWidth - 2
}

function move(direction: -1 | 1) {
  const element = track.value
  const first = element?.children.item(0) as HTMLElement | null
  const second = element?.children.item(1) as HTMLElement | null
  if (!element || !first || !second) return
  const step = second.offsetLeft - first.offsetLeft
  const current = Math.round(element.scrollLeft / step)
  const behavior = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth'
  element.scrollTo({ left: (current + direction) * step, behavior })
}

watch([track, entries], ([element], _, onCleanup) => {
  if (!element) return
  updateControls()
  const observer = new ResizeObserver(updateControls)
  observer.observe(element)
  onCleanup(() => observer.disconnect())
}, { flush: 'post' })
</script>

<template>
  <section class="panel day-photos" aria-labelledby="day-photos-heading">
    <div class="day-photos-head">
      <h2 id="day-photos-heading" class="panel-title">이날 방문 사진</h2>
      <div v-if="entries.length > 1" class="day-photo-controls">
        <button type="button" class="button button-small" aria-label="이전 사진"
          :disabled="atStart" @click="move(-1)">←</button>
        <button type="button" class="button button-small" aria-label="다음 사진"
          :disabled="atEnd" @click="move(1)">→</button>
      </div>
    </div>
    <p v-if="!entries.length" class="small muted">아직 확정한 방문이 없어요.</p>
    <div v-else ref="track" class="day-photo-track" role="region" aria-label="방문 사진 캐러셀"
      :tabindex="entries.length > 1 ? 0 : undefined" @scroll.passive="updateControls"
      @keydown.left.self.prevent="move(-1)" @keydown.right.self.prevent="move(1)">
      <RouterLink v-for="entry in entries" :key="`${entry.visitId}:${entry.photo?.id ?? 'cover'}`"
        :to="{ name: 'visit', params: { visitId: entry.visitId } }" class="day-photo-item">
        <PhotoThumb :url="entry.photo?.thumbnailUrl ?? null"
          :alt="entry.photo?.fileName ?? `${entry.name} 방문`" size="lg" />
        <strong>{{ entry.name }}</strong>
        <span>{{ entry.time }}</span>
      </RouterLink>
    </div>
  </section>
</template>

<style scoped>
.day-photos {
  min-width: 0;
}

.day-photos-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: .55rem;
  margin-bottom: .65rem;
}

.day-photos-head h2 {
  margin: 0;
}

.day-photo-controls {
  display: flex;
  gap: .3rem;
}

.day-photo-controls button {
  min-inline-size: 2.5rem;
  min-block-size: 2.5rem;
  padding-inline: .35rem;
}

.day-photo-track {
  position: relative;
  display: grid;
  grid-auto-flow: column;
  grid-auto-columns: min(8rem, 74%);
  gap: .6rem;
  overflow-x: auto;
  padding: 3px 3px .45rem;
  scroll-snap-type: x mandatory;
  scroll-padding-inline: 3px;
  scrollbar-width: thin;
  scrollbar-color: var(--line-strong) transparent;
}

.day-photo-item {
  display: grid;
  align-content: start;
  min-width: 0;
  gap: .2rem;
  color: var(--ink);
  text-decoration: none;
  scroll-snap-align: start;
}

.day-photo-item strong,
.day-photo-item > span:last-child {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.day-photo-item > span:last-child {
  color: var(--muted);
  font-size: .8rem;
}

.day-photo-item:hover strong {
  text-decoration: underline;
}
</style>
