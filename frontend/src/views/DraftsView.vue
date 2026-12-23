<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteUpdate, RouterLink } from 'vue-router'
import { errorMessage, isApiError, isConflict } from '../api/client'
import { confirmDraft, deleteDraft, updateDraft } from '../api/drafts'
import { getPlaceDetail } from '../api/lists'
import { listPlaces } from '../api/places'
import { batchPlace } from '../composables/visitPlan'
import { createDraft, deleteUploadPhoto, getUploadBatch, listDrafts, listUploadPhotos, movePhotos, startAnalysis, uploadPhotos } from '../api/uploads'
import PhotoThumb from '../components/PhotoThumb.vue'
import DraftCard from '../components/DraftCard.vue'
import NoticeBar from '../components/NoticeBar.vue'
import StateMessage from '../components/StateMessage.vue'
import { ANALYSIS_POLL_MS, analysisStatusLabel, isAnalysisActive } from '../composables/analysisStatus'
import { draftSummary, draftTitle } from '../composables/draftLabel'
import { useConfirm } from '../composables/useConfirm'
import { useLeaveGuard } from '../composables/useLeaveGuard'
import { useToast } from '../composables/useToast'
import { ACCEPT_ATTR, MAX_FILE_BYTES, MAX_FILES } from '../composables/uploadLimits'
import type { Draft, Photo, Place, UploadBatch } from '../types/api'
import type { DraftFields, Notice } from '../types/ui'

const props = defineProps<{ batchId: number }>()
/** Place picked with "다녀왔어요" before this upload, offered on each draft. */
const suggestedPlace = batchPlace(props.batchId)
const toast = useToast()
const { ask } = useConfirm()

type LoadState = 'loading' | 'ready' | 'not-found' | 'error'

const state = ref<LoadState>('loading')
const loadError = ref('')
const batch = ref<UploadBatch | null>(null)
const drafts = ref<Draft[]>([])
const places = ref<Place[]>([])
const batchPhotos = ref<Photo[]>([])
const ungroupedPhotos = computed(() => {
  const assigned = new Set(drafts.value.flatMap((draft) => draft.photos.map((photo) => photo.id)))
  return batchPhotos.value.filter((photo) => !assigned.has(photo.id))
})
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
const changingPhotos = ref(false)
const activeDraftId = ref<number>()
const draftStrip = ref<HTMLElement>()
const controlsBusy = computed(() => moving.value || changingPhotos.value)
let appendController: AbortController | undefined
const dirtyIds = ref<Set<number>>(new Set())
// Bumping a draft's token remounts its card, discarding stale local edits after a conflict.
const resetTokens = ref<Record<number, number>>({})

const openDrafts = computed(() => drafts.value.filter((draft) => draft.status === 'OPEN'))
// Deleting a visit removes its draft and photos, so a batch can end up with nothing left.
const hasPhotos = computed(() => drafts.value.some((draft) => draft.photos.length > 0))
const confirmedCount = computed(() => drafts.value.length - openDrafts.value.length)
const analysisActive = computed(() => batch.value !== null && isAnalysisActive(batch.value.status))

watch(drafts, (items) => {
  if (!items.some((draft) => draft.id === activeDraftId.value)) {
    activeDraftId.value = (items.find((draft) => draft.status === 'OPEN') ?? items[0])?.id
  }
})

function showDraft(id: number) {
  activeDraftId.value = id
  const button = draftStrip.value?.querySelector<HTMLButtonElement>(`[data-draft="${id}"]`)
  if (button && draftStrip.value) {
    const strip = draftStrip.value
    strip.scrollTo({ left: button.offsetLeft - (strip.clientWidth - button.offsetWidth) / 2 })
  }
}

const activeIndex = computed(() => Math.max(0, drafts.value.findIndex((draft) => draft.id === activeDraftId.value)))
let swipeStart: { x: number; y: number } | null = null

function onSwipeStart(event: TouchEvent) {
  const target = event.target as HTMLElement
  // Text fields, pickers and the photo row keep their own gestures.
  swipeStart = event.touches.length === 1 && !target.closest('input, textarea, select, .draft-photos')
    ? { x: event.touches[0].clientX, y: event.touches[0].clientY }
    : null
}

function onSwipeEnd(event: TouchEvent) {
  if (!swipeStart) return
  const dx = event.changedTouches[0].clientX - swipeStart.x
  const dy = event.changedTouches[0].clientY - swipeStart.y
  swipeStart = null
  if (Math.abs(dx) < 60 || Math.abs(dx) < Math.abs(dy) * 1.5) return
  const next = drafts.value[activeIndex.value + (dx < 0 ? 1 : -1)]
  if (next) showDraft(next.id)
}

async function appendPhotos(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length || controlsBusy.value || analysisActive.value) return
  const room = MAX_FILES - batchPhotos.value.length
  if (files.length > room || files.some((file) => file.size > MAX_FILE_BYTES)) {
    notice.value = {
      kind: 'error',
      text: room > 0
        ? `한 번에 올릴 수 있는 사진은 ${MAX_FILES}장까지예요. ${room}장 이하, 장당 10MB 이하로 골라 주세요.`
        : `한 번에 올릴 수 있는 사진은 ${MAX_FILES}장까지예요. 더 올리려면 사진 올리기에서 새로 올려 주세요.`,
    }
    return
  }
  changingPhotos.value = true
  appendController = new AbortController()
  try {
    const { data } = await uploadPhotos(files, {
      batchId: props.batchId,
      signal: appendController.signal,
    })
    if (data.rejected.length) {
      notice.value = {
        kind: 'info',
        text: `사진 ${data.accepted.length}장을 추가했어요. 올리지 못한 파일 ${data.rejected.map((file) => file.fileName).join(', ')}`,
      }
    } else toast.show(`사진 ${data.accepted.length}장을 추가했어요.`)
    await applyBatch(await getUploadBatch(props.batchId, requests.signal))
    if (!analysisActive.value && batch.value?.editable) await reloadDrafts()
  } catch (error) {
    if (!requests.signal.aborted) await handleFailure(error, [])
  } finally {
    changingPhotos.value = false
  }
}

async function removePhoto(photoId: number, fileName: string) {
  if (controlsBusy.value || analysisActive.value) return
  if (!await ask({ title: '이 사진을 삭제할까요?', description: '삭제한 사진은 되돌릴 수 없어요.', confirmLabel: '삭제' })) return
  if (controlsBusy.value || analysisActive.value) return
  changingPhotos.value = true
  try {
    await deleteUploadPhoto(props.batchId, photoId)
    batchPhotos.value = batchPhotos.value.filter((photo) => photo.id !== photoId)
    if (batch.value?.editable) await reloadDrafts()
    else await refreshBatch()
    toast.show('사진을 삭제했어요.')
  } catch (error) {
    await handleFailure(error, [])
  } finally {
    changingPhotos.value = false
  }
}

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
    await loadPhotoList()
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

async function loadPhotoList() {
  batchPhotos.value = await listUploadPhotos(props.batchId, requests.signal)
}

async function loadPlaces() {
  try {
    places.value = await listPlaces()
    placesError.value = false
    // The picker names places from this list; add the suggested one if it is not there.
    if (suggestedPlace && !places.value.some((place) => place.id === suggestedPlace.id)) {
      const { place } = await getPlaceDetail(suggestedPlace.id).catch(() => ({ place: null }))
      if (place) places.value = [...places.value, place]
    }
  } catch {
    placesError.value = true
  }
}

async function reloadDrafts() {
  try {
    const [latestDrafts, latestPhotos] = await Promise.all([
      listDrafts(props.batchId, requests.signal), listUploadPhotos(props.batchId, requests.signal),
    ])
    drafts.value = latestDrafts
    batchPhotos.value = latestPhotos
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

/** Drafts the selection can move into; the one already holding every selected photo is left out. */
const moveTargets = computed(() => openDrafts.value.filter((draft) => movableInto(draft).length > 0))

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
      showDraft(target.id)
      toast.show(`사진 ${photoIds.length}장을 옮겼어요.`)
      void refreshBatch()
    } catch (error) {
      await handleFailure(error, [])
    }
  })
  moving.value = false
}

async function addDraft(): Promise<Draft | null> {
  try {
    const created = await createDraft(props.batchId)
    drafts.value = [...drafts.value, created]
    activeDraftId.value = created.id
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
  if (next.editable && (!batch.value?.editable || (analysisActive.value && !isAnalysisActive(next.status)))) {
    drafts.value = await listDrafts(props.batchId, requests.signal)
  }
  if (!batch.value || next.revision !== batch.value.revision) await loadPhotoList()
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
      toast.show('초안을 임시저장했어요.')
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
      toast.show(status === 200 ? '이미 확정된 초안이에요.' : '기록을 확정했어요.')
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
  // Files the upload screen could not send, handed over with the navigation.
  const skipped: unknown = (window.history.state as { rejected?: unknown } | null)?.rejected
  if (Array.isArray(skipped) && skipped.length) {
    notice.value = { kind: 'info', text: `올리지 못한 파일 ${skipped.length}개: ${skipped.join(', ')}` }
    window.history.replaceState({ ...window.history.state, rejected: undefined }, '')
  }
  void loadAll()
  void loadPlaces()
  pollingTimer = window.setInterval(() => {
    if (state.value === 'ready' && analysisActive.value) void refreshBatch()
  }, ANALYSIS_POLL_MS)
})

onBeforeUnmount(() => {
  window.clearInterval(pollingTimer)
  requests.abort()
  appendController?.abort()
})
</script>

<template>
  <section class="page-head">
    <h1 class="sr-only">기록 초안</h1>
    <p v-if="batch?.editable">
      사진 {{ batch.photoCount }}장 · 편집 중 {{ openDrafts.length }}개 · 확정 {{ confirmedCount }}개
    </p>
  </section>

  <StateMessage v-if="state === 'loading'" kind="loading" title="초안을 불러오는 중이에요" />
  <StateMessage
    v-else-if="state === 'not-found'"
    kind="empty"
    title="올린 사진을 찾을 수 없어요"
    description="삭제됐거나 다른 사용자가 올린 사진일 수 있어요. 오른쪽 위 사용자를 확인해 주세요."
  >
    <RouterLink to="/upload" class="button">사진 올리기로</RouterLink>
  </StateMessage>
  <StateMessage v-else-if="state === 'error'" kind="error" title="초안을 불러오지 못했어요" :description="loadError" @retry="loadAll" />

  <template v-else>
    <section v-if="batch" class="draft-section" aria-labelledby="analysis-title">
      <div class="section-bar">
        <h2 id="analysis-title" class="section-title">사진 분석</h2>
        <div class="section-bar-actions">
          <label class="button button-small draft-add-photos">
            <input type="file" class="sr-only" multiple :accept="ACCEPT_ATTR"
              :disabled="analysisActive || analysisStarting || controlsBusy || readingBatch || busyIds.size > 0" @change="appendPhotos" />
            {{ changingPhotos ? '처리 중…' : '사진 추가' }}
          </label>
        </div>
      </div>
      <div class="panel">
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
          :disabled="analysisStarting || readingBatch || controlsBusy || busyIds.size > 0"
          @click="requestAnalysis"
        >
          {{ analysisStarting ? '요청 중…' : batch.status === 'FAILED' ? '분석 다시 시도' : '재분석' }}
        </button>
        <button v-if="analysisError" type="button" class="link-button" @click="refreshBatch">상태 다시 확인</button>
      </div>
      <p v-if="analysisError" class="small text-error" role="alert">{{ analysisError }}</p>
      </div>
    </section>
    <NoticeBar :notice="notice" @close="notice = null" />
    <section v-if="!analysisActive && ungroupedPhotos.length" class="draft-section" aria-labelledby="ungrouped-title">
      <h2 id="ungrouped-title" class="section-title">아직 묶이지 않은 사진 <span class="count tnum">{{ ungroupedPhotos.length }}</span></h2>
      <div class="panel ungrouped-photos">
        <div v-for="photo in ungroupedPhotos" :key="photo.id">
          <PhotoThumb :url="photo.thumbnailUrl" :alt="photo.fileName" size="sm" />
          <button type="button" class="button button-small" :disabled="controlsBusy || analysisStarting"
            :aria-label="`${photo.fileName} 삭제`" @click="removePhoto(photo.id, photo.fileName)">삭제</button>
        </div>
      </div>
    </section>
  </template>

  <template v-if="state === 'ready' && batch?.editable">
    <p v-if="placesError" class="small text-error">
      장소 목록을 불러오지 못했어요.
      <button type="button" class="link-button" @click="loadPlaces">다시 불러오기</button>
    </p>

    <Transition name="move-panel">
      <section v-if="selected.size > 0" class="move-panel" role="region" aria-label="선택한 사진 옮기기">
        <header class="move-panel-head">
          <strong>사진 {{ selected.size }}장 선택</strong>
          <button type="button" class="link-button" :disabled="controlsBusy" @click="selected = new Set()">선택 해제</button>
        </header>
        <p class="move-panel-help">어느 초안으로 옮길까요?</p>
        <div class="move-targets">
          <button v-for="draft in moveTargets" :key="draft.id" type="button" class="move-target"
            :disabled="controlsBusy" @click="moveTo(draft)">
            <PhotoThumb v-if="draft.photos[0]" :url="draft.photos[0].thumbnailUrl" alt="" size="sm" />
            <span>
              <strong>{{ draftTitle(draft, drafts.indexOf(draft)) }}</strong>
              <small>{{ draftSummary(draft) }}</small>
            </span>
          </button>
          <button type="button" class="move-target move-target-new" :disabled="controlsBusy" @click="splitIntoNewDraft">
            <span class="move-new-icon" aria-hidden="true">+</span>
            <span><strong>새 초안</strong><small>따로 나누기</small></span>
          </button>
        </div>
      </section>
    </Transition>

    <StateMessage
      v-if="drafts.length === 0"
      kind="empty"
      title="남은 초안이 없어요"
      description="사진을 추가하면 기록 초안이 생겨요."
    >
      <RouterLink to="/upload" class="button">사진 올리기</RouterLink>
    </StateMessage>

    <nav v-if="drafts.length" ref="draftStrip" class="draft-strip" aria-label="기록 초안 선택">
      <button v-for="(draft, index) in drafts" :key="draft.id" type="button"
        :data-draft="draft.id" :aria-pressed="draft.id === activeDraftId" @click="showDraft(draft.id)">
        <PhotoThumb v-if="draft.photos[0]" :url="draft.photos[0].thumbnailUrl" alt="" size="sm" />
        <span><strong>{{ draftTitle(draft, index) }}</strong>
          <small>{{ draftSummary(draft) }}<template v-if="draft.status !== 'OPEN'"> · 확정</template></small>
        </span>
      </button>
    </nav>
    <p v-if="drafts.length > 1" class="small muted draft-swipe-hint">
      {{ activeIndex + 1 }} / {{ drafts.length }} · 카드를 좌우로 밀어 다른 초안을 볼 수 있어요
    </p>
    <div class="draft-list" @touchstart.passive="onSwipeStart" @touchend.passive="onSwipeEnd">
      <DraftCard
        v-for="(draft, index) in drafts"
        v-show="activeDraftId === draft.id"
        :active="activeDraftId === draft.id"
        :key="`${draft.id}-${resetTokens[draft.id] ?? 0}`"
        :draft="draft"
        :index="index"
        :places="places"
        :selected-ids="selected"
        :movable-count="draft.status === 'OPEN' ? movableInto(draft).length : 0"
        :busy="busyIds.has(draft.id) || controlsBusy"
        :photo-deletion-disabled="analysisActive || analysisStarting"
        :suggested-place="suggestedPlace"
        @remove-photo="removePhoto"
        @toggle-photo="togglePhoto"
        @move-here="moveTo(draft)"
        @save="(fields, version) => save(draft, fields, version)"
        @confirm="(fields, version) => confirm(draft, fields, version)"
        @delete="remove(draft)"
        @place-created="onPlaceCreated"
        @place-removed="places = places.filter((place) => place.id !== $event)"
        @dirty-change="onDirtyChange(draft.id, $event)"
      />
    </div>

    <div v-if="hasPhotos" class="actions">
      <RouterLink v-if="confirmedCount > 0" to="/days" class="button">Days에서 보기</RouterLink>
    </div>
    <!-- Keeps the bottom of the open card reachable above the floating panel. -->
    <div v-if="selected.size > 0" class="move-panel-spacer" aria-hidden="true"></div>
  </template>
</template>

<style scoped>
.draft-section { margin-bottom: 20px; }
.draft-section > .panel { margin-bottom: 0; }
.draft-add-photos { position: relative; }
.draft-add-photos:focus-within { outline: 2px solid var(--primary); }
.draft-add-photos:has(:disabled) { opacity: .55; }
.draft-strip {
  position: relative;
  display: flex;
  min-width: 0;
  gap: 8px;
  overflow-x: auto;
  padding: 3px 3px 10px;
  margin-bottom: 8px;
  scroll-snap-type: x proximity;
}
.draft-strip button {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 8px;
  max-width: 80%;
  padding: 8px 12px;
  border: 1px solid var(--divider);
  border-radius: 12px;
  background: var(--card);
  color: var(--text);
  text-align: left;
  scroll-snap-align: start;
}
.draft-strip button[aria-pressed="true"] { border-color: var(--primary); background: var(--primary-soft); }
.draft-strip button span { min-width: 0; }
.draft-strip button strong, .draft-strip button small { display: block; overflow-wrap: anywhere; }
.move-panel {
  position: fixed;
  z-index: 30;
  left: 50%;
  bottom: calc(var(--tabbar-h) + env(safe-area-inset-bottom, 0px) + 10px);
  width: min(calc(100% - 24px), 560px);
  transform: translateX(-50%);
  padding: 14px 14px 12px;
  border-radius: 20px;
  background: var(--card);
  box-shadow: 0 12px 36px rgba(20, 28, 40, .18), 0 0 0 1px var(--divider);
}
.move-panel-spacer { height: 150px; }
.move-panel-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.move-panel-head strong { font-size: 15px; }
.move-panel-help { margin: 2px 0 10px; color: var(--text-3); font-size: 13px; }
.move-targets { display: flex; gap: 8px; overflow-x: auto; padding-bottom: 2px; scroll-snap-type: x proximity; }
.move-target {
  display: flex; flex: 0 0 auto; align-items: center; gap: 8px; max-width: 220px; padding: 8px 12px 8px 8px;
  border: 1px solid var(--divider); border-radius: 14px; background: var(--fill); color: var(--text);
  text-align: left; scroll-snap-align: start; transition: transform .12s, border-color .12s;
}
.move-target:not(:disabled):active { transform: scale(.97); }
.move-target:not(:disabled):hover { border-color: var(--primary); }
.move-target:disabled { opacity: .45; }
.move-target span { min-width: 0; }
.move-target strong, .move-target small { display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.move-target strong { font-size: 14px; }
.move-target small { color: var(--text-3); font-size: 12px; }
.move-target-new { border-style: dashed; background: var(--card); }
.move-new-icon {
  display: grid; place-items: center; width: 40px; height: 40px; border-radius: 10px;
  background: var(--primary-soft); color: var(--primary); font-size: 22px; font-weight: 600;
}
.move-panel-enter-active, .move-panel-leave-active { transition: opacity .18s, transform .18s; }
.move-panel-enter-from, .move-panel-leave-to { opacity: 0; transform: translate(-50%, 12px); }
.draft-swipe-hint { margin: -4px 0 8px; }
.ungrouped-photos { display: flex; flex-wrap: wrap; gap: 12px; }
.ungrouped-photos > div { display: grid; gap: 4px; }
.draft-list { grid-template-columns: minmax(0, 1fr); }
</style>
