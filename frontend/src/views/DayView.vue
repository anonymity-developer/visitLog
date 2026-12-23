<script setup lang="ts">
import { ChevronDown, ChevronLeft, ChevronRight, Sparkles } from 'lucide-vue-next'
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { onBeforeRouteUpdate, RouterLink, useRoute, useRouter } from 'vue-router'
import { draftJournal } from '../api/ai'
import { errorMessage, isApiError } from '../api/client'
import { deleteJournal, getJournal, MOODS, saveJournal, type Journal, type Mood } from '../api/journals'
import { listDayPage } from '../api/days'
import { listVisits } from '../api/visits'
import DayVisitRow from '../components/DayVisitRow.vue'
import JournalCard from '../components/JournalCard.vue'
import StateMessage from '../components/StateMessage.vue'
import VisitCalendar from '../components/VisitCalendar.vue'
import WeatherLabel from '../components/WeatherLabel.vue'
import BottomSheet from '../components/ui/BottomSheet.vue'
import { formatDayHeading, formatKoreanTime, toIsoDate } from '../composables/dateFormat'
import { useVisitWeather } from '../composables/useVisitWeather'
import { useAiCapabilities } from '../composables/useAiCapabilities'
import { useConfirm } from '../composables/useConfirm'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import { useToast } from '../composables/useToast'
import type { Visit } from '../types/api'

const props = defineProps<{ localDate: string }>()
const router = useRouter()
const route = useRoute()
const toast = useToast()
const { ask } = useConfirm()
const journal = ref<Journal | null>(null)
const visits = ref<Visit[]>([])
const form = reactive<{ title: string; body: string; mood: Mood | null }>({ title: '', body: '', mood: null })
const state = ref<'loading' | 'ready' | 'error'>('loading')
const busy = ref<'save' | 'delete' | null>(null)
const failure = ref('')
const conflict = ref(false)
/**
 * A saved journal opens read-only, like a visit; 수정 switches to the form. A day without one shows a
 * 일기 쓰기 button, and the form only opens from it (or from a link with `?write=1`).
 */
const editing = ref(false)
const editButton = ref<HTMLButtonElement | null>(null)
const writeButton = ref<HTMLButtonElement | null>(null)
const showForm = computed(() => editing.value)
let controller: AbortController | null = null

const ai = useAiCapabilities()
const drafting = ref(false)
const confirmingDraft = ref(false)
/** True once an AI draft fills the form, until the user saves or reloads. */
const draftApplied = ref(false)
/** A few words for the AI draft; on a day without visits they are all it has. */
const draftKeywords = ref('')
const canDraft = computed(() => visits.value.length > 0 || draftKeywords.value.trim() !== '')

const dirty = computed(() =>
  form.title.trim() !== (journal.value?.title ?? '') ||
  form.body.trim() !== (journal.value?.body ?? '') ||
  form.mood !== (journal.value?.mood ?? null),
)
/** Title and mood are required; the body is optional. */
const missing = computed(() => [
  ...(form.mood ? [] : ['오늘의 감정']),
  ...(form.title.trim() ? [] : ['제목']),
])
const hasContent = computed(() => missing.value.length === 0)
function fill(record: Journal | null) {
  draftApplied.value = false
  draftKeywords.value = ''
  confirmingDraft.value = false
  journal.value = record
  form.title = record?.title ?? ''
  form.body = record?.body ?? ''
  form.mood = record?.mood ?? null
}

async function load() {
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  state.value = 'loading'
  busy.value = null
  drafting.value = false
  failure.value = ''
  conflict.value = false
  const date = props.localDate
  try {
    const [day, records] = await Promise.all([
      getJournal(date, signal),
      listVisits({ from: date, to: date }, signal),
    ])
    if (signal.aborted) return
    fill(day)
    visits.value = records
    state.value = 'ready'
    void loadNeighbours(date, signal)
  } catch (error) {
    if (signal.aborted) return
    failure.value = errorMessage(error)
    state.value = 'error'
  }
}

/** The nearest earlier and later dates that have a visit or a journal (empty days are skipped). */
const neighbours = ref<{ prev: string | null; next: string | null }>({ prev: null, next: null })
function shift(date: string, days: number) {
  const [y, m, d] = date.split('-').map(Number)
  return toIsoDate(new Date(y, m - 1, d + days))
}
async function loadNeighbours(date: string, signal: AbortSignal) {
  neighbours.value = { prev: null, next: null }
  try {
    const [before, after] = await Promise.all([
      listDayPage({ order: 'newest', to: shift(date, -1), limit: 1 }, signal),
      listDayPage({ order: 'oldest', from: shift(date, 1), limit: 1 }, signal),
    ])
    if (!signal.aborted) neighbours.value = { prev: before.items[0]?.localDate ?? null, next: after.items[0]?.localDate ?? null }
  } catch {
    // Without neighbours the arrows stay disabled; the calendar still moves between days.
  }
}

const weather = useVisitWeather(() => visits.value.map((visit) => visit.id))
/** Same rule as the Days feed: the first visit with weather, at its city or district. */
const dayWeather = computed(() => {
  const found = visits.value.filter((visit) => weather.value[visit.id])
  if (!found.length) return null
  const words = (found[0].place?.address ?? '').split(/\s+/).filter(Boolean)
  const region = words[1] ?? words[0] ?? null
  const several = new Set(found.map((visit) => weather.value[visit.id].areaKey)).size > 1
  return { weather: weather.value[found[0].id], region: region && several ? `${region} 외` : region }
})

const calendarOpen = ref(false)
function goTo(date: string | null) {
  calendarOpen.value = false
  if (date && date !== props.localDate) void router.push({ name: 'day', params: { localDate: date } })
}

/** Asks before replacing text the user already wrote; never uses window.confirm. */
function askDraft() {
  if (drafting.value || busy.value || !canDraft.value) return
  if (form.title.trim() || form.body.trim()) confirmingDraft.value = true
  else void writeDraft()
}

async function writeDraft() {
  confirmingDraft.value = false
  if (drafting.value || busy.value || !controller) return
  const signal = controller.signal
  drafting.value = true
  try {
    const draft = await draftJournal(props.localDate, { mood: form.mood, keywords: draftKeywords.value }, signal)
    if (signal.aborted) return
    form.title = draft.title ?? ''
    form.body = draft.body ?? ''
    draftApplied.value = true
  } catch (error) {
    if (signal.aborted) return
    if (isApiError(error, 'NO_VISITS')) toast.show('기록이 없는 날은 키워드를 적어 주세요', 'error', 3000)
    else if (isApiError(error, 'AI_RATE_LIMITED')) toast.show('잠시 후 다시 시도해 주세요', 'error')
    else {
      if (isApiError(error, 'AI_DISABLED')) ai.value = { ...ai.value, journalDraft: false }
      toast.show(errorMessage(error), 'error', 3000)
    }
  } finally {
    if (!signal.aborted) drafting.value = false
  }
}

async function persist(action: 'save' | 'delete') {
  if (busy.value || !controller) return
  if (action === 'save' && (!dirty.value || !hasContent.value)) return
  const current = journal.value
  const date = props.localDate
  const signal = controller.signal
  if (action === 'delete' && (!current || !await ask({ title: '이날 일기를 삭제할까요?', description: '삭제한 일기는 되돌릴 수 없어요.', confirmLabel: '삭제' }))) return
  // The page may have moved to another day or started another request while the dialog was open.
  if (busy.value || signal.aborted || journal.value !== current) return
  busy.value = action
  failure.value = ''
  conflict.value = false
  try {
    if (action === 'delete' && current) {
      await deleteJournal(date, current.version, signal)
      if (signal.aborted) return
      fill(null)
      toast.show('일기를 삭제했어요.')
    } else {
      const next = await saveJournal(date, {
        version: current?.version ?? null,
        title: form.title.trim() || null,
        body: form.body.trim() || null,
        mood: form.mood,
      }, signal)
      if (signal.aborted) return
      fill(next)
      await closeEdit()
      toast.show(current ? '일기를 수정했어요.' : '일기를 저장했어요.')
    }
  } catch (error) {
    if (signal.aborted) return
    conflict.value = isApiError(error, 'VERSION_CONFLICT', 'NOT_FOUND')
    failure.value = conflict.value
      ? action === 'delete'
        ? '일기가 다른 곳에서 바뀌었어요. 최신 일기를 불러온 뒤 다시 시도해 주세요.'
        : '일기가 다른 곳에서 바뀌었어요. 작성한 내용은 화면에 남아 있어요.'
      : errorMessage(error)
  } finally {
    if (!signal.aborted) busy.value = null
  }
}

function startEdit() {
  fill(journal.value)
  failure.value = ''
  conflict.value = false
  editing.value = true
}

async function closeEdit() {
  const wasEditing = editing.value
  editing.value = false
  conflict.value = false
  if (!wasEditing) return
  await nextTick()
  ;(journal.value ? editButton.value : writeButton.value)?.focus()
}

/** Cancel: a new journal clears the form; an edit drops the changes and shows the saved journal. */
async function cancelForm() {
  const outdated = conflict.value
  fill(journal.value)
  failure.value = ''
  await closeEdit()
  if (outdated) await load()
}

async function reloadLatest() {
  if (dirty.value && !await ask({
    title: '최신 일기를 불러올까요?',
    description: '지금 작성 중인 내용은 사라져요.',
    confirmLabel: '불러오기',
  })) return
  await load()
}

const leaveMessage = '저장하지 않은 일기 내용이 있어요. 화면을 이동할까요?'
useLeaveGuard(() => dirty.value, leaveMessage)
onBeforeRouteUpdate(() => !dirty.value || window.confirm(leaveMessage))
watch(() => props.localDate, () => {
  editing.value = route.query.write === '1'
  void load()
}, { immediate: true })
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="day-nav" aria-label="날짜 이동">
    <button type="button" class="day-nav-arrow press" :disabled="!neighbours.prev" aria-label="이전 기록한 날" @click="goTo(neighbours.prev)">
      <ChevronLeft :size="22" aria-hidden="true" />
    </button>
    <div class="day-nav-title">
      <h1 class="tnum">
        <!-- The date itself opens the calendar, so the arrows stay symmetric around it. -->
        <button type="button" class="day-nav-date" aria-haspopup="dialog" @click="calendarOpen = true">
          {{ formatDayHeading(localDate) }}<ChevronDown :size="18" aria-hidden="true" /><span class="sr-only">, 날짜 고르기</span>
        </button>
      </h1>
      <WeatherLabel v-if="dayWeather" :weather="dayWeather.weather" :region="dayWeather.region" compact class="day-nav-weather" />
    </div>
    <button type="button" class="day-nav-arrow press" :disabled="!neighbours.next" aria-label="다음 기록한 날" @click="goTo(neighbours.next)">
      <ChevronRight :size="22" aria-hidden="true" />
    </button>
  </section>

  <StateMessage v-if="state === 'loading'" kind="loading" title="하루 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'error'" kind="error" title="하루 기록을 불러오지 못했어요" :description="failure" @retry="load" />

  <div v-else class="day-layout">
    <section v-if="!showForm" class="day-section" aria-labelledby="day-journal-title">
      <div class="section-bar">
        <h2 id="day-journal-title" class="section-title">일기</h2>
        <div v-if="journal" class="section-bar-actions">
          <button ref="editButton" type="button" class="button button-small" :disabled="busy !== null" @click="startEdit">수정</button>
          <button type="button" class="button button-small button-danger" :disabled="busy !== null" @click="persist('delete')">삭제</button>
        </div>
      </div>
      <p v-if="failure" class="small text-error" role="alert">
        {{ failure }}
        <button v-if="conflict" type="button" class="link-button" :disabled="busy !== null" @click="load">최신 일기 불러오기</button>
      </p>
      <JournalCard v-if="journal" :journal="journal" />
      <div v-else class="section-empty">
        <span>아직 이날 일기가 없어요.</span>
        <button ref="writeButton" type="button" class="button button-small button-primary" @click="startEdit">일기 쓰기</button>
      </div>
    </section>

    <section v-else class="day-section" aria-labelledby="day-journal-form-title">
    <h2 id="day-journal-form-title" class="section-title">{{ journal ? '일기 수정' : '일기 쓰기' }}</h2>
    <form class="panel journal" :aria-busy="busy !== null" @submit.prevent="persist('save')">
      <fieldset :disabled="busy !== null || drafting" class="journal-fields">
        <fieldset class="mood-group">
          <legend class="journal-label">오늘의 감정 <em class="optional">필수</em></legend>
          <div class="moods">
            <label v-for="mood in MOODS" :key="mood.value" class="mood-choice">
              <input v-model="form.mood" type="radio" name="journal-mood" :value="mood.value" />
              <span><span aria-hidden="true">{{ mood.icon }}</span> {{ mood.label }}</span>
            </label>
          </div>
        </fieldset>
        <div v-if="ai.journalDraft" class="ai-draft" role="group" aria-labelledby="ai-draft-title">
          <p id="ai-draft-title" class="ai-draft-title"><Sparkles :size="15" aria-hidden="true" /> AI로 짧게 쓰기</p>
          <div v-if="confirmingDraft" class="ai-draft-row">
            <span class="ai-draft-ask">지금 쓴 내용을 바꿀까요?</span>
            <button type="button" class="button button-small" @click="confirmingDraft = false">취소</button>
            <button type="button" class="button button-small button-primary" @click="writeDraft">바꾸기</button>
          </div>
          <!-- Inside the journal form, so Enter here asks for a draft instead of saving. -->
          <div v-else class="ai-draft-row">
            <input v-model="draftKeywords" class="ai-draft-input" maxlength="50" aria-label="초안 키워드" @keydown.enter.prevent="askDraft"
              :placeholder="visits.length ? '더할 키워드 (선택)' : '키워드 (예: 감기, 집콕)'" />
            <button type="button" class="button button-small button-primary" :disabled="drafting || !canDraft" :aria-busy="drafting" @click="askDraft">
              {{ drafting ? '쓰는 중…' : '만들기' }}
            </button>
          </div>
          <p v-if="draftApplied" class="ai-draft-hint" role="status">AI가 쓴 초안이에요. 저장 전에 고쳐 주세요.</p>
          <p v-else-if="visits.length" class="ai-draft-hint">그날 장소·메모·사진 설명과 키워드를 AI(Gemini)에 보내요. 동행인 이름은 보내지 않아요.</p>
          <p v-else class="ai-draft-hint">기록이 없는 날이라 감정과 키워드만 AI(Gemini)에 보내요.</p>
        </div>
        <label class="field">
          <span>제목 <em class="optional">필수</em></span>
          <input v-model="form.title" maxlength="100" required />
        </label>
        <label class="field">
          <span>내용</span>
          <textarea v-model="form.body" rows="6" maxlength="4000" placeholder="기억하고 싶은 장면이나 마음을 적어 보세요."></textarea>
        </label>
      </fieldset>
      <div v-if="conflict" class="notice" data-kind="error" role="alert">
        <span>
          {{ failure }}
          <button type="button" class="link-button" :disabled="busy !== null" @click="reloadLatest">최신 일기 불러오기</button>
        </span>
      </div>
      <p v-else-if="failure" class="small text-error" role="alert">{{ failure }}</p>
      <p v-if="missing.length" class="small muted">저장하려면 {{ missing.join(', ') }}이 필요해요.</p>
      <div class="form-actions">
        <button type="button" class="button" :disabled="busy !== null" @click="cancelForm">취소</button>
        <button type="submit" class="button button-primary" :disabled="!dirty || !hasContent || busy !== null || drafting">
          {{ busy === 'save' ? '저장 중…' : journal ? '수정' : '저장' }}
        </button>
      </div>
    </form>
    </section>

    <section class="day-section" aria-labelledby="day-visits-title">
      <h2 id="day-visits-title" class="section-title">기록 <span class="count tnum">{{ visits.length }}</span></h2>
      <ul v-if="visits.length" class="cell-list">
        <li v-for="visit in visits" :key="visit.id">
          <DayVisitRow :to="`/visits/${visit.id}`" :cover="visit.photos[0]?.thumbnailUrl ?? null" :title="visit.place?.name ?? null"
            :sub="`${formatKoreanTime(visit.localTime)} · 사진 ${visit.photos.length}장`" :note="visit.note" :rating="visit.rating" />
        </li>
      </ul>
      <div v-else class="section-empty">
        <span>이날 남긴 기록이 없어요.</span>
        <RouterLink to="/upload" class="button button-small">기록 남기기</RouterLink>
      </div>
    </section>
  </div>

  <BottomSheet v-model:open="calendarOpen" title="날짜로 가기" description="기록이나 일기가 있는 날을 골라 보세요.">
    <VisitCalendar hide-today :selected="localDate" @select="goTo" />
  </BottomSheet>
</template>

<style scoped>
.day-layout { display: grid; gap: 1rem; align-items: start; }
.day-layout > * { min-width: 0; margin-bottom: 0; }
.day-nav { display: flex; align-items: center; gap: 4px; margin: 4px 0 14px; }
.day-nav-title { flex: 1; min-width: 0; text-align: center; }
.day-nav-title h1 { margin: 0; font-size: 20px; }
.day-nav-date {
  display: inline-flex; align-items: center; gap: 2px; padding: 2px 4px; border: 0; border-radius: 8px;
  background: none; color: inherit; font: inherit; cursor: pointer;
}
.day-nav-date svg { color: var(--text-3); }
.day-nav-weather { display: block; margin-top: 2px; color: var(--text-3); font-size: 13px; }
.day-nav-arrow {
  flex: none; display: grid; place-items: center; width: 40px; height: 40px; border: 0; border-radius: 12px;
  background: var(--card); color: var(--text); cursor: pointer;
}
.day-nav-arrow:disabled { color: var(--text-3); opacity: .4; cursor: default; }
.day-section > .text-error { margin: 0 2px 8px; }
.moods { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: .4rem; }
.journal-fields, .mood-group { border: 0; padding: 0; margin: 0; min-width: 0; }
.mood-group { margin: 0; }
.mood-group legend { padding: 0; margin-bottom: 8px; }
/* Same label style as the 제목·내용 fields below. */
.journal-label { color: var(--text-2); font-size: 14px; font-weight: 600; }
.mood-choice { position: relative; }
.mood-choice input { position: absolute; opacity: 0; }
.mood-choice > span { display: inline-flex; align-items: center; gap: .3rem; min-height: 44px; padding: .35rem .9rem; border: 0; border-radius: 999px; background: var(--fill); color: var(--text-2); font-weight: 600; cursor: pointer; transition: transform .12s; }
.mood-choice input:checked + span { background: var(--text); color: #fff; }
.mood-choice input:focus-visible + span { outline: 2px solid currentColor; outline-offset: 2px; }
.moods .mood-choice > span { width: 100%; flex-direction: column; justify-content: center; gap: 2px; padding: .55rem .25rem; border-radius: 16px; font-size: 13px; }
.moods .mood-choice > span > span { font-size: 24px; line-height: 1.1; }
.ai-draft { display: grid; gap: 8px; margin: 20px 0 0; padding: 12px 14px 12px; border-radius: 14px; background: var(--primary-soft); }
.ai-draft-title { display: flex; align-items: center; gap: 5px; margin: 0; color: var(--primary); font-size: 14px; font-weight: 700; }
.ai-draft-row { display: flex; align-items: center; gap: 6px; margin: 0; }
.ai-draft-input { flex: 1; min-width: 0; min-height: 38px; padding: 0 12px; border: 0; border-radius: 10px; background: var(--card); font: inherit; font-size: 14px; }
.ai-draft-row .button { flex: none; min-height: 38px; }
.ai-draft-ask { flex: 1; color: var(--text); font-size: 14px; font-weight: 600; }
.ai-draft-hint { margin: 0; color: var(--text-3); font-size: 12px; line-height: 1.45; }
</style>
