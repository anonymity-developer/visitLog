<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { onBeforeRouteUpdate, useRouter } from 'vue-router'
import { draftJournal } from '../api/ai'
import { errorMessage, isApiError } from '../api/client'
import { deleteJournal, getJournal, MOODS, moodFor, saveJournal, type Journal, type Mood } from '../api/journals'
import { listVisits } from '../api/visits'
import DayPhotoCarousel from '../components/DayPhotoCarousel.vue'
import StateMessage from '../components/StateMessage.vue'
import { formatDayHeading } from '../composables/useDateFilter'
import { useAiCapabilities } from '../composables/useAiCapabilities'
import { useConfirm } from '../composables/useConfirm'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import { useToast } from '../composables/useToast'
import type { Visit } from '../types/api'

const props = defineProps<{ localDate: string }>()
const router = useRouter()
const toast = useToast()
const { ask } = useConfirm()
const selectedDate = ref(props.localDate)
const journal = ref<Journal | null>(null)
const visits = ref<Visit[]>([])
const form = reactive<{ title: string; body: string; mood: Mood | null }>({ title: '', body: '', mood: null })
const state = ref<'loading' | 'ready' | 'error'>('loading')
const busy = ref<'save' | 'delete' | null>(null)
const failure = ref('')
const conflict = ref(false)
/** A saved journal opens read-only, like a visit; 수정 switches to the form. */
const editing = ref(false)
const editButton = ref<HTMLButtonElement | null>(null)
const showForm = computed(() => !journal.value || editing.value)
const savedMood = computed(() => moodFor(journal.value?.mood) ?? null)
let controller: AbortController | null = null

const ai = useAiCapabilities()
const drafting = ref(false)
const confirmingDraft = ref(false)
/** True once an AI draft fills the form, until the user saves or reloads. */
const draftApplied = ref(false)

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
  } catch (error) {
    if (signal.aborted) return
    failure.value = errorMessage(error)
    state.value = 'error'
  }
}

/** Asks before replacing text the user already wrote; never uses window.confirm. */
function askDraft() {
  if (drafting.value || busy.value) return
  if (form.title.trim() || form.body.trim()) confirmingDraft.value = true
  else void writeDraft()
}

async function writeDraft() {
  confirmingDraft.value = false
  if (drafting.value || busy.value || !controller) return
  const signal = controller.signal
  drafting.value = true
  try {
    const draft = await draftJournal(props.localDate, signal)
    if (signal.aborted) return
    form.title = draft.title ?? ''
    form.body = draft.body ?? ''
    draftApplied.value = true
  } catch (error) {
    if (signal.aborted) return
    if (isApiError(error, 'NO_VISITS')) toast.show('이 날 확정한 방문이 없어서 초안을 만들 수 없어요', 'error', 3000)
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
  editButton.value?.focus()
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

async function openDate() {
  if (!selectedDate.value || selectedDate.value === props.localDate) return
  const failure = await router.push({ name: 'day', params: { localDate: selectedDate.value } })
  if (failure) selectedDate.value = props.localDate
}

const leaveMessage = '저장하지 않은 일기 내용이 있어요. 화면을 이동할까요?'
useLeaveGuard(() => dirty.value, leaveMessage)
onBeforeRouteUpdate(() => !dirty.value || window.confirm(leaveMessage))
watch(() => props.localDate, (date) => {
  selectedDate.value = date
  editing.value = false
  void load()
}, { immediate: true })
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <section class="page-head day-head">
    <h1>{{ formatDayHeading(localDate) }}</h1>
    <form class="day-date" @submit.prevent="openDate">
      <label for="day-date" class="sr-only">다른 날짜</label>
      <input id="day-date" v-model="selectedDate" type="date" min="1000-01-01" max="9999-12-31" required />
      <button type="submit" class="button" :disabled="!selectedDate || selectedDate === localDate || busy !== null">
        날짜 열기
      </button>
    </form>
  </section>

  <StateMessage v-if="state === 'loading'" kind="loading" title="하루 기록을 불러오는 중이에요" />
  <StateMessage v-else-if="state === 'error'" kind="error" title="하루 기록을 불러오지 못했어요" :description="failure" @retry="load" />

  <div v-else class="day-layout">
    <DayPhotoCarousel :visits="visits" />
    <section v-if="journal && !showForm" class="panel">
      <div class="form-head">
        <h2 class="panel-title">일기 내용</h2>
        <div class="form-head-actions">
          <button ref="editButton" type="button" class="button button-small" :disabled="busy !== null" @click="startEdit">수정</button>
          <button type="button" class="button button-small button-danger" :disabled="busy !== null" @click="persist('delete')">삭제</button>
        </div>
      </div>
      <p v-if="failure" class="small text-error" role="alert">
        {{ failure }}
        <button v-if="conflict" type="button" class="link-button" :disabled="busy !== null" @click="load">최신 일기 불러오기</button>
      </p>
      <dl class="draft-summary">
        <div v-if="savedMood">
          <dt>오늘의 감정</dt>
          <dd><span aria-hidden="true">{{ savedMood.icon }}</span> {{ savedMood.label }}</dd>
        </div>
        <div v-if="journal.title">
          <dt>제목</dt>
          <dd>{{ journal.title }}</dd>
        </div>
        <div v-if="journal.body">
          <dt>내용</dt>
          <dd class="pre-line">{{ journal.body }}</dd>
        </div>
      </dl>
    </section>

    <form v-else class="panel journal" :aria-busy="busy !== null" @submit.prevent="persist('save')">
      <div class="form-head">
        <h2 class="panel-title">{{ journal ? '일기 수정' : '일기 쓰기' }}</h2>
      </div>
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
        <div v-if="ai.journalDraft" class="ai-draft">
          <div v-if="confirmingDraft" class="ai-draft-confirm" role="group" aria-label="초안으로 바꾸기 확인">
            <span>지금 쓴 내용을 초안으로 바꿀까요?</span>
            <span class="ai-draft-confirm-actions">
              <button type="button" class="button button-small button-primary" @click="writeDraft">바꾸기</button>
              <button type="button" class="button button-small" @click="confirmingDraft = false">취소</button>
            </span>
          </div>
          <button v-else type="button" class="button button-small button-tonal" :disabled="drafting" :aria-busy="drafting" @click="askDraft">
            <span aria-hidden="true">✨</span> {{ drafting ? '초안을 쓰는 중…' : '방문 기록으로 초안 쓰기' }}
          </button>
          <p v-if="draftApplied" class="ai-draft-hint" role="status">AI가 쓴 초안이에요. 저장 전에 고쳐 주세요.</p>
          <p v-else class="ai-draft-hint">장소명·메모·시각을 AI(Gemini)에 보내요. 동행인 이름은 보내지 않아요.</p>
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
        <button type="button" class="button" :disabled="(!journal && !dirty) || busy !== null" @click="cancelForm">취소</button>
        <button type="submit" class="button button-primary" :disabled="!dirty || !hasContent || busy !== null || drafting">
          {{ busy === 'save' ? '저장 중…' : journal ? '수정' : '저장' }}
        </button>
      </div>
    </form>

  </div>
</template>

<style scoped>
.day-layout { display: grid; gap: 1rem; align-items: start; }
.day-layout > * { min-width: 0; margin-bottom: 0; }
.day-head { display: block; }
.day-head h1 { margin: 0 0 12px; }
.day-date { display: flex; gap: 8px; align-items: center; }
.day-date input { flex: 1; min-width: 0; max-width: 240px; padding: 0 14px; min-height: 44px; }
.day-date .button { flex: none; }
.moods { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: .4rem; }
.journal-fields, .mood-group { border: 0; padding: 0; margin: 0; min-width: 0; }
.mood-group { margin: 20px 0 0; }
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
.ai-draft { display: grid; gap: 6px; justify-items: start; margin-bottom: 1rem; }
.ai-draft-confirm { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px 12px; width: 100%; padding: 12px 14px; border-radius: 14px; background: var(--primary-soft); color: var(--text); font-size: 14px; font-weight: 600; }
.ai-draft-confirm-actions { display: inline-flex; gap: 6px; }
.ai-draft-hint { margin: 0; color: var(--text-3); font-size: 13px; }
</style>
