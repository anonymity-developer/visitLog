<script setup lang="ts">
import { ChevronRight, MapPin, Users } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { listVisitPage, type VisitOrder } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import FeedFooter from '../components/FeedFooter.vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import StarScore from '../components/ui/StarScore.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatDayHeading, formatKoreanTime, useDateFilter } from '../composables/useDateFilter'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Visit } from '../types/api'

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

function showDayOnMap(date: string) {
  filter.setDay(date)
  void router.push('/map')
}
</script>

<template>
  <section class="page-head">
    <h1>타임라인</h1>
  </section>

  <DateFilterBar v-if="!unknownOnly" link-to="/map" />
  <div v-else id="unknown-visits" class="unknown-banner">
    <span>
      <strong>날짜 미상 방문만 보는 중</strong>
      <small>방문을 열어 날짜를 넣으면 캘린더와 지도에도 보여요</small>
    </span>
    <RouterLink to="/timeline" class="button button-small button-tonal">전체 보기</RouterLink>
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
    <RouterLink to="/upload" class="button button-primary">사진 올리기</RouterLink>
  </StateMessage>

  <ol v-else class="days">
    <li
      v-for="group in groups"
      :key="group.date ?? 'undated'"
      :id="!unknownOnly && group.date === null ? 'unknown-visits' : undefined"
      class="day"
    >
      <header class="day-header">
        <h2 class="tnum">{{ formatDayHeading(group.date) }}</h2>
        <button v-if="group.date" type="button" class="link-button day-map" @click="showDayOnMap(group.date)">
          <MapPin :size="14" aria-hidden="true" /> 지도
        </button>
      </header>
      <p v-if="group.date === null" class="hint">날짜를 모르는 방문이에요. 방문을 열어 날짜를 넣을 수 있어요.</p>

      <ul class="cell-list">
        <li v-for="visit in group.items" :key="visit.id">
          <RouterLink :to="`/visits/${visit.id}`" class="cell">
            <span class="cell-thumb">
              <PhotoThumb v-if="visit.photos[0]" :url="visit.photos[0].thumbnailUrl" alt="" size="sm" />
              <span v-else class="cell-icon"><MapPin :size="20" aria-hidden="true" /></span>
            </span>
            <span class="cell-main">
              <span class="cell-title" :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</span>
              <span class="cell-sub tnum">
                {{ formatKoreanTime(visit.localTime) }} · 사진 {{ visit.photos.length }}장
                <template v-if="visit.place && visit.place.latitude === null"> · 좌표 없음</template>
              </span>
              <span v-if="visit.companion || weather[visit.id]" class="cell-extra">
                <span v-if="visit.companion"><Users :size="12" aria-hidden="true" /> {{ visit.companion }}</span>
                <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" />
              </span>
            </span>
            <span class="cell-side">
              <StarScore v-if="visit.rating" :value="visit.rating" />
            </span>
            <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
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
.timeline-options { display: flex; justify-content: flex-end; margin: -4px 0 4px; }
.unknown-banner { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; padding: 14px 16px; border-radius: var(--r-card); background: var(--card); }
.unknown-banner strong { display: block; font-size: 15px; }
.unknown-banner small { color: var(--text-3); font-size: 13px; }

.days { margin: 0; padding: 0; list-style: none; }
.day { margin-top: 4px; }
.day-header { position: sticky; top: calc(var(--appbar-h) + env(safe-area-inset-top, 0px)); z-index: 3; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 18px 2px 10px; background: var(--bg); }
.day-header h2 { margin: 0; font-size: 17px; font-weight: 700; }
.day-map { display: inline-flex; align-items: center; gap: 4px; padding: 4px 0; color: var(--text-3); font-size: 13px; }

.cell-extra { display: flex; flex-wrap: wrap; gap: 2px 10px; color: var(--text-3); font-size: 12px; }
.cell-extra :deep(.weather-summary) { font-size: 12px; color: var(--text-3); }
.is-unknown { color: var(--text-3); font-style: normal; }
</style>
