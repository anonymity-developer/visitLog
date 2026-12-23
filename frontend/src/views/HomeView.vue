<script setup lang="ts">
import { ChevronLeft, ChevronRight, ImagePlus, Loader2, MapPin, Search, Sparkles } from 'lucide-vue-next'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { apiRequest } from '../api/client'
import { listOpenUploads } from '../api/uploads'
import { listMapPins, listVisits } from '../api/visits'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import VisitCalendar from '../components/VisitCalendar.vue'
import StarScore from '../components/ui/StarScore.vue'
import { formatShortDate, toIsoDate } from '../composables/dateFormat'
import { useAutoRail } from '../composables/useAutoRail'
import type { MapPin as PlacePin, OpenUpload, Visit } from '../types/api'

interface RecentVisit {
  id: number
  localDate: string
  localTime: string | null
  placeName: string | null
  note: string | null
  coverThumbnailUrl: string | null
}

const router = useRouter()
const visits = ref<RecentVisit[]>([])
const pins = ref<PlacePin[]>([])
const status = ref<'loading' | 'ready' | 'error'>('loading')
const month = ref<Visit[] | null>(null)
const openUploads = ref<OpenUpload[]>([])
const ACTIVE = ['QUEUED', 'RUNNING', 'RETRY_WAIT']
// One card: analysis in progress first, then a failed upload, then drafts left to confirm.
const pending = computed(() => openUploads.value.find((batch) => ACTIVE.includes(batch.status))
  ?? openUploads.value.find((batch) => batch.status === 'FAILED')
  ?? openUploads.value[0])
const pendingDrafts = computed(() => openUploads.value.reduce((sum, batch) => sum + batch.openDraftCount, 0))
// Several uploads to finish: the upload tab lists them all.
const pendingLink = computed(() => pending.value && (pending.value.status !== 'READY' || openUploads.value.length === 1)
  ? `/uploads/${pending.value.batchId}`
  : '/upload')
const controller = new AbortController()
let poll: number | undefined

const now = new Date()
const monthLabel = `${now.getMonth() + 1}월`

const summary = computed(() => {
  if (!month.value) return null
  const places = new Set(month.value.map((visit) => visit.place?.id ?? `v${visit.id}`))
  const ratings = month.value.map((visit) => visit.rating).filter((rating): rating is number => typeof rating === 'number')
  return {
    visits: month.value.length,
    places: places.size,
    photos: month.value.reduce((sum, visit) => sum + visit.photos.length, 0),
    rating: ratings.length ? (ratings.reduce((a, b) => a + b, 0) / ratings.length).toFixed(1) : null,
  }
})

const photoVisits = computed(() => visits.value.filter((visit) => visit.coverThumbnailUrl))
/**
 * The places the user went back to most, from the map pins (places with coordinates only).
 * Ties go to the place visited most recently. A row opens that place's latest record,
 * whose page lists the other records at the same place.
 */
const frequentPlaces = computed(() => pins.value
  .map((pin) => {
    const latest = [...pin.visits].sort((a, b) => (b.localDate ?? '').localeCompare(a.localDate ?? '') || b.id - a.id)[0]
    const ratings = pin.visits.map((visit) => visit.rating).filter((rating): rating is number => typeof rating === 'number')
    return {
      id: pin.place.id,
      name: pin.place.name,
      count: pin.visitCount,
      latest,
      cover: pin.visits.find((visit) => visit.coverThumbnailUrl)?.coverThumbnailUrl ?? null,
      rating: ratings.length ? (ratings.reduce((a, b) => a + b, 0) / ratings.length).toFixed(1) : null,
    }
  })
  .filter((place) => place.latest)
  .sort((a, b) => b.count - a.count || (b.latest!.localDate ?? '').localeCompare(a.latest!.localDate ?? ''))
  .slice(0, 5))
const photoRail = ref<HTMLElement | null>(null)
const rail = useAutoRail(photoRail)
const isAnalyzing = computed(() => pending.value && ['QUEUED', 'RUNNING', 'RETRY_WAIT'].includes(pending.value.status))

/** A calendar day opens that day's page (its journal and visits), the same page Days links to. */
function openDay(date: string) {
  void router.push({ name: 'day', params: { localDate: date } })
}

async function loadVisits() {
  status.value = 'loading'
  try {
    const [recent, thisMonth, places] = await Promise.all([
      apiRequest<RecentVisit[]>('GET', '/visits/recent', { signal: controller.signal }),
      listVisits({ from: toIsoDate(new Date(now.getFullYear(), now.getMonth(), 1)), to: toIsoDate(new Date(now.getFullYear(), now.getMonth() + 1, 0)) }, controller.signal)
        .catch(() => null),
      listMapPins({}, controller.signal).catch(() => []),
    ])
    visits.value = recent
    month.value = thisMonth
    pins.value = places
    status.value = 'ready'
  } catch {
    if (!controller.signal.aborted) status.value = 'error'
  }
}

async function loadPending() {
  try {
    openUploads.value = await listOpenUploads(controller.signal)
  } catch {
    return
  }
  if (controller.signal.aborted) return
  if (openUploads.value.some((batch) => ACTIVE.includes(batch.status))) {
    poll = window.setTimeout(loadPending, 3000)
  }
}

onMounted(() => {
  void loadVisits()
  void loadPending()
})
onBeforeUnmount(() => {
  controller.abort()
  window.clearTimeout(poll)
})
</script>

<template>
  <!-- The tab bar names the screen, so the title is for screen readers only. -->
  <h1 class="sr-only">기록장</h1>

  <RouterLink to="/search" class="search-entry home-search press">
    <Search :size="18" aria-hidden="true" /> 장소, 음식, 메모, 일기로 찾기
  </RouterLink>

  <!-- Monthly summary -->
  <section aria-labelledby="summary-title">
  <header class="section-head is-first">
    <h2 id="summary-title">기록</h2>
  </header>
  <div class="card summary">
    <p class="summary-title">
      <template v-if="summary === null">{{ monthLabel }} 기록을 불러오고 있어요</template>
      <template v-else-if="summary.visits === 0">{{ monthLabel }}엔 아직 기록이 없어요</template>
      <template v-else>{{ monthLabel }}엔 <em class="tnum">{{ summary.places }}곳</em>을 다녀왔어요</template>
    </p>
    <dl class="summary-stats">
      <div><dt>기록</dt><dd class="tnum">{{ summary?.visits ?? '–' }}<small>개</small></dd></div>
      <div><dt>사진</dt><dd class="tnum">{{ summary?.photos ?? '–' }}<small>장</small></dd></div>
      <div>
        <dt>내 별점</dt>
        <dd><StarScore v-if="summary?.rating" :value="summary.rating" :size="16" /><span v-else class="muted">–</span></dd>
      </div>
    </dl>
  </div>
  </section>

  <!-- Upload in progress or drafts to finish -->
  <RouterLink v-if="pending" :to="pendingLink" class="pending press">
    <span class="pending-icon" :data-kind="pending.status === 'FAILED' ? 'error' : 'info'">
      <Loader2 v-if="isAnalyzing" class="spin" :size="20" aria-hidden="true" />
      <Sparkles v-else :size="20" aria-hidden="true" />
    </span>
    <span class="pending-text">
      <strong v-if="pending.status === 'FAILED'">다시 확인할 사진이 있어요</strong>
      <strong v-else-if="pending.status === 'READY' && pendingDrafts">확정할 기록 초안이 {{ pendingDrafts }}개 있어요</strong>
      <strong v-else-if="pending.status === 'READY'">정리할 사진이 있어요</strong>
      <strong v-else>사진을 분석하고 있어요</strong>
      <small v-if="pending.status === 'READY'">장소와 날짜를 확인하고 기록을 마무리하세요</small>
      <small v-else-if="pending.status !== 'FAILED'" class="tnum">{{ pending.processedPhotoCount }} / {{ pending.photoCount }}장 분석함</small>
      <small v-else>눌러서 실패한 사진을 확인하세요</small>
    </span>
    <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
  </RouterLink>

  <section class="home-calendar" aria-labelledby="calendar-title">
    <header class="section-head">
      <h2 id="calendar-title">캘린더</h2>
    </header>
    <VisitCalendar @select="openDay" />
  </section>

  <StateMessage v-if="status === 'loading'" kind="loading" title="최근 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="status === 'error'" kind="error" title="최근 기록을 불러오지 못했어요" @retry="loadVisits" />

  <section v-else-if="!visits.length" class="card empty">
    <span class="empty-icon"><ImagePlus :size="28" aria-hidden="true" /></span>
    <h2>첫 기록을 남겨 보세요</h2>
    <p>여행 사진을 한꺼번에 올리면 촬영 시각과 위치로 기록을 나눠 드려요.</p>
    <RouterLink to="/upload" class="button button-primary button-block">사진 올리기</RouterLink>
  </section>

  <template v-else>
    <section v-if="photoVisits.length" aria-labelledby="photos-title">
      <header class="section-head">
        <h2 id="photos-title">최근 사진</h2>
      </header>
      <div class="rail-wrap">
      <div ref="photoRail" class="photo-rail" role="list" aria-roledescription="캐러셀">
        <RouterLink
          v-for="visit in photoVisits"
          :key="visit.id"
          :to="`/visits/${visit.id}`"
          class="photo-tile press"
          role="listitem"
        >
          <PhotoThumb :url="visit.coverThumbnailUrl" :alt="visit.placeName ? `${visit.placeName} 사진` : '기록 사진'" size="lg" />
          <span class="photo-caption">
            <strong>{{ visit.placeName ?? '장소 미정' }}</strong>
            <small class="tnum">{{ formatShortDate(visit.localDate) }}</small>
          </span>
        </RouterLink>
      </div>
      <button type="button" class="rail-nav rail-prev" aria-label="이전 사진" @click="rail.step(-1)">
        <ChevronLeft :size="20" aria-hidden="true" />
      </button>
      <button type="button" class="rail-nav rail-next" aria-label="다음 사진" @click="rail.step(1)">
        <ChevronRight :size="20" aria-hidden="true" />
      </button>
      </div>
    </section>

    <section v-if="frequentPlaces.length" aria-labelledby="frequent-title">
      <header class="section-head">
        <h2 id="frequent-title">자주 간 곳</h2>
      </header>
      <ul class="cell-list">
        <li v-for="place in frequentPlaces" :key="place.id">
          <RouterLink :to="`/visits/${place.latest!.id}`" class="cell">
            <span class="cell-thumb">
              <PhotoThumb v-if="place.cover" :url="place.cover" alt="" size="sm" />
              <span v-else class="cell-icon"><MapPin :size="20" aria-hidden="true" /></span>
            </span>
            <span class="cell-main">
              <span class="cell-title">{{ place.name }}</span>
              <span class="cell-sub tnum">
                기록 {{ place.count }}개<template v-if="place.latest!.localDate"> · 최근 {{ formatShortDate(place.latest!.localDate) }}</template>
              </span>
            </span>
            <StarScore v-if="place.rating" :value="place.rating" />
            <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
          </RouterLink>
        </li>
      </ul>
    </section>
  </template>
</template>

<style scoped>
.home-search { margin: 4px 0 16px; }
/* Sits right under the page title, like the first block of the other tabs. */
.section-head.is-first { margin-top: 12px; }
.summary { padding: 24px 20px 20px; }
.summary-title { margin: 0 0 20px; font-size: 22px; font-weight: 700; line-height: 1.4; letter-spacing: -.03em; }
.summary-title em { font-style: normal; color: var(--primary); }
.summary-stats { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin: 0; }
.summary-stats > div { padding: 14px 12px; border-radius: 14px; background: var(--fill); }
.summary-stats dt { color: var(--text-3); font-size: 13px; font-weight: 500; }
.summary-stats dd { margin: 4px 0 0; font-size: 20px; font-weight: 700; }
.summary-stats small { margin-left: 2px; font-size: 14px; font-weight: 600; color: var(--text-2); }

.home-calendar { margin-bottom: 12px; }
.pending { display: flex; align-items: center; gap: 14px; padding: 16px 16px 16px 18px; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }
.pending-icon { flex: none; display: grid; place-items: center; width: 40px; height: 40px; border-radius: 14px; background: var(--primary-soft); color: var(--primary); }
.pending-icon[data-kind="error"] { background: var(--red-soft); color: var(--red); }
.pending-text { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.pending-text strong { font-size: 16px; font-weight: 600; }
.pending-text small { color: var(--text-3); font-size: 14px; }
.spin { animation: spin 1s linear infinite; }

.photo-rail { display: flex; gap: 10px; margin: 0 calc(-1 * var(--gutter)); padding: 0 var(--gutter) 4px; overflow-x: auto; scroll-snap-type: x mandatory; scroll-padding-inline: var(--gutter); scrollbar-width: none; }
.photo-rail::-webkit-scrollbar { display: none; }
.photo-rail { cursor: grab; user-select: none; }
.photo-rail :deep(img) { -webkit-user-drag: none; }
.rail-wrap { position: relative; }
.rail-nav {
  position: absolute; top: 50%; z-index: 2; display: none; place-items: center; width: 36px; height: 36px;
  border: 0; border-radius: 50%; background: rgba(255, 255, 255, .92); color: var(--text);
  box-shadow: 0 2px 10px rgba(2, 32, 71, .18); transform: translateY(-50%); cursor: pointer;
}
.rail-prev { left: 6px; }
.rail-next { right: 6px; }
@media (hover: hover) and (pointer: fine) { .rail-nav { display: grid; } }
.photo-tile { position: relative; flex: none; width: 140px; aspect-ratio: 3 / 4; border-radius: 18px; overflow: hidden; scroll-snap-align: start; background: var(--fill); }
.photo-tile :deep(.thumb) { width: 100%; height: 100%; border-radius: 0; }
.photo-tile :deep(img) { width: 100%; height: 100%; object-fit: cover; }
.photo-caption { position: absolute; inset: auto 0 0; display: flex; flex-direction: column; padding: 28px 12px 12px; background: linear-gradient(to top, rgba(0, 0, 0, .55), transparent); color: #fff; }
.photo-caption strong { overflow: hidden; font-size: 14px; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
.photo-caption small { font-size: 12px; opacity: .85; }

.cell-weather { flex: none; color: var(--text-3); font-size: 13px; }

.empty { display: grid; justify-items: center; gap: 10px; padding: 36px 24px 24px; text-align: center; }
.empty-icon { display: grid; place-items: center; width: 64px; height: 64px; border-radius: 22px; background: var(--primary-soft); color: var(--primary); }
.empty h2 { margin: 8px 0 0; font-size: 20px; }
.empty p { margin: 0 0 12px; color: var(--text-2); font-size: 15px; }
</style>
