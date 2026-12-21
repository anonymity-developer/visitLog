<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { apiRequest } from '../api/client'
import { getUploadBatch } from '../api/uploads'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { formatLocalDate } from '../composables/useDateFilter'
import { useRecentBatches } from '../composables/useRecentBatches'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { UploadBatch } from '../types/api'

interface RecentVisit {
  id: number
  localDate: string
  localTime: string | null
  placeName: string | null
  note: string | null
  coverThumbnailUrl: string | null
}

const visits = ref<RecentVisit[]>([])
const weather = useVisitWeather(() => visits.value.map(({ id }) => id))
const status = ref<'loading' | 'ready' | 'error'>('loading')
const pending = ref<UploadBatch>()
const track = ref<HTMLElement>()
const atStart = ref(true)
const atEnd = ref(true)
const { batches } = useRecentBatches()
const controller = new AbortController()
let poll: number | undefined
let observer: ResizeObserver

async function loadVisits() {
  status.value = 'loading'
  try {
    visits.value = await apiRequest<RecentVisit[]>('GET', '/visits/recent', {
      signal: controller.signal,
    })
    status.value = 'ready'
  } catch {
    if (!controller.signal.aborted) status.value = 'error'
  }
}

async function loadPending() {
  const results = await Promise.allSettled(
    batches.value.map(({ batchId }) => getUploadBatch(batchId, controller.signal)),
  )
  if (controller.signal.aborted) return
  const available = results.flatMap((result) => result.status === 'fulfilled' ? [result.value] : [])
  pending.value = available.find((batch) => ['QUEUED', 'RUNNING', 'RETRY_WAIT'].includes(batch.status))
    ?? available.find((batch) => batch.status === 'FAILED' || batch.openDraftCount > 0)
  if (available.some((batch) => ['QUEUED', 'RUNNING', 'RETRY_WAIT'].includes(batch.status))) {
    poll = window.setTimeout(loadPending, 3000)
  }
}

function updateControls() {
  const el = track.value
  if (!el) return
  atStart.value = el.scrollLeft < 2
  atEnd.value = el.scrollLeft >= el.scrollWidth - el.clientWidth - 2
}

function move(direction: number) {
  const el = track.value
  if (!el) return
  const first = el.children.item(0) as HTMLElement | null
  const second = el.children.item(1) as HTMLElement | null
  if (!first || !second) return
  const step = second.offsetLeft - first.offsetLeft
  const behavior = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth'
  el.scrollTo({ left: (Math.round(el.scrollLeft / step) + direction) * step, behavior })
}

onMounted(() => {
  observer = new ResizeObserver(updateControls)
  if (track.value) observer.observe(track.value)
  void loadVisits()
  void loadPending()
})
onBeforeUnmount(() => {
  controller.abort()
  window.clearTimeout(poll)
  observer?.disconnect()
})
</script>

<template>
  <section class="journal-intro" aria-labelledby="journal-title">
    <div>
      <h1 id="journal-title">나의 방문 기록장</h1>
      <p>사진으로 다시 꺼내 보는 그날의 장소와 순간.</p>
    </div>
    <RouterLink to="/upload" class="button button-primary">사진 올리기 <span aria-hidden="true">↗</span></RouterLink>
  </section>

  <RouterLink v-if="pending" :to="`/uploads/${pending.batchId}`" class="journal-pending">
    <span>
      <strong v-if="pending.status === 'FAILED'">다시 확인할 사진이 있어요</strong>
      <strong v-else-if="pending.status === 'READY'">확인할 방문 초안이 있어요</strong>
      <strong v-else>사진을 분석하고 있어요</strong>
      <small v-if="pending.status === 'READY'">미확정 초안 {{ pending.openDraftCount }}개</small>
      <small v-else-if="pending.status !== 'FAILED'">{{ pending.processedPhotoCount }} / {{ pending.photoCount }}장</small>
    </span>
    <span aria-hidden="true">→</span>
  </RouterLink>

  <section aria-labelledby="recent-visit-title">
    <header class="journal-section-head">
      <h2 id="recent-visit-title">최근 기록</h2>
      <div v-if="visits.length > 1" class="journal-controls">
        <button type="button" class="button" aria-label="이전 기록" :disabled="atStart" @click="move(-1)">←</button>
        <button type="button" class="button" aria-label="다음 기록" :disabled="atEnd" @click="move(1)">→</button>
      </div>
    </header>

    <StateMessage v-if="status === 'loading'" kind="loading" title="최근 기록을 불러오는 중이에요" />
    <StateMessage v-else-if="status === 'error'" kind="error" title="최근 기록을 불러오지 못했어요" @retry="loadVisits" />
    <div v-else-if="!visits.length" class="journal-empty">
      <span aria-hidden="true">✦</span>
      <h3>첫 페이지를 채워 보세요</h3>
      <p>사진을 올리고 방문을 확정하면 여기에 날짜순으로 모여요.</p>
      <RouterLink to="/upload" class="button">첫 사진 올리기</RouterLink>
    </div>

    <div
      v-show="visits.length"
      ref="track"
      class="journal-track"
      aria-label="최근 방문 캐러셀"
      role="region"
      :tabindex="visits.length > 1 ? 0 : undefined"
      @scroll.passive="updateControls"
      @keydown.left.self.prevent="move(-1)"
      @keydown.right.self.prevent="move(1)"
    >
      <RouterLink v-for="visit in visits" :key="visit.id" :to="`/visits/${visit.id}`" class="journal-card">
        <PhotoThumb :url="visit.coverThumbnailUrl" :alt="visit.placeName ? `${visit.placeName} 방문 사진` : '방문 사진'" size="lg" />
        <div class="journal-caption">
          <time :datetime="visit.localDate">{{ formatLocalDate(visit.localDate) }} <template v-if="visit.localTime">· {{ visit.localTime }}</template></time>
          <h3>{{ visit.placeName ?? '장소 미상' }}</h3>
          <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" />
          <p v-if="visit.note">{{ visit.note }}</p>
          <span class="journal-card-link" aria-hidden="true">↗</span>
        </div>
      </RouterLink>
    </div>

    <div class="journal-links">
      <RouterLink to="/timeline">전체 기록 보기 →</RouterLink>
      <RouterLink to="/timeline?unknown=1#unknown-visits">날짜 미상 기록</RouterLink>
    </div>
  </section>
</template>
