<script setup lang="ts">
import { BookOpen, ChevronRight, MapPin, PenLine, Search, Users } from 'lucide-vue-next'
import { computed, ref, shallowRef, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { getJournal, moodFor, type Journal } from '../api/journals'
import { listVisitPage, type VisitOrder } from '../api/visits'
import DateFilterBar from '../components/DateFilterBar.vue'
import FeedFooter from '../components/FeedFooter.vue'
import ListOrderToggle from '../components/ListOrderToggle.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import SearchBar from '../components/SearchBar.vue'
import StateMessage from '../components/StateMessage.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import StarScore from '../components/ui/StarScore.vue'
import { useCursorFeed } from '../composables/useCursorFeed'
import { formatDayHeading, formatKoreanTime, formatLocalDate, useDateFilter } from '../composables/useDateFilter'
import { useSearchQuery } from '../composables/useSearchQuery'
import { useVisitWeather } from '../composables/useVisitWeather'
import type { Visit } from '../types/api'

const router = useRouter()
const filter = useDateFilter()
const order = ref<VisitOrder>('newest')
const { q } = useSearchQuery()
const invalidRange = computed(() => !filter.isValid.value)

const { items: visits, initialLoading, loadingMore, error, hasMore, sentinel, reset, loadMore } = useCursorFeed<Visit>({
  key: (visit) => visit.id,
  load: (cursor, signal) => {
    if (invalidRange.value) return Promise.resolve({ items: [], nextCursor: null })
    return listVisitPage({
      ...filter.query.value,
      order: order.value,
      dates: 'all',
      limit: 20,
      cursor,
      q: q.value || undefined,
    }, signal)
  },
})
/*
 * A search first asks without AI (content text and stored tags, a few ms) and shows that while the full,
 * AI-ranked answer is on its way. Those matches rank first in the full answer too, so the list only grows below.
 */
const quick = shallowRef<Visit[]>([])
watch([q, order, filter.from, filter.to], async (_, __, onCleanup) => {
  quick.value = []
  if (!q.value || invalidRange.value) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const page = await listVisitPage({
      ...filter.query.value, order: order.value, dates: 'all', limit: 20, q: q.value, ai: false,
    }, controller.signal)
    if (!controller.signal.aborted) quick.value = page.items
  } catch {
    // The full answer still arrives; the quick one only fills the wait.
  }
}, { immediate: true })
const aiPending = computed(() => !!q.value && initialLoading.value)
const shown = computed(() => (aiPending.value ? quick.value : visits.value))
const weather = useVisitWeather(() => shown.value.map(({ id }) => id), { appendOnly: true })

// Search results come ranked by relevance, so they stay one list instead of being grouped by date.
const groups = computed(() => {
  if (q.value) return shown.value.length ? [{ date: null, items: shown.value }] : []
  const byDate = new Map<string | null, Visit[]>()
  for (const visit of visits.value) {
    const list = byDate.get(visit.localDate)
    if (list) list.push(visit)
    else byDate.set(visit.localDate, [visit])
  }
  return Array.from(byDate, ([date, items]) => ({ date, items }))
})

watch([order, filter.from, filter.to, q], () => void reset(), { immediate: true })

// A single chosen day also shows that day's journal, or a way to write one.
const singleDay = computed(() => filter.isSingleDay.value ? filter.from.value : null)
const dayJournal = ref<{ date: string; journal: Journal | null } | null>(null)
watch(singleDay, async (date, _, onCleanup) => {
  dayJournal.value = null
  if (!date) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const journal = await getJournal(date, controller.signal)
    if (!controller.signal.aborted) dayJournal.value = { date, journal }
  } catch {
    // The visit list still works without the journal.
  }
}, { immediate: true })
const dayMood = computed(() => moodFor(dayJournal.value?.journal?.mood) ?? null)
const dayExcerpt = computed(() => {
  const body = dayJournal.value?.journal?.body?.trim()
  return body && body.length > 90 ? `${body.slice(0, 90)}…` : body ?? ''
})

function openDay(date: string) {
  filter.setDay(date)
  window.scrollTo({ top: 0 })
}

function showDayOnMap(date: string) {
  filter.setDay(date)
  void router.push('/map')
}
</script>

<template>
  <!-- The tab bar names the screen, so the title is for screen readers only. -->
  <h1 class="sr-only">타임라인</h1>
  <DateFilterBar link-to="/map" class="list-filter" />
  <SearchBar placeholder="장소, 메모, 동행, 음식 등으로 찾기" ai>
    <RouterLink to="/upload" class="button button-small button-primary">기록 남기기</RouterLink>
    <ListOrderToggle v-model="order" aria-label="기록 정렬" />
  </SearchBar>

  <StateMessage v-if="invalidRange" kind="empty" title="날짜 범위를 확인해 주세요" />
  <StateMessage v-else-if="initialLoading && !(aiPending && quick.length)" kind="loading"
    :title="q ? '기록을 찾는 중이에요' : '기록을 불러오는 중이에요'" />
  <StateMessage v-else-if="error && !visits.length" kind="error" title="기록을 불러오지 못했어요" :description="error" @retry="reset" />
  <StateMessage
    v-else-if="groups.length === 0 && q"
    kind="empty"
    :title="`‘${q}’에 맞는 기록이 없어요`"
    description="다른 단어로 찾아 보세요."
  />
  <StateMessage
    v-else-if="groups.length === 0"
    kind="empty"
    :title="filter.from.value || filter.to.value ? '이 기간에 기록이 없어요' : '아직 기록이 없어요'"
    description="사진을 올려 기록을 남겨 보세요."
  >
    <RouterLink to="/upload" class="button button-primary">기록 남기기</RouterLink>
  </StateMessage>

  <ol v-else class="days">
    <li
      v-for="group in groups"
      :key="group.date ?? 'undated'"
      class="day"
    >
      <h2 v-if="q" class="sr-only">검색 결과</h2>
      <header v-else class="day-header">
        <h2 class="tnum">{{ formatDayHeading(group.date) }}</h2>
        <!-- Several days: open one day. One day: its map (the journal card sits below the list). -->
        <button v-if="group.date && singleDay" type="button" class="day-action" @click="showDayOnMap(group.date)">
          <MapPin :size="14" aria-hidden="true" /> 지도로 보기
        </button>
        <button v-else-if="group.date" type="button" class="day-action" @click="openDay(group.date)">
          <Search :size="14" aria-hidden="true" /> 자세히 보기
        </button>
      </header>
      <p v-if="!q && group.date === null" class="hint">날짜를 모르는 기록이에요. 기록을 열어 날짜를 넣을 수 있어요.</p>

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
                <template v-if="q">{{ formatLocalDate(visit.localDate) }} · </template>{{ formatKoreanTime(visit.localTime) }} · 사진 {{ visit.photos.length }}장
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
  <p v-if="aiPending && quick.length" class="search-pending" role="status">
    <span class="spinner" aria-hidden="true"></span> AI가 비슷한 기록을 더 찾는 중이에요
  </p>
  <div v-if="hasMore && !aiPending" ref="sentinel">
    <FeedFooter :loading="loadingMore" :error="error" @load="loadMore" />
  </div>

  <section v-if="dayJournal" class="day-journal" aria-labelledby="day-journal-title">
    <h2 id="day-journal-title" class="day-journal-head">이날 일기</h2>
    <RouterLink v-if="dayJournal.journal" :to="{ name: 'day', params: { localDate: dayJournal.date } }" class="day-journal-card press">
      <span class="day-journal-mood" aria-hidden="true">{{ dayMood?.icon ?? '📔' }}</span>
      <span class="cell-main">
        <span class="cell-title">{{ dayJournal.journal.title || (dayMood ? `${dayMood.label} 하루` : '제목 없는 일기') }}</span>
        <span v-if="dayExcerpt" class="day-journal-body">{{ dayExcerpt }}</span>
      </span>
      <BookOpen class="cell-chevron" :size="20" aria-hidden="true" />
    </RouterLink>
    <div v-else class="day-journal-card is-empty">
      <span class="day-journal-mood" aria-hidden="true">✏️</span>
      <span class="cell-main">
        <span class="cell-title">아직 이날 일기가 없어요</span>
        <span class="cell-sub">기분과 한 줄을 남겨 보세요</span>
      </span>
      <RouterLink :to="{ name: 'day', params: { localDate: dayJournal.date } }" class="button button-small button-primary">
        <PenLine :size="15" aria-hidden="true" /> 일기 쓰기
      </RouterLink>
    </div>
  </section>
</template>

<style scoped>

.days { margin: 0; padding: 0; list-style: none; }
.day { margin-top: 4px; }
.day-header { position: sticky; top: calc(var(--appbar-h) + env(safe-area-inset-top, 0px)); z-index: 3; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 18px 2px 10px; background: var(--bg); }
.day-header h2 { margin: 0; font-size: 17px; font-weight: 700; }
.day-action { display: inline-flex; align-items: center; gap: 4px; min-height: 32px; padding: 0 10px; border: 0; border-radius: 999px; background: var(--card); color: var(--text-2); font: inherit; font-size: 13px; font-weight: 600; text-decoration: none; cursor: pointer; }

.cell-extra { display: flex; flex-wrap: wrap; gap: 2px 10px; color: var(--text-3); font-size: 12px; }
.cell-extra :deep(.weather-summary) { font-size: 12px; color: var(--text-3); }
.is-unknown { color: var(--text-3); font-style: normal; }

.day-journal { margin-top: 24px; }
.search-pending { display: flex; align-items: center; gap: 8px; margin: 14px 2px 0; color: var(--text-3); font-size: 14px; }
.search-pending .spinner { flex: none; width: 14px; height: 14px; border-width: 2px; }
.day-journal-head { margin: 0 2px 10px; font-size: 17px; font-weight: 700; }
.day-journal-card { display: flex; align-items: center; gap: 14px; padding: 16px; border-radius: var(--r-card); background: var(--card); color: var(--text); text-decoration: none; }
.day-journal-mood { flex: none; display: grid; place-items: center; width: 44px; height: 44px; border-radius: 16px; background: var(--fill); font-size: 22px; }
.day-journal-body { display: block; margin-top: 2px; color: var(--text-2); font-size: 14px; line-height: 1.5; white-space: pre-line; }
.day-journal-card.is-empty .button { flex: none; display: inline-flex; align-items: center; gap: 4px; }
</style>
