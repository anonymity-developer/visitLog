<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { onBeforeRouteUpdate, RouterLink } from 'vue-router'
import { errorMessage, isApiError, isConflict } from '../api/client'
import { confirmDraft, deleteDraft, updateDraft } from '../api/drafts'
import { listPlaces } from '../api/places'
import { createDraft, getUploadBatch, listDrafts, movePhotos, startAnalysis } from '../api/uploads'
import DraftCard from '../components/DraftCard.vue'
import NoticeBar from '../components/NoticeBar.vue'
import StateMessage from '../components/StateMessage.vue'
import { ANALYSIS_POLL_MS, analysisStatusLabel, isAnalysisActive } from '../composables/analysisStatus'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import type { Draft, Place, UploadBatch } from '../types/api'
import type { DraftFields, Notice } from '../types/ui'

const props = defineProps<{ batchId: number }>()

type LoadState = 'loading' | 'ready' | 'not-found' | 'error'

const state = ref<LoadState>('loading')
const loadError = ref('')
const batch = ref<UploadBatch | null>(null)
const drafts = ref<Draft[]>([])
const places = ref<Place[]>([])
const placesError = ref(false)
const notice = ref<Notice | null>(null)
const analysisError = ref('')
const analysisStarting = ref(false)
const requests = new AbortController()
let pollingTimer: number | undefined
const readingBatch = ref(false)

const selected = ref<Set<number>>(new Set())
const busyIds = ref<Set<number>>(new Set())
const moving = ref(false)
const dirtyIds = ref<Set<number>>(new Set())
// Bumping a draft's token remounts its card, discarding stale local edits after a conflict.
const resetTokens = ref<Record<number, number>>({})
const moveTarget = ref<number | ''>('')

const openDrafts = computed(() => drafts.value.filter((draft) => draft.status === 'OPEN'))
// Deleting a visit removes its draft and photos, so a batch can end up with nothing left.
const hasPhotos = computed(() => drafts.value.some((draft) => draft.photos.length > 0))
const confirmedCount = computed(() => drafts.value.length - openDrafts.value.length)
const analysisActive = computed(() => batch.value !== null && isAnalysisActive(batch.value.status))

function setOf(ids: Iterable<number>): Set<number> {
  return new Set(ids)
}

function withId(set: Set<number>, id: number, on: boolean): Set<number> {
  const next = setOf(set)
  if (on) next.add(id)
  else next.delete(id)
  return next
}

async function loadAll() {
  state.value = drafts.value.length ? state.value : 'loading'
  try {
    const batchResult = await getUploadBatch(props.batchId, requests.signal)
    drafts.value = batchResult.editable ? await listDrafts(props.batchId, requests.signal) : []
    batch.value = batchResult
    state.value = 'ready'
  } catch (error) {
    if (requests.signal.aborted) return
    if (isApiError(error, 'NOT_FOUND')) state.value = 'not-found'
    else {
      loadError.value = errorMessage(error)
      state.value = 'error'
    }
  }
}

async function loadPlaces() {
  try {
    places.value = await listPlaces()
    placesError.value = false
  } catch {
    placesError.value = true
  }
}

async function reloadDrafts() {
  try {
    drafts.value = await listDrafts(props.batchId, requests.signal)
    void refreshBatch()
    const photoIdsInOpen = new Set(openDrafts.value.flatMap((draft) => draft.photos.map((photo) => photo.id)))
    selected.value = setOf([...selected.value].filter((id) => photoIdsInOpen.has(id)))
    // A draft can disappear with its deleted visit; its edits must not keep the leave warning on.
    const openIds = new Set(openDrafts.value.map((draft) => draft.id))
    dirtyIds.value = setOf([...dirtyIds.value].filter((id) => openIds.has(id)))
  } catch (error) {
    if (requests.signal.aborted) return
    if (isApiError(error, 'NOT_FOUND')) state.value = 'not-found'
    else notice.value = { kind: 'error', text: `최신 내용을 불러오지 못했어요. ${errorMessage(error)}` }
  }
}

function replaceDraft(next: Draft) {
  drafts.value = drafts.value.map((draft) => (draft.id === next.id ? next : draft))
}

function resetCard(draftId: number) {
  resetTokens.value = { ...resetTokens.value, [draftId]: (resetTokens.value[draftId] ?? 0) + 1 }
  dirtyIds.value = withId(dirtyIds.value, draftId, false)
}

/** Shared failure handling: 409 conflicts and 404 reload the batch; other errors only show a message. */
async function handleFailure(error: unknown, draftIds: number[]) {
  if (isConflict(error)) {
    notice.value = { kind: 'error', text: errorMessage(error) }
    draftIds.forEach(resetCard)
    selected.value = new Set()
    await reloadDrafts()
  } else if (isApiError(error, 'NOT_FOUND')) {
    notice.value = { kind: 'error', text: errorMessage(error) }
    await reloadDrafts()
  } else {
    notice.value = { kind: 'error', text: errorMessage(error) }
  }
}

async function withBusy(draftIds: number[], task: () => Promise<void>) {
  for (const id of draftIds) busyIds.value = withId(busyIds.value, id, true)
  try {
    await task()
  } finally {
    for (const id of draftIds) busyIds.value = withId(busyIds.value, id, false)
  }
}

function togglePhoto(photoId: number) {
  selected.value = withId(selected.value, photoId, !selected.value.has(photoId))
}

function movableInto(draft: Draft): number[] {
  const inTarget = new Set(draft.photos.map((photo) => photo.id))
  return [...selected.value].filter((id) => !inTarget.has(id))
}

async function moveTo(target: Draft) {
  const photoIds = movableInto(target)
  if (photoIds.length === 0 || moving.value) return
  const sources = openDrafts.value.filter((draft) => draft.photos.some((photo) => photoIds.includes(photo.id)))
  const involved = [target.id, ...sources.map((draft) => draft.id)]
  moving.value = true
  await withBusy(involved, async () => {
    try {
      drafts.value = await movePhotos(props.batchId, { photoIds, targetDraftId: target.id, targetVersion: target.version })
      selected.value = new Set()
      moveTarget.value = ''
      notice.value = { kind: 'success', text: `사진 ${photoIds.length}장을 옮겼어요.` }
      void refreshBatch()
    } catch (error) {
      await handleFailure(error, [])
    }
  })
  moving.value = false
}

function moveToSelectedTarget() {
  const target = drafts.value.find((draft) => draft.id === moveTarget.value)
  if (target) void moveTo(target)
}

async function addDraft(): Promise<Draft | null> {
  try {
    const created = await createDraft(props.batchId)
    drafts.value = [...drafts.value, created]
    void refreshBatch()
    return created
  } catch (error) {
    await handleFailure(error, [])
    return null
  }
}

async function splitIntoNewDraft() {
  if (selected.value.size === 0 || moving.value) return
  moving.value = true
  const created = await addDraft()
  moving.value = false
  if (created) await moveTo(created)
}

async function applyBatch(next: UploadBatch) {
  if (next.editable && !batch.value?.editable) {
    drafts.value = await listDrafts(props.batchId, requests.signal)
  }
  batch.value = next
}

async function refreshBatch() {
  if (readingBatch.value || analysisStarting.value) return
  readingBatch.value = true
  try {
    const next = await getUploadBatch(props.batchId, requests.signal)
    if (batch.value && next.revision < batch.value.revision) return
    await applyBatch(next)
    analysisError.value = ''
  } catch (error) {
    if (requests.signal.aborted) return
    if (isApiError(error, 'NOT_FOUND')) state.value = 'not-found'
    else analysisError.value = errorMessage(error)
  } finally {
    readingBatch.value = false
  }
}

async function requestAnalysis() {
  if (analysisStarting.value || readingBatch.value || analysisActive.value) return
  analysisStarting.value = true
  analysisError.value = ''
  try {
    await applyBatch(await startAnalysis(props.batchId, requests.signal))
  } catch (error) {
    if (requests.signal.aborted) return
    if (isApiError(error, 'NOT_FOUND')) state.value = 'not-found'
    else if (isApiError(error) && error.status === 409) {
      analysisStarting.value = false
      await refreshBatch()
    } else analysisError.value = errorMessage(error)
  } finally {
    analysisStarting.value = false
  }
}

// baseVersion comes from the card: the version its edits started from, not the latest loaded one.
async function save(draft: Draft, fields: DraftFields, baseVersion: number) {
  await withBusy([draft.id], async () => {
    try {
      replaceDraft(await updateDraft(draft.id, { version: baseVersion, ...fields }))
      notice.value = { kind: 'success', text: '초안을 저장했어요.' }
    } catch (error) {
      await handleFailure(error, [draft.id])
    }
  })
}

async function confirm(draft: Draft, fields: DraftFields | null, baseVersion: number) {
  await withBusy([draft.id], async () => {
    try {
      let version = baseVersion
      if (fields) {
        const saved = await updateDraft(draft.id, { version, ...fields })
        replaceDraft(saved)
        version = saved.version
      }
      const { status } = await confirmDraft(draft.id, { version })
      notice.value = {
        kind: 'success',
        text: status === 200 ? '이미 확정된 초안이라 기존 방문을 그대로 두었어요.' : '방문으로 확정했어요. 타임라인과 지도에서 볼 수 있어요.',
      }
      await reloadDrafts()
    } catch (error) {
      await handleFailure(error, [draft.id])
    }
  })
}

async function remove(draft: Draft) {
  await withBusy([draft.id], async () => {
    try {
      await deleteDraft(draft.id)
      drafts.value = drafts.value.filter((item) => item.id !== draft.id)
      dirtyIds.value = withId(dirtyIds.value, draft.id, false)
      void refreshBatch()
    } catch (error) {
      if (isApiError(error, 'VALIDATION')) {
        notice.value = { kind: 'error', text: '사진이 남아 있는 초안은 삭제할 수 없어요. 최신 내용을 다시 불러왔어요.' }
        await reloadDrafts()
      } else await handleFailure(error, [draft.id])
    }
  })
}

function onPlaceCreated(place: Place) {
  places.value = [...places.value.filter((item) => item.id !== place.id), place].sort((a, b) => a.name.localeCompare(b.name, 'ko'))
}

function onDirtyChange(draftId: number, dirty: boolean) {
  dirtyIds.value = withId(dirtyIds.value, draftId, dirty)
}

const leaveMessage = '저장하지 않은 초안 변경이 있어요. 이 화면을 떠날까요?'
useLeaveGuard(() => dirtyIds.value.size > 0, leaveMessage)
onBeforeRouteUpdate((to, from) => to.path === from.path || dirtyIds.value.size === 0 || window.confirm(leaveMessage))

onMounted(() => {
  void loadAll()
  void loadPlaces()
  pollingTimer = window.setInterval(() => {
    if (state.value === 'ready' && analysisActive.value) void refreshBatch()
  }, ANALYSIS_POLL_MS)
})

onBeforeUnmount(() => {
  window.clearInterval(pollingTimer)
  requests.abort()
})
</script>

<template>
  <section class="page-head">
    <p class="crumb"><RouterLink to="/upload">사진 올리기</RouterLink> / 업로드 #{{ batchId }}</p>
    <h1>방문 초안</h1>
    <p v-if="batch?.editable">
      사진 {{ batch.photoCount }}장 · 초안 {{ drafts.length }}개 (확정 {{ confirmedCount }}, 편집 중 {{ openDrafts.length }})
    </p>
    <p v-if="hasPhotos" class="muted">
      묶음이 맞지 않으면 사진을 골라 다른 초안으로 옮기거나 새 초안으로 나누세요. 날짜나 장소를 몰라도 확정할 수 있어요.
    </p>
  </section>

  <StateMessage v-if="state === 'loading'" kind="loading" title="초안을 불러오는 중이에요" />
  <StateMessage
    v-else-if="state === 'not-found'"
    kind="empty"
    title="업로드를 찾을 수 없어요"
    description="삭제됐거나 다른 사용자의 업로드일 수 있어요. 오른쪽 위 사용자를 확인해 주세요."
  >
    <RouterLink to="/upload" class="button">사진 올리기로</RouterLink>
  </StateMessage>
  <StateMessage v-else-if="state === 'error'" kind="error" title="초안을 불러오지 못했어요" :description="loadError" @retry="loadAll" />

  <template v-else>
    <section v-if="batch && (batch.photoCount > 0 || !batch.editable)" class="panel" aria-labelledby="analysis-title">
      <h2 id="analysis-title" class="panel-title">사진 분석</h2>
      <div role="status">
        <strong>{{ analysisStatusLabel[batch.status] }}</strong>
        <p v-if="analysisActive">
          {{ batch.processedPhotoCount }} / {{ batch.photoCount }}장 처리
          <template v-if="batch.attempts > 1"> · {{ batch.attempts }}번째 시도</template>
        </p>
        <p v-else-if="batch.status === 'FAILED'">분석을 마치지 못했어요. 다시 시도해 주세요.</p>
        <p v-else-if="batch.proposedDraftCount > 0">재분석에서 사진 묶음 {{ batch.proposedDraftCount }}개를 제안했어요.</p>
      </div>
      <progress
        v-if="analysisActive && batch.photoCount > 0"
        class="analysis-progress"
        :value="batch.processedPhotoCount"
        :max="batch.photoCount"
        aria-label="분석한 사진"
      />
      <p v-if="!batch.editable && analysisActive" class="muted">첫 분석이 끝나면 초안을 편집할 수 있어요.</p>
      <div v-if="!analysisActive || analysisError" class="actions">
        <button
          v-if="!analysisActive && batch.photoCount > 0"
          type="button"
          class="button"
          :disabled="analysisStarting || readingBatch"
          @click="requestAnalysis"
        >
          {{ analysisStarting ? '요청 중…' : batch.status === 'FAILED' ? '분석 다시 시도' : '재분석' }}
        </button>
        <button v-if="analysisError" type="button" class="link-button" @click="refreshBatch">상태 다시 확인</button>
      </div>
      <p v-if="analysisError" class="small text-error" role="alert">{{ analysisError }}</p>
    </section>
  </template>

  <template v-if="state === 'ready' && batch?.editable">
    <NoticeBar :notice="notice" @close="notice = null" />
    <p v-if="placesError" class="small text-error">
      장소 목록을 불러오지 못했어요.
      <button type="button" class="link-button" @click="loadPlaces">다시 불러오기</button>
    </p>

    <div v-if="selected.size > 0" class="selection-bar" role="region" aria-label="선택한 사진 이동">
      <strong>{{ selected.size }}장 선택됨</strong>
      <label class="field field-inline">
        <span class="sr-only">옮길 초안</span>
        <select v-model="moveTarget" :disabled="moving">
          <option value="">옮길 초안 고르기</option>
          <option
            v-for="draft in openDrafts"
            :key="draft.id"
            :value="draft.id"
            :disabled="movableInto(draft).length === 0"
          >
            초안 {{ drafts.indexOf(draft) + 1 }} (사진 {{ draft.photos.length }}장)
          </option>
        </select>
      </label>
      <button type="button" class="button button-small button-primary" :disabled="moveTarget === '' || moving" @click="moveToSelectedTarget">
        이동
      </button>
      <button type="button" class="button button-small" :disabled="moving" @click="splitIntoNewDraft">새 초안으로 분리</button>
      <button type="button" class="link-button" :disabled="moving" @click="selected = new Set()">선택 해제</button>
    </div>

    <StateMessage
      v-if="drafts.length === 0"
      kind="empty"
      title="남은 초안이 없어요"
      description="방문을 삭제하면 사진과 원본 초안도 함께 지워져요. 다시 기록하려면 사진을 새로 올려 주세요."
    >
      <RouterLink to="/upload" class="button">사진 올리기</RouterLink>
    </StateMessage>

    <div class="draft-list">
      <DraftCard
        v-for="(draft, index) in drafts"
        :key="`${draft.id}-${resetTokens[draft.id] ?? 0}`"
        :draft="draft"
        :index="index"
        :places="places"
        :selected-ids="selected"
        :movable-count="draft.status === 'OPEN' ? movableInto(draft).length : 0"
        :busy="busyIds.has(draft.id) || moving"
        @toggle-photo="togglePhoto"
        @move-here="moveTo(draft)"
        @save="(fields, version) => save(draft, fields, version)"
        @confirm="(fields, version) => confirm(draft, fields, version)"
        @delete="remove(draft)"
        @place-created="onPlaceCreated"
        @dirty-change="onDirtyChange(draft.id, $event)"
      />
    </div>

    <div v-if="hasPhotos" class="actions">
      <button type="button" class="button" :disabled="moving" @click="addDraft">새 초안 만들기</button>
      <RouterLink v-if="confirmedCount > 0" to="/timeline" class="button">타임라인 보기</RouterLink>
    </div>
  </template>
</template>
