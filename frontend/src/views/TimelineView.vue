<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { listVisitPage, type VisitOrder } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import FeedFooter from '../components/FeedFooter.vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Visit } from '../types/api'

const MAX_THUMBS = 4

const router = useRouter()
const route = useRoute()
const filter = useDateFilter()
const order = ref<VisitOrder>('newest')
const unknownOnly = computed(() => route.query.unknown === '1')
const invalidRange = computed(() => !unknownOnly.value && !filter.isValid.value)

watch(unknownOnly, (active) => {
  if (active) filter.setAll()
}, { immediate: true })

const { items: visits, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Visit>({
  key: (visit) => visit.id,
  load: (cursor, signal) => {
    if (invalidRange.value) return Promise.resolve({ items: [], nextCursor: null })
    return listVisitPage({
      ...(unknownOnly.value ? {} : filter.query.value),
      order: order.value,
      dates: unknownOnly.value ? 'unknown' : 'all',
      limit: 20,
      cursor,
    }, signal)
  },
})
const weather = useVisitWeather(() => visits.value.map(({ id }) => id), { appendOnly: true })

const groups = computed(() => {
  const byDate = new Map<string | null, Visit[]>()
  for (const visit of visits.value) {
    const list = byDate.get(visit.localDate)
    if (list) list.push(visit)
    else byDate.set(visit.localDate, [visit])
  }
  return Array.from(byDate, ([date, items]) => ({ date, items }))
})

watch([order, unknownOnly, filter.from, filter.to], () => void reset(), { immediate: true })
watch([unknownOnly, () => route.hash, initialLoading], ([unknown, hash, loading]) => {
  if (unknown && hash === '#unknown-visits' && !loading) {
    document.getElementById('unknown-visits')?.scrollIntoView({ block: 'start' })
  }
}, { flush: 'post' })

function focusDay(date: string) {
  filter.setDay(date)
}

function showDayOnMap(date: string) {
  filter.setDay(date)
  void router.push('/map')
}
</script>

<template>
  <section class="page-head">
    <h1>타임라인</h1>
    <p>사진으로 남긴 방문을 날짜별로 모았어요.</p>
  </section>

  <DateFilterBar v-if="!unknownOnly" link-to="/map" />
  <div id="unknown-visits" v-if="unknownOnly" class="timeline-options">
    <strong>날짜 미상 방문만 보기</strong>
    <RouterLink to="/timeline" class="button button-small">전체 방문 보기</RouterLink>
  </div>
  <div class="timeline-options">
    <ListOrderToggle v-model="order" aria-label="방문 정렬" />
  </div>

  <StateMessage v-if="invalidRange" kind="empty" title="날짜 범위를 확인해 주세요" />
  <StateMessage v-else-if="initialLoading" kind="loading" title="방문을 불러오는 중이에요" />
  <StateMessage v-else-if="error && !visits.length" kind="error" title="방문을 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage
    v-else-if="groups.length === 0"
    kind="empty"
    :title="unknownOnly ? '날짜 미상 방문이 없어요' : filter.from.value || filter.to.value ? '이 기간에 기록이 없어요' : '아직 기록이 없어요'"
    description="사진을 올려 방문을 확정해 보세요."
  >
    <RouterLink to="/upload" class="button">사진 올리기</RouterLink>
  </StateMessage>

  <ol v-else class="timeline">
    <li
      v-for="group in groups"
      :key="group.date ?? 'undated'"
      :id="!unknownOnly && group.date === null ? 'unknown-visits' : undefined"
      class="timeline-day"
      :class="{ 'timeline-undated': group.date === null }"
    >
      <header v-if="group.date === null" class="day-head">
        <h2>{{ formatLocalDate(null) }}</h2>
        <p class="muted small">날짜를 모르는 방문이에요. 방문을 열어 수정하면 날짜를 넣을 수 있어요.</p>
      </header>
      <header v-else class="day-head">
        <button type="button" class="day-title" :title="'이 날짜만 보기'" @click="focusDay(group.date)">
          <h2>{{ formatLocalDate(group.date) }}</h2>
        </button>
        <button type="button" class="link-button" @click="showDayOnMap(group.date)">이 날 지도 보기</button>
      </header>

      <ul class="visit-list">
        <li v-for="visit in group.items" :key="visit.id">
          <RouterLink :to="`/visits/${visit.id}`" class="visit-card">
            <div class="visit-card-body">
              <span class="visit-time">{{ formatLocalTime(visit.localTime) }}</span>
              <strong class="visit-place" :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</strong>
              <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" />
              <span v-if="visit.rating" class="muted small">내 별점 ★ {{ visit.rating }} / 5</span>
              <span v-if="visit.companion" class="muted small">함께: {{ visit.companion }}</span>
              <span v-if="visit.place && visit.place.latitude === null" class="muted small">좌표 없음 · 지도에 표시되지 않아요</span>
            </div>
            <div class="visit-thumbs">
              <PhotoThumb
                v-for="photo in visit.photos.slice(0, MAX_THUMBS)"
                :key="photo.id"
                :url="photo.thumbnailUrl"
                :alt="photo.fileName"
                size="sm"
              />
              <span v-if="visit.photos.length > MAX_THUMBS" class="more-count">+{{ visit.photos.length - MAX_THUMBS }}</span>
            </div>
          </RouterLink>
        </li>
      </ul>
    </li>
  </ol>
  <div v-if="hasMore" ref="sentinel">
    <FeedFooter :loading="loadingMore" :error="error" @load="loadMore" />
  </div>
</template>

<style scoped>
.timeline-options { display: flex; flex-wrap: wrap; gap: 0.75rem; align-items: center; margin-bottom: 1rem; }
</style>
