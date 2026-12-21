<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { errorMessage } from '../api/client'
import { listVisits } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
import type { Visit } from '../types/api'

const MAX_THUMBS = 4

const router = useRouter()
const filter = useDateFilter()
const visits = ref<Visit[]>([])
const state = ref<'loading' | 'ready' | 'error'>('loading')
const loadError = ref('')
let controller: AbortController | null = null

// The server already sorts by localDate (null last), localTime (null last), id. Grouping keeps that
// order, so visits without a date form the last group. They are only returned without a date filter.
const groups = computed(() => {
  const byDate = new Map<string | null, Visit[]>()
  for (const visit of visits.value) {
    const list = byDate.get(visit.localDate)
    if (list) list.push(visit)
    else byDate.set(visit.localDate, [visit])
  }
  return [...byDate.entries()].map(([date, items]) => ({ date, items }))
})

async function load() {
  if (!filter.isValid.value) return
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  state.value = 'loading'
  try {
    visits.value = await listVisits(filter.query.value, signal)
    state.value = 'ready'
  } catch (error) {
    if (signal.aborted) return
    loadError.value = errorMessage(error)
    state.value = 'error'
  }
}

watch(filter.query, load, { immediate: true, deep: true })
onBeforeUnmount(() => controller?.abort())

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
    <p>확정한 방문을 현지 방문 날짜별로 모아 보여 드려요.</p>
  </section>

  <DateFilterBar link-to="/map" />

  <StateMessage v-if="!filter.isValid.value" kind="empty" title="날짜 범위를 확인해 주세요" />
  <StateMessage v-else-if="state === 'loading'" kind="loading" title="방문을 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'error'" kind="error" title="방문을 불러오지 못했어요" :description="loadError" @retry="load" />
  <StateMessage
    v-else-if="groups.length === 0"
    kind="empty"
    :title="filter.from.value || filter.to.value ? '이 기간에 확정한 방문이 없어요' : '아직 확정한 방문이 없어요'"
    description="사진을 올리고 초안을 확정하면 여기에 날짜별로 보여요."
  >
    <RouterLink to="/" class="button">사진 올리기</RouterLink>
  </StateMessage>

  <ol v-else class="timeline">
    <li
      v-for="group in groups"
      :key="group.date ?? 'undated'"
      class="timeline-day"
      :class="{ 'timeline-undated': group.date === null }"
    >
      <header v-if="group.date === null" class="day-head">
        <h2>{{ formatLocalDate(null) }}</h2>
        <span class="muted small">방문 {{ group.items.length }}곳</span>
        <p class="muted small">날짜를 모르는 방문이에요. 방문을 열어 수정하면 날짜를 넣을 수 있어요.</p>
      </header>
      <header v-else class="day-head">
        <button type="button" class="day-title" :title="'이 날짜만 보기'" @click="focusDay(group.date)">
          <h2>{{ formatLocalDate(group.date) }}</h2>
        </button>
        <span class="muted small">방문 {{ group.items.length }}곳</span>
        <button type="button" class="link-button" @click="showDayOnMap(group.date)">이 날 지도 보기</button>
      </header>

      <ul class="visit-list">
        <li v-for="visit in group.items" :key="visit.id">
          <RouterLink :to="`/visits/${visit.id}`" class="visit-card">
            <div class="visit-card-body">
              <span class="visit-time">{{ formatLocalTime(visit.localTime) }}</span>
              <strong class="visit-place" :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</strong>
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
</template>
