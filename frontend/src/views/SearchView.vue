<script setup lang="ts">
import { ChevronRight, Clock, Search, X } from 'lucide-vue-next'
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { interpretSearch } from '../api/ai'
import { errorMessage } from '../api/client'
import { listJournalPage, type Journal } from '../api/journals'
import { listPlaces } from '../api/places'
import { listVisitPage } from '../api/visits'
import DayVisitRow from '../components/DayVisitRow.vue'
import JournalCard from '../components/JournalCard.vue'
import StateMessage from '../components/StateMessage.vue'
import { formatKoreanTime, formatLocalDate } from '../composables/useDateFilter'
import { placeCategory, placeRegion, UNKNOWN_REGION } from '../composables/usePlaces'
import { SEARCH_MAX_LENGTH } from '../composables/useSearchQuery'
import type { Place, Visit } from '../types/api'

/**
 * One search for the whole app (Home, Places and Days lead here). The committed text is `?q=`.
 * Results come in three groups: places (from the found visits, then my places whose name, category or address
 * match), visits (the AI-ranked visit search: quick text matches first, AI matches appended) and journals
 * (text, widened by the same AI related terms).
 */
const route = useRoute()
const router = useRouter()
const q = computed(() => (typeof route.query.q === 'string' ? route.query.q.trim().slice(0, SEARCH_MAX_LENGTH) : ''))
const text = ref(q.value)
const input = ref<HTMLInputElement | null>(null)

// ---------------------------------------------------------------- recent searches (this device only)
const RECENT_KEY = 'visitlog.recentSearches'
const recent = ref<string[]>(readRecent())
function readRecent(): string[] {
  try {
    const value = JSON.parse(localStorage.getItem(RECENT_KEY) ?? '[]')
    return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string').slice(0, 8) : []
  } catch {
    return []
  }
}
function saveRecent(list: string[]) {
  recent.value = list.slice(0, 8)
  localStorage.setItem(RECENT_KEY, JSON.stringify(recent.value))
}
function forget(item: string) {
  saveRecent(recent.value.filter((value) => value !== item))
}

function commit(value = text.value) {
  const trimmed = value.trim().slice(0, SEARCH_MAX_LENGTH)
  if (!trimmed) return
  text.value = trimmed
  input.value?.blur()
  saveRecent([trimmed, ...recent.value.filter((item) => item !== trimmed)])
  if (trimmed !== q.value) void router.replace({ query: { q: trimmed } })
}
async function clear() {
  text.value = ''
  if (q.value) await router.replace({ query: {} })
  await nextTick()
  input.value?.focus()
}
onMounted(() => {
  if (!q.value) input.value?.focus()
})
watch(q, (value) => { text.value = value })

// ---------------------------------------------------------------- results
const PAGE = 20
const JOURNAL_PAGE = 5
const quick = shallowRef<Visit[]>([])
const visits = shallowRef<Visit[]>([])
const visitCursor = ref<string | null>(null)
const visitsLoading = ref(false)
const journals = shallowRef<Journal[]>([])
const journalCursor = ref<string | null>(null)
const journalsLoading = ref(false)
const failure = ref('')
const related = ref<{ terms: string[]; vector: boolean }>({ terms: [], vector: false })
let myPlaces: Promise<Place[]> | null = null
/** My places whose name, category or address contain the text. */
const named = shallowRef<Place[]>([])
let controller: AbortController | null = null

watch(q, async (value) => {
  controller?.abort()
  quick.value = []
  visits.value = []
  journals.value = []
  named.value = []
  visitCursor.value = null
  journalCursor.value = null
  related.value = { terms: [], vector: false }
  failure.value = ''
  if (!value) return
  controller = new AbortController()
  const { signal } = controller
  visitsLoading.value = true
  journalsLoading.value = true

  // Text matches answer in a few ms; show them while the AI-ranked answer is on its way.
  listVisitPage({ order: 'newest', dates: 'all', limit: PAGE, q: value, ai: false }, signal)
    .then((page) => { if (!signal.aborted) quick.value = page.items })
    .catch(() => undefined)
  interpretSearch(value, signal)
    .then((result) => {
      if (signal.aborted) return
      const own = value.toLowerCase()
      related.value = { terms: (result.terms ?? []).filter((term) => term !== own).slice(0, 5), vector: result.vector }
    })
    .catch(() => undefined)
  myPlaces ??= listPlaces().catch(() => { myPlaces = null; return [] })
  myPlaces.then((places) => {
    if (signal.aborted) return
    const needle = value.toLowerCase()
    named.value = places.filter((place) => [place.name, place.categoryName, place.address]
      .some((field) => field?.toLowerCase().includes(needle)))
  })

  try {
    const [visitPage, journalPage] = await Promise.all([
      listVisitPage({ order: 'newest', dates: 'all', limit: PAGE, q: value }, signal),
      listJournalPage({ order: 'newest', limit: JOURNAL_PAGE, cursor: null, q: value, ai: true }, signal),
    ])
    if (signal.aborted) return
    visits.value = visitPage.items
    visitCursor.value = visitPage.nextCursor
    journals.value = journalPage.items
    journalCursor.value = journalPage.nextCursor
  } catch (error) {
    if (!signal.aborted) failure.value = errorMessage(error)
  } finally {
    if (!signal.aborted) {
      visitsLoading.value = false
      journalsLoading.value = false
    }
  }
}, { immediate: true })

const shownVisits = computed(() => (visitsLoading.value ? quick.value : visits.value))

/** Places of the found visits first (in result order), then my places whose name, category or address match. */
const places = computed(() => {
  const seen = new Set<number>()
  const result: { place: Place; count: number }[] = []
  const counts = new Map<number, number>()
  for (const visit of shownVisits.value) if (visit.place) counts.set(visit.place.id, (counts.get(visit.place.id) ?? 0) + 1)
  for (const visit of shownVisits.value) {
    if (visit.place && !seen.has(visit.place.id)) {
      seen.add(visit.place.id)
      result.push({ place: visit.place, count: counts.get(visit.place.id) ?? 0 })
    }
  }
  for (const place of named.value) {
    if (!seen.has(place.id)) {
      seen.add(place.id)
      result.push({ place, count: 0 })
    }
  }
  return result
})

function placeMeta(place: Place) {
  const category = placeCategory(place)
  const region = placeRegion(place)
  return [category.detail ?? category.label, region === UNKNOWN_REGION ? null : region].filter(Boolean).join(' · ')
}

async function moreVisits() {
  if (!visitCursor.value || visitsLoading.value || !controller) return
  const { signal } = controller
  visitsLoading.value = true
  try {
    const page = await listVisitPage({ order: 'newest', dates: 'all', limit: PAGE, q: q.value, cursor: visitCursor.value }, signal)
    if (signal.aborted) return
    quick.value = visits.value
    visits.value = [...visits.value, ...page.items]
    visitCursor.value = page.nextCursor
  } catch (error) {
    if (!signal.aborted) failure.value = errorMessage(error)
  } finally {
    if (!signal.aborted) visitsLoading.value = false
  }
}

async function moreJournals() {
  if (!journalCursor.value || journalsLoading.value || !controller) return
  const { signal } = controller
  journalsLoading.value = true
  try {
    const page = await listJournalPage({ order: 'newest', limit: JOURNAL_PAGE, cursor: journalCursor.value, q: q.value, ai: true }, signal)
    if (signal.aborted) return
    journals.value = [...journals.value, ...page.items]
    journalCursor.value = page.nextCursor
  } catch (error) {
    if (!signal.aborted) failure.value = errorMessage(error)
  } finally {
    if (!signal.aborted) journalsLoading.value = false
  }
}

const loadingAll = computed(() => visitsLoading.value && journalsLoading.value && !quick.value.length && !places.value.length)
const nothing = computed(() => !visitsLoading.value && !journalsLoading.value && !failure.value
  && !visits.value.length && !journals.value.length && !places.value.length)
</script>

<template>
  <h1 class="sr-only">검색</h1>
  <form class="search-field" role="search" @submit.prevent="commit()">
    <Search class="search-field-icon" :size="20" aria-hidden="true" />
    <input ref="input" v-model="text" type="search" :maxlength="SEARCH_MAX_LENGTH" enterkeyhint="search"
      placeholder="장소, 음식, 메모, 일기로 찾기" aria-label="검색어" />
    <button v-if="text" type="button" class="search-field-clear" aria-label="검색어 지우기" @click="clear">
      <X :size="18" aria-hidden="true" />
    </button>
  </form>

  <!-- Before searching: recent searches on this device. -->
  <section v-if="!q" class="search-recent" aria-labelledby="recent-title">
    <template v-if="recent.length">
      <div class="search-recent-head">
        <h2 id="recent-title" class="section-title">최근 검색</h2>
        <button type="button" class="link-button" @click="saveRecent([])">모두 지우기</button>
      </div>
      <ul class="cell-list">
        <li v-for="item in recent" :key="item" class="recent-item">
          <button type="button" class="cell recent-run" @click="commit(item)">
            <Clock class="recent-icon" :size="18" aria-hidden="true" />
            <span class="cell-main"><span class="cell-title">{{ item }}</span></span>
          </button>
          <button type="button" class="recent-forget" :aria-label="`${item} 검색 기록 지우기`" @click="forget(item)">
            <X :size="16" aria-hidden="true" />
          </button>
        </li>
      </ul>
    </template>
    <p v-else id="recent-title" class="search-hint">가 본 곳, 먹은 음식, 같이 간 사람, 메모나 일기에 쓴 말로 찾아 보세요.</p>
  </section>

  <template v-else>
    <p v-if="related.terms.length" class="search-related" role="status">AI가 ‘{{ related.terms.join(', ') }}’까지 넓혀 찾았어요</p>
    <p v-else-if="related.vector" class="search-related" role="status">‘{{ q }}’와 비슷한 기록도 AI가 함께 찾았어요</p>

    <StateMessage v-if="loadingAll" kind="loading" title="찾는 중이에요" />
    <StateMessage v-else-if="failure && nothing" kind="error" title="검색하지 못했어요" :description="failure" />
    <StateMessage v-else-if="nothing" kind="empty" :title="`‘${q}’에 맞는 결과가 없어요`" description="다른 단어로 찾아 보세요." />

    <template v-else>
      <section v-if="places.length" class="search-group" aria-labelledby="places-title">
        <h2 id="places-title" class="section-title">장소 <span class="count tnum">{{ places.length }}</span></h2>
        <div class="place-rail">
          <RouterLink v-for="{ place, count } in places" :key="place.id" :to="`/places/${place.id}`" class="place-chip press">
            <span class="place-chip-name">{{ place.name }}</span>
            <span class="place-chip-meta">{{ placeMeta(place) || '분류 없음' }}</span>
            <span v-if="count" class="place-chip-count tnum">찾은 기록 {{ count }}</span>
          </RouterLink>
        </div>
      </section>

      <section v-if="shownVisits.length" class="search-group" aria-labelledby="visits-title">
        <h2 id="visits-title" class="section-title">기록 <span class="count tnum">{{ shownVisits.length }}{{ visitCursor ? '+' : '' }}</span></h2>
        <ul class="cell-list">
          <li v-for="visit in shownVisits" :key="visit.id">
            <DayVisitRow :to="`/visits/${visit.id}`" :cover="visit.photos[0]?.thumbnailUrl ?? null" :title="visit.place?.name ?? null"
              :sub="`${formatLocalDate(visit.localDate)} · ${formatKoreanTime(visit.localTime)}`" :note="visit.note" :rating="visit.rating" />
          </li>
        </ul>
        <p v-if="visitsLoading && quick.length" class="search-pending" role="status">
          <span class="spinner" aria-hidden="true"></span> AI가 비슷한 기록을 더 찾는 중이에요
        </p>
        <button v-else-if="visitCursor" type="button" class="button button-block search-more" @click="moreVisits">
          기록 더 보기 <ChevronRight :size="16" aria-hidden="true" />
        </button>
      </section>

      <section v-if="journals.length" class="search-group" aria-labelledby="journals-title">
        <h2 id="journals-title" class="section-title">일기 <span class="count tnum">{{ journals.length }}{{ journalCursor ? '+' : '' }}</span></h2>
        <div class="search-journals">
          <div v-for="journal in journals" :key="journal.localDate" class="search-journal">
            <p class="search-journal-date tnum">{{ formatLocalDate(journal.localDate) }}</p>
            <JournalCard :journal="journal" :to="{ name: 'day', params: { localDate: journal.localDate } }" />
          </div>
        </div>
        <button v-if="journalCursor" type="button" class="button button-block search-more" :disabled="journalsLoading" @click="moreJournals">
          일기 더 보기 <ChevronRight :size="16" aria-hidden="true" />
        </button>
      </section>
      <p v-if="failure" class="small text-error" role="alert">{{ failure }}</p>
    </template>
  </template>
</template>

<style scoped>
.search-field { position: relative; display: flex; align-items: center; margin: 4px 0 16px; }
.search-field input {
  width: 100%; min-height: 48px; padding: 0 44px; border: 0; border-radius: 14px; background: var(--card);
  color: var(--text); font: inherit; font-size: 16px;
}
.search-field input::-webkit-search-cancel-button { display: none; }
.search-field-icon { position: absolute; left: 14px; color: var(--text-3); pointer-events: none; }
.search-field-clear {
  position: absolute; right: 8px; display: grid; place-items: center; width: 32px; height: 32px; border: 0;
  border-radius: 50%; background: var(--fill); color: var(--text-2); cursor: pointer;
}
.search-recent-head { display: flex; align-items: baseline; justify-content: space-between; }
.recent-item { display: flex; align-items: center; }
.recent-run { flex: 1; min-width: 0; border: 0; background: none; font: inherit; text-align: left; cursor: pointer; }
.recent-icon { flex: none; color: var(--text-3); }
.recent-forget {
  flex: none; display: grid; place-items: center; width: 40px; height: 40px; margin-right: 6px; border: 0;
  background: none; color: var(--text-3); cursor: pointer;
}
.search-hint { margin: 24px 4px; color: var(--text-3); font-size: 14px; line-height: 1.6; }
.search-related { margin: -6px 4px 14px; color: var(--primary); font-size: 13px; font-weight: 600; }
.search-group { margin-bottom: 24px; }
.place-rail { display: flex; gap: 10px; margin: 0 calc(-1 * var(--gutter)); padding: 0 var(--gutter) 4px; overflow-x: auto; scrollbar-width: none; }
.place-rail::-webkit-scrollbar { display: none; }
.place-chip {
  flex: none; display: grid; gap: 2px; width: 150px; padding: 14px; border-radius: var(--r-card);
  background: var(--card); color: var(--text); text-decoration: none;
}
.place-chip-name { overflow: hidden; font-size: 15px; font-weight: 700; text-overflow: ellipsis; white-space: nowrap; }
.place-chip-meta { overflow: hidden; color: var(--text-3); font-size: 12px; text-overflow: ellipsis; white-space: nowrap; }
.place-chip-count { margin-top: 4px; color: var(--primary); font-size: 12px; font-weight: 700; }
.search-pending { display: flex; align-items: center; gap: 8px; margin: 12px 4px 0; color: var(--text-3); font-size: 13px; }
.search-more { margin-top: 10px; gap: 4px; }
.search-journals { display: grid; gap: 12px; }
.search-journal-date { margin: 0 4px 6px; color: var(--text-3); font-size: 13px; font-weight: 600; }
</style>
