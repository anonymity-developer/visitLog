<script setup lang="ts">
import ExternalRating from '../components/ExternalRating.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import { useVisitWeather } from '../composables/useVisitWeather'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { errorMessage, isApiError } from '../api/client'
import { listPlaces } from '../api/places'
import { deleteVisit, getVisit, listVisits, retagVisit, updateVisit, updateVisitKeywords } from '../api/visits'
import KeywordChips from '../components/KeywordChips.vue'
import BottomSheet from '../components/ui/BottomSheet.vue'
import { useAiCapabilities } from '../composables/useAiCapabilities'
import { useToast } from '../composables/useToast'
import { KEYWORDS, MAX_VISIT_KEYWORDS, sortKeywordCodes, type KeywordCode } from '../types/keywords'
import DeleteVisitDialog from '../components/DeleteVisitDialog.vue'
import NoticeBar from '../components/NoticeBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import StateMessage from '../components/StateMessage.vue'
import VisitEditForm from '../components/VisitEditForm.vue'
import { formatLocalDate, formatLocalTime, useDateFilter } from '../composables/useDateFilter'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import type { Place, Visit } from '../types/api'
import type { DraftFields, Notice } from '../types/ui'

const props = defineProps<{ visitId: number }>()

const router = useRouter()
const { setAll, setDay } = useDateFilter()
const visit = ref<Visit | null>(null)
const state = ref<'loading' | 'ready' | 'not-found' | 'error'>('loading')
const loadError = ref('')
const notice = ref<Notice | null>(null)
const busy = ref<'save' | 'reload' | 'delete' | 'keywords' | 'retag' | null>(null)

const editing = ref(false)
const dirty = ref(false)
const conflict = ref(false)
// Bumping the key remounts the form so it starts over from the current visit.
const formKey = ref(0)
const places = ref<Place[]>([])
const weather = useVisitWeather(() => visit.value?.localDate ? [visit.value.id] : [])
const placesError = ref(false)
const editButton = ref<HTMLButtonElement | null>(null)

const confirmingDelete = ref(false)
const deleteError = ref('')
let unmounted = false

const toast = useToast()
const ai = useAiCapabilities()
const keywordSheet = ref(false)
const selectedKeywords = ref<KeywordCode[]>([])
const keywordsFull = computed(() => selectedKeywords.value.length >= MAX_VISIT_KEYWORDS)
const keywordsChanged = computed(() =>
  selectedKeywords.value.join() !== sortKeywordCodes((visit.value?.keywords ?? []).map(({ code }) => code)).join(),
)

/*
 * While the AI picks keywords (QUEUED), re-read the visit every 4 s for about a minute.
 * During a visit edit only the keyword fields are merged so the form keeps its version.
 */
const POLL_INTERVAL_MS = 4000
const POLL_LIMIT = 15
let pollTimer: number | undefined
let pollCount = 0

function stopPolling() {
  window.clearTimeout(pollTimer)
  pollTimer = undefined
}

function startPolling() {
  stopPolling()
  pollCount = 0
  schedulePoll()
}

function schedulePoll() {
  if (unmounted || !ai.value.keywords || visit.value?.keywordStatus !== 'QUEUED' || pollCount >= POLL_LIMIT) {
    pollTimer = undefined
    return
  }
  pollTimer = window.setTimeout(async () => {
    pollCount += 1
    const requestedWith = visit.value
    try {
      const latest = await getVisit(props.visitId)
      if (unmounted || !visit.value) return
      // A save or reload that finished while this poll was in flight is newer; never roll it back.
      if (visit.value !== requestedWith || latest.version < visit.value.version) {
        schedulePoll()
        return
      }
      if (editing.value || busy.value) {
        visit.value = { ...visit.value, keywords: latest.keywords, keywordStatus: latest.keywordStatus }
      } else {
        visit.value = latest
      }
    } catch {
      // Try again on the next tick; the page keeps the last known keywords.
    }
    schedulePoll()
  }, POLL_INTERVAL_MS)
}

watch(() => [visit.value?.keywordStatus, ai.value.keywords] as const, ([status, enabled]) => {
  if (status === 'QUEUED' && enabled && pollTimer === undefined) startPolling()
  else if (status !== 'QUEUED') stopPolling()
})

function openKeywordSheet() {
  if (!visit.value) return
  selectedKeywords.value = sortKeywordCodes(visit.value.keywords?.map(({ code }) => code) ?? [])
  keywordSheet.value = true
}

function toggleKeyword(code: KeywordCode) {
  const chosen = selectedKeywords.value
  if (chosen.includes(code)) selectedKeywords.value = chosen.filter((item) => item !== code)
  else if (!keywordsFull.value) selectedKeywords.value = sortKeywordCodes([...chosen, code])
}

async function saveKeywords() {
  if (!visit.value || busy.value) return
  busy.value = 'keywords'
  try {
    visit.value = await updateVisitKeywords(visit.value.id, visit.value.version, selectedKeywords.value)
    keywordSheet.value = false
    toast.show('키워드를 저장했어요')
  } catch (error) {
    if (isApiError(error, 'VERSION_CONFLICT')) {
      busy.value = null
      if (await reloadLatest()) {
        selectedKeywords.value = sortKeywordCodes(visit.value?.keywords?.map(({ code }) => code) ?? [])
        toast.show('다른 곳에서 바뀌어 최신 키워드를 불러왔어요. 다시 골라 주세요.', 'error', 3200)
      }
    } else if (isApiError(error, 'NOT_FOUND')) {
      keywordSheet.value = false
      showNotFound()
    } else toast.show(errorMessage(error), 'error')
  } finally {
    busy.value = null
  }
}

async function retag() {
  if (!visit.value || busy.value) return
  busy.value = 'retag'
  try {
    visit.value = await retagVisit(visit.value.id)
    toast.show('AI가 키워드를 다시 고르고 있어요')
    startPolling()
  } catch (error) {
    if (isApiError(error, 'AI_DISABLED')) {
      ai.value = { ...ai.value, keywords: false }
      toast.show('지금은 AI 분류를 쓸 수 없어요', 'error')
    } else if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else toast.show(errorMessage(error), 'error')
  } finally {
    busy.value = null
  }
}

const previousVisits = ref<Visit[]>([])
watch(() => visit.value?.place?.id, async (placeId, _, onCleanup) => {
  previousVisits.value = []
  if (!placeId) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const items = await listVisits({ placeId }, controller.signal)
    if (!controller.signal.aborted) {
      previousVisits.value = items.filter((item) => item.id !== props.visitId)
    }
  } catch {
    // The current visit is still available if its previous visits could not be loaded.
  }
})

async function load() {
  state.value = 'loading'
  try {
    visit.value = await getVisit(props.visitId)
    state.value = 'ready'
  } catch (error) {
    if (isApiError(error, 'NOT_FOUND')) state.value = 'not-found'
    else {
      loadError.value = errorMessage(error)
      state.value = 'error'
    }
  }
}

function openDay(path: '/timeline' | '/map') {
  if (!visit.value) return
  if (visit.value.localDate) setDay(visit.value.localDate)
  else setAll()
  void router.push(path)
}

function showNotFound() {
  editing.value = false
  dirty.value = false
  confirmingDelete.value = false
  state.value = 'not-found'
}

async function loadPlaces() {
  try {
    places.value = await listPlaces()
    placesError.value = false
  } catch {
    placesError.value = true
  }
}

function onPlaceCreated(place: Place) {
  places.value = [...places.value.filter((item) => item.id !== place.id), place].sort((a, b) => a.name.localeCompare(b.name, 'ko'))
}

function startEdit() {
  notice.value = null
  conflict.value = false
  editing.value = true
  void loadPlaces()
}

async function closeEdit() {
  editing.value = false
  dirty.value = false
  conflict.value = false
  await nextTick()
  editButton.value?.focus()
}

/** Replaces the shown visit with the server's. On failure the old one, its version and any edits stay. */
async function reloadLatest(): Promise<boolean> {
  busy.value = 'reload'
  try {
    visit.value = await getVisit(props.visitId)
    return true
  } catch (error) {
    if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else notice.value = { kind: 'error', text: `최신 내용을 불러오지 못했어요. ${errorMessage(error)}` }
    return false
  } finally {
    busy.value = null
  }
}

async function cancelEdit() {
  const outdated = conflict.value
  await closeEdit()
  if (outdated) await reloadLatest()
}

async function loadLatestIntoForm() {
  if (busy.value || !(await reloadLatest())) return
  conflict.value = false
  formKey.value += 1
  notice.value = { kind: 'info', text: '최신 내용을 불러왔어요. 확인한 뒤 다시 수정해 주세요.' }
}

async function save(fields: DraftFields) {
  if (!visit.value || busy.value) return
  busy.value = 'save'
  notice.value = null
  try {
    // visit.version only moves when the user saves or loads the latest, so a retry after a 409 conflicts again.
    visit.value = await updateVisit(visit.value.id, { version: visit.value.version, ...fields })
    busy.value = null
    notice.value = { kind: 'success', text: '방문을 수정했어요. 타임라인과 지도에도 반영돼요.' }
    await closeEdit()
  } catch (error) {
    if (isApiError(error, 'VERSION_CONFLICT')) conflict.value = true
    else if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else notice.value = { kind: 'error', text: errorMessage(error) }
  } finally {
    busy.value = null
  }
}

function askDelete() {
  notice.value = null
  deleteError.value = ''
  confirmingDelete.value = true
}

async function remove() {
  if (!visit.value || busy.value) return
  busy.value = 'delete'
  deleteError.value = ''
  try {
    await deleteVisit(visit.value.id, visit.value.version)
    // The user may have moved on while the request was running; do not pull them back.
    if (!unmounted) await router.replace('/timeline')
  } catch (error) {
    if (isApiError(error, 'VERSION_CONFLICT')) {
      confirmingDelete.value = false
      if (await reloadLatest()) {
        notice.value = {
          kind: 'error',
          text: '다른 곳에서 이 방문이 바뀌어 삭제하지 않았어요. 최신 내용을 불러왔으니 확인한 뒤 다시 삭제해 주세요.',
        }
      }
    } else if (isApiError(error, 'NOT_FOUND')) showNotFound()
    else if (confirmingDelete.value) deleteError.value = errorMessage(error)
    // The browser can force the dialog closed while the request is running.
    else notice.value = { kind: 'error', text: `방문을 삭제하지 못했어요. ${errorMessage(error)}` }
  } finally {
    busy.value = null
  }
}

useLeaveGuard(() => dirty.value, '저장하지 않은 방문 변경이 있어요. 이 화면을 떠날까요?')

onMounted(load)
onBeforeUnmount(() => {
  unmounted = true
  stopPolling()
})
</script>

<template>
  <StateMessage v-if="state === 'loading'" kind="loading" title="방문을 불러오는 중이에요" />
  <StateMessage
    v-else-if="state === 'not-found'"
    kind="empty"
    title="방문을 찾을 수 없어요"
    description="삭제됐거나 다른 사용자의 기록일 수 있어요."
  >
    <RouterLink to="/timeline" class="button">타임라인으로</RouterLink>
  </StateMessage>
  <StateMessage v-else-if="state === 'error'" kind="error" title="방문을 불러오지 못했어요" :description="loadError" @retry="load" />

  <template v-else-if="visit">
    <section class="page-head">
      <p class="crumb"><RouterLink to="/timeline">타임라인</RouterLink> / 방문 #{{ visit.id }}</p>
      <h1 :class="{ 'is-unknown': !visit.place }">{{ visit.place?.name ?? '장소 미정' }}</h1>
      <p>{{ formatLocalDate(visit.localDate) }} · {{ formatLocalTime(visit.localTime) }}</p>
      <WeatherLabel v-if="weather[visit.id]" :weather="weather[visit.id]" :region="visit.place?.name" full />
    </section>

    <NoticeBar :notice="notice" @close="notice = null" />

    <template v-if="editing">
      <p v-if="placesError" class="small text-error">
        장소 목록을 불러오지 못했어요.
        <button type="button" class="link-button" @click="loadPlaces">다시 불러오기</button>
      </p>
      <VisitEditForm
        :key="formKey"
        :visit="visit"
        :places="places"
        :busy="busy !== null"
        :saving="busy === 'save'"
        :conflict="conflict"
        @save="save"
        @cancel="cancelEdit"
        @load-latest="loadLatestIntoForm"
        @place-created="onPlaceCreated"
        @place-removed="places = places.filter((place) => place.id !== $event)"
        @dirty-change="dirty = $event"
      />
    </template>

    <section v-else class="panel">
      <dl class="draft-summary">
        <div v-if="visit.companion">
          <dt>동행인</dt>
          <dd>{{ visit.companion }}</dd>
        </div>
        <div>
          <dt>소감</dt>
          <dd class="pre-line">{{ visit.note ?? '-' }}</dd>
        </div>
        <div v-if="visit.rating">
          <dt>내 별점</dt>
          <dd>★ {{ visit.rating }} / 5</dd>
        </div>
        <div>
          <dt>위치</dt>
          <dd>
            <template v-if="visit.place && visit.place.latitude !== null && visit.place.longitude !== null">
              {{ visit.place.latitude.toFixed(5) }}, {{ visit.place.longitude.toFixed(5) }}
            </template>
            <template v-else>좌표 없음 (지도에 표시되지 않아요)</template>
          </dd>
        </div>
      </dl>
      <a v-if="visit.place?.providerUrl" :href="visit.place.providerUrl" target="_blank" rel="noopener noreferrer">
        카카오맵에서 장소 보기
      </a>
      <ExternalRating v-if="visit.place" :place="visit.place" />
      <div class="actions">
        <RouterLink v-if="visit.localDate" :to="`/days/${visit.localDate}`" class="button">이 날 일기</RouterLink>
        <button
          v-if="visit.place && visit.place.latitude !== null"
          type="button"
          class="button"
          @click="openDay('/map')"
        >
          {{ visit.localDate ? '이 날 지도' : '전체 기간 지도' }}
        </button>
        <button type="button" class="button" @click="openDay('/timeline')">
          {{ visit.localDate ? '이 날 타임라인' : '전체 기간 타임라인' }}
        </button>
        <button ref="editButton" type="button" class="button button-primary" :disabled="busy !== null" @click="startEdit">수정</button>
        <button type="button" class="button button-danger" :disabled="busy !== null" @click="askDelete">삭제</button>
      </div>
    </section>

    <section class="panel keyword-panel" aria-labelledby="keyword-title">
      <div class="keyword-head">
        <h2 id="keyword-title" class="panel-title">키워드</h2>
        <div class="keyword-actions">
          <button
            v-if="ai.keywords"
            type="button"
            class="button button-small"
            :disabled="busy !== null || editing || visit.keywordStatus === 'QUEUED'"
            @click="retag"
          >
            {{ busy === 'retag' ? '요청 중…' : 'AI로 다시 분류' }}
          </button>
          <button type="button" class="button button-small button-tonal" :disabled="busy !== null || editing" @click="openKeywordSheet">
            키워드 수정
          </button>
        </div>
      </div>
      <KeywordChips v-if="visit.keywords?.length" :items="visit.keywords" marker />
      <p v-if="visit.keywordStatus === 'QUEUED'" class="keyword-hint" role="status">
        <span class="spinner" aria-hidden="true"></span> 사진으로 키워드를 고르는 중이에요
      </p>
      <p v-else-if="visit.keywordStatus === 'FAILED' && !visit.keywords?.length" class="keyword-hint">
        키워드를 고르지 못했어요. 직접 골라 주세요.
      </p>
      <p v-else-if="!visit.keywords?.length" class="keyword-hint">아직 키워드가 없어요. 직접 골라 보세요.</p>
      <p v-if="editing" class="keyword-hint small">방문 수정을 마친 뒤 키워드를 바꿀 수 있어요.</p>
    </section>

    <BottomSheet v-model:open="keywordSheet" title="키워드 수정" :description="`최대 ${MAX_VISIT_KEYWORDS}개까지 고를 수 있어요.`">
      <p class="keyword-count tnum" aria-live="polite">{{ selectedKeywords.length }} / {{ MAX_VISIT_KEYWORDS }}</p>
      <div class="keyword-grid">
        <button
          v-for="keyword in KEYWORDS"
          :key="keyword.code"
          type="button"
          class="keyword-toggle"
          :aria-pressed="selectedKeywords.includes(keyword.code)"
          :disabled="busy !== null || (keywordsFull && !selectedKeywords.includes(keyword.code))"
          @click="toggleKeyword(keyword.code)"
        >
          <span aria-hidden="true">{{ keyword.icon }}</span> {{ keyword.label }}
        </button>
      </div>
      <template #footer>
        <button type="button" class="button" :disabled="busy === 'keywords'" @click="keywordSheet = false">취소</button>
        <button type="button" class="button button-primary" :disabled="busy !== null || !keywordsChanged" @click="saveKeywords">
          {{ busy === 'keywords' ? '저장 중…' : '저장' }}
        </button>
      </template>
    </BottomSheet>

    <section class="panel">
      <h2 class="panel-title">사진 {{ visit.photos.length }}장</h2>
      <div class="thumb-grid thumb-grid-lg">
        <PhotoThumb v-for="photo in visit.photos" :key="photo.id" :url="photo.thumbnailUrl" :alt="photo.fileName" size="lg" />
      </div>
    </section>

    <section v-if="previousVisits.length" class="panel">
      <h2 class="panel-title">이 장소의 다른 방문</h2>
      <ul class="visit-list">
        <li v-for="previous in previousVisits" :key="previous.id">
          <RouterLink :to="`/visits/${previous.id}`" class="visit-card">
            <div class="visit-card-body">
              <strong>{{ formatLocalDate(previous.localDate) }}</strong>
              <span v-if="previous.rating" class="muted small">내 별점 ★ {{ previous.rating }} / 5</span>
              <span v-if="previous.note" class="pre-line">{{ previous.note }}</span>
            </div>
          </RouterLink>
        </li>
      </ul>
    </section>

    <DeleteVisitDialog
      v-if="confirmingDelete"
      :photo-count="visit.photos.length"
      :deleting="busy === 'delete'"
      :error="deleteError"
      @confirm="remove"
      @close="confirmingDelete = false"
    />
  </template>
</template>

<style scoped>
.keyword-head { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.keyword-head .panel-title { margin: 0; }
.keyword-actions { display: flex; flex-wrap: wrap; gap: 6px; }
.keyword-panel :deep(.kw-chip) { padding: 4px 12px; font-size: 14px; }
.keyword-hint { display: flex; align-items: center; gap: 6px; margin: 10px 0 0; color: var(--text-3); font-size: 14px; }
.keyword-hint .spinner { flex: none; width: 14px; height: 14px; border-width: 2px; }
.keyword-count { margin: 0 0 10px; color: var(--text-3); font-size: 14px; font-weight: 600; }
.keyword-grid { display: flex; flex-wrap: wrap; gap: 8px; }
.keyword-toggle {
  display: inline-flex; align-items: center; gap: 4px; min-height: 40px; padding: 0 14px;
  border: 0; border-radius: 999px; background: var(--fill); color: var(--text-2);
  font: inherit; font-size: 14px; font-weight: 600; white-space: nowrap; cursor: pointer;
  transition: background-color 0.15s, color 0.15s, transform 0.12s;
}
.keyword-toggle:not(:disabled):active { transform: scale(0.96); }
.keyword-toggle[aria-pressed="true"] { background: var(--text); color: #fff; }
.keyword-toggle:disabled { color: var(--text-4); cursor: default; }
.keyword-toggle[aria-pressed="true"]:disabled { color: #fff; opacity: 0.6; }
</style>
