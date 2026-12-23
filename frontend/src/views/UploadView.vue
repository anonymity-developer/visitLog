<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ImagePlus, Images, Plus, X } from 'lucide-vue-next'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { getPlaceDetail } from '../api/lists'
import { errorMessage, isApiError } from '../api/client'
import { discardUpload, getAnalysisCapabilities, listOpenUploads, uploadPhotos } from '../api/uploads'
import NoticeBar from '../components/NoticeBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import { ANALYSIS_POLL_MS, analysisStatusLabel, isAnalysisActive } from '../composables/analysisStatus'
import { newIdempotencyKey } from '../composables/idempotency'
import { useConfirm } from '../composables/useConfirm'
import { useCurrentUser } from '../composables/useCurrentUser'
import { useToast } from '../composables/useToast'
import { ACCEPT_ATTR, ACCEPTED_TYPES, formatBytes, LIMIT_HINT, MAX_FILE_BYTES, MAX_FILES, rejectReason } from '../composables/uploadLimits'
import { rememberBatchPlace, type PlannedPlace } from '../composables/visitPlan'
import type { OpenUpload, RejectedFile } from '../types/api'
import type { Notice } from '../types/ui'

interface Picked {
  file: File
  /** Object URL for the local preview; revoked when the photo leaves the selection. */
  url: string
  broken: boolean
}

const picked = ref<Picked[]>([])
const imageHintsAvailable = ref(false)
const imageAnalysis = ref(false)
// One key per selected file set: retrying the same selection after a network failure reuses it,
// so the server can replay the first response instead of creating a second batch.
const idempotencyKey = ref(newIdempotencyKey())
const uploading = ref(false)
const progress = ref(0)
const rejectedAll = ref<RejectedFile[]>([])
const notice = ref<Notice | null>(null)
let abortController: AbortController | null = null
let pollingTimer: number | undefined
const requests = new AbortController()
const { userId } = useCurrentUser()
const { ask } = useConfirm()
const toast = useToast()
const route = useRoute()
const router = useRouter()

// Opened from a place page ("다녀왔어요"): the drafts screen will offer this place.
const plannedPlace = ref<PlannedPlace | null>(null)
const plannedId = Number(route.query.placeId)
if (Number.isInteger(plannedId) && plannedId > 0) {
  getPlaceDetail(plannedId, requests.signal)
    .then(({ place }) => { plannedPlace.value = { id: place.id, name: place.name } })
    .catch(() => undefined)
}

function dropPlannedPlace() {
  plannedPlace.value = null
  void router.replace({ query: {} })
}

const files = computed(() => picked.value.map((item) => item.file))
const totalBytes = computed(() => files.value.reduce((sum, file) => sum + file.size, 0))
const large = computed(() => picked.value.filter((item) => item.file.size > MAX_FILE_BYTES))
const unknownType = computed(() => files.value.filter((file) => !ACCEPTED_TYPES.includes(file.type)).length)

function resetKey() {
  idempotencyKey.value = newIdempotencyKey()
}

function sameFile(a: File, b: File) {
  return a.name === b.name && a.size === b.size && a.lastModified === b.lastModified
}

function onFilesChosen(event: Event) {
  const input = event.target as HTMLInputElement
  const chosen = Array.from(input.files ?? []).filter((file) => !picked.value.some((item) => sameFile(item.file, file)))
  input.value = ''
  if (!chosen.length) return
  const room = MAX_FILES - picked.value.length
  if (chosen.length > room) toast.show(`한 번에 올릴 수 있는 사진은 ${MAX_FILES}장까지예요. 앞의 ${room}장만 담았어요.`)
  picked.value = [
    ...picked.value,
    ...chosen.slice(0, room).map((file) => ({ file, url: URL.createObjectURL(file), broken: false })),
  ]
  rejectedAll.value = []
  notice.value = null
  resetKey()
}

function removePicked(index: number) {
  const [removed] = picked.value.splice(index, 1)
  if (removed) URL.revokeObjectURL(removed.url)
  resetKey()
}

function clearSelection() {
  for (const item of picked.value) URL.revokeObjectURL(item.url)
  picked.value = []
  imageAnalysis.value = false
  resetKey()
}

function isRejectedFile(value: unknown): value is RejectedFile {
  if (typeof value !== 'object' || value === null) return false
  const item = value as Record<string, unknown>
  return typeof item.fileName === 'string' && typeof item.code === 'string'
}

async function upload() {
  if (!picked.value.length || uploading.value || large.value.length) return
  uploading.value = true
  progress.value = 0
  notice.value = null
  rejectedAll.value = []
  abortController = new AbortController()
  const uploadUserId = userId.value

  try {
    const { status, data } = await uploadPhotos(files.value, {
      idempotencyKey: idempotencyKey.value,
      imageAnalysis: imageHintsAvailable.value && imageAnalysis.value,
      onProgress: (ratio) => (progress.value = ratio),
      signal: abortController.signal,
    })
    if (requests.signal.aborted || userId.value !== uploadUserId) return
    if (status === 200 && data.accepted.length === 0) {
      // Same selection sent again after its visits were deleted: nothing is left to show.
      notice.value = { kind: 'info', text: '이미 올렸던 사진이에요. 기록을 지워서 남은 사진이 없어요.' }
      clearSelection()
      return
    }
    if (plannedPlace.value) rememberBatchPlace(data.batchId, plannedPlace.value)
    clearSelection()
    // Straight to the drafts screen, which shows the analysis progress; skipped files ride along.
    await router.push({
      path: `/uploads/${data.batchId}`,
      state: { rejected: data.rejected.map((item) => `${item.fileName}(${rejectReason(item)})`) },
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      toast.show('올리기를 취소했어요.')
    } else if (isApiError(error, 'VALIDATION') && error.details.some(isRejectedFile)) {
      // No valid file at all: the server lists every rejection in details and creates no batch.
      rejectedAll.value = error.details.filter(isRejectedFile)
      notice.value = { kind: 'error', text: '올릴 수 있는 사진이 없어요. 파일별 사유를 확인해 주세요.' }
    } else {
      if (isApiError(error, 'IDEMPOTENCY_CONFLICT')) resetKey()
      notice.value = { kind: 'error', text: errorMessage(error) }
    }
  } finally {
    uploading.value = false
    abortController = null
  }
}

function cancelUpload() {
  abortController?.abort()
}

// ---------------------------------------------------------------- uploads to finish

const openUploads = ref<OpenUpload[]>([])
const listState = ref<'loading' | 'ready' | 'error'>('loading')
const discarding = ref<number | null>(null)

async function loadOpen() {
  try {
    openUploads.value = await listOpenUploads(requests.signal)
    listState.value = 'ready'
  } catch {
    if (!requests.signal.aborted && listState.value !== 'ready') listState.value = 'error'
  }
  window.clearTimeout(pollingTimer)
  if (!requests.signal.aborted && openUploads.value.some((item) => isAnalysisActive(item.status))) {
    pollingTimer = window.setTimeout(loadOpen, ANALYSIS_POLL_MS)
  }
}

function openTitle(item: OpenUpload): string {
  const date = new Date(item.createdAt)
  return Number.isNaN(date.getTime())
    ? item.createdAt
    : date.toLocaleString('ko-KR', { month: 'long', day: 'numeric', hour: 'numeric', minute: '2-digit' })
}

function openStatus(item: OpenUpload): string {
  if (isAnalysisActive(item.status)) return `${analysisStatusLabel[item.status]} · ${item.processedPhotoCount} / ${item.photoCount}장`
  if (item.status === 'FAILED') return `분석 실패 · 사진 ${item.pendingPhotoCount}장`
  if (item.openDraftCount > 0) return `확정할 초안 ${item.openDraftCount}개 · 사진 ${item.pendingPhotoCount}장`
  return `초안에 넣을 사진 ${item.pendingPhotoCount}장`
}

async function discard(item: OpenUpload) {
  if (discarding.value !== null) return
  const ok = await ask({
    title: '이 사진들을 버릴까요?',
    description: `확정하지 않은 초안과 사진 ${item.pendingPhotoCount}장을 지워요. 이미 확정한 기록은 남아요.`,
    confirmLabel: '버리기',
  })
  if (!ok) return
  discarding.value = item.batchId
  try {
    await discardUpload(item.batchId)
    openUploads.value = openUploads.value.filter((upload) => upload.batchId !== item.batchId)
    toast.show('사진을 버렸어요.')
  } catch (error) {
    toast.show(isApiError(error, 'ANALYSIS_ACTIVE') ? '분석이 끝난 뒤에 버릴 수 있어요.' : errorMessage(error))
    void loadOpen()
  } finally {
    discarding.value = null
  }
}

onMounted(async () => {
  // Older builds kept recent upload ids in this browser; the server list replaces them.
  try { localStorage.removeItem('visitlog.recentBatches') } catch { /* storage unavailable */ }
  void loadOpen()
  try {
    imageHintsAvailable.value = (await getAnalysisCapabilities(requests.signal)).imageHints
  } catch {
    imageHintsAvailable.value = false
  }
})

onBeforeUnmount(() => {
  window.clearTimeout(pollingTimer)
  requests.abort()
  abortController?.abort()
  for (const item of picked.value) URL.revokeObjectURL(item.url)
})
</script>

<template>
  <section class="page-head">
    <h1 class="sr-only">사진 올리기</h1>
    <p>사진을 한 번에 올리면 촬영 시각과 위치로 기록 초안을 나눠 드려요.</p>
  </section>

  <div v-if="plannedPlace" class="planned-place" role="status">
    <span>
      <strong>{{ plannedPlace.name }}</strong> 사진 올리기
      <small>사진을 올리면 초안에서 이 장소로 바로 지정할 수 있어요.</small>
    </span>
    <button type="button" class="icon-close" aria-label="장소 지정 안 하기" @click="dropPlannedPlace"><X :size="18" aria-hidden="true" /></button>
  </div>

  <section class="upload-section" aria-labelledby="upload-title">
    <h2 id="upload-title" class="section-title">
      사진 올리기 <span v-if="picked.length" class="count tnum">{{ picked.length }} / {{ MAX_FILES }}</span>
    </h2>
    <div class="panel upload-panel">
      <label v-if="!picked.length" class="dropzone" :class="{ 'is-disabled': uploading }">
        <input type="file" multiple :accept="ACCEPT_ATTR" :disabled="uploading" @change="onFilesChosen" />
        <span class="dropzone-icon"><ImagePlus :size="26" aria-hidden="true" /></span>
        <span class="dropzone-title">사진 고르기</span>
        <span class="dropzone-hint">{{ LIMIT_HINT }}</span>
      </label>

      <template v-else>
        <ul class="pick-grid" aria-label="고른 사진">
          <li v-for="(item, index) in picked" :key="item.url" class="pick-tile" :class="{ 'is-large': item.file.size > MAX_FILE_BYTES }">
            <img v-if="!item.broken" :src="item.url" :alt="item.file.name" @error="item.broken = true" />
            <span v-else class="pick-fallback">{{ item.file.name }}</span>
            <button type="button" class="pick-remove" :disabled="uploading" :aria-label="`${item.file.name} 빼기`" @click="removePicked(index)">
              <X :size="14" aria-hidden="true" />
            </button>
          </li>
          <li v-if="picked.length < MAX_FILES && !uploading">
            <label class="pick-add">
              <input type="file" class="sr-only" multiple :accept="ACCEPT_ATTR" @change="onFilesChosen" />
              <Plus :size="22" aria-hidden="true" />
              <span>추가</span>
            </label>
          </li>
        </ul>
        <p class="pick-summary tnum">사진 {{ picked.length }}장 · {{ formatBytes(totalBytes) }}</p>
        <p v-if="large.length" class="notice" data-kind="error" role="alert">
          10MB가 넘는 사진 {{ large.length }}장은 올릴 수 없어요. 빨간 테두리 사진을 빼 주세요.
        </p>
        <p v-else-if="unknownType" class="small muted">
          JPEG·PNG·WebP가 아닌 것으로 보이는 파일 {{ unknownType }}개는 서버가 확인해서 거를 수 있어요.
        </p>

        <label v-if="imageHintsAvailable" class="image-choice">
          <input v-model="imageAnalysis" type="checkbox" :disabled="uploading" @change="resetKey" />
          <span>
            <strong>사진 속 간판과 장소 유형도 읽기</strong>
            <small>대표 썸네일을 최대 4장 OpenAI에 보내요. 촬영 정보와 파일 이름은 보내지 않아요.</small>
          </span>
        </label>
      </template>

      <div v-if="uploading" class="progress" role="status" aria-live="polite">
        <div class="progress-track">
          <div class="progress-bar" :style="{ width: `${Math.round(progress * 100)}%` }"></div>
        </div>
        <span>{{ progress < 1 ? `올리는 중 ${Math.round(progress * 100)}%` : '서버에서 사진을 확인하는 중…' }}</span>
      </div>

      <NoticeBar :notice="notice" @close="notice = null" />
      <ul v-if="rejectedAll.length" class="reject-list">
        <li v-for="item in rejectedAll" :key="`${item.index}-${item.fileName}`">
          <span class="file-name">{{ item.fileName }}</span>
          <span class="text-error">{{ rejectReason(item) }}</span>
        </li>
      </ul>

      <div v-if="picked.length" class="form-actions">
        <button v-if="uploading" type="button" class="button" @click="cancelUpload">취소</button>
        <button v-else type="button" class="button" @click="clearSelection">모두 빼기</button>
        <button type="button" class="button button-primary" :disabled="uploading || large.length > 0" @click="upload">
          {{ uploading ? '올리는 중…' : `${picked.length}장 올리기` }}
        </button>
      </div>
    </div>
  </section>

  <section class="upload-section" aria-labelledby="open-title">
    <h2 id="open-title" class="section-title">
      정리할 사진 <span v-if="openUploads.length" class="count tnum">{{ openUploads.length }}</span>
    </h2>
    <p v-if="listState === 'error'" class="section-empty">
      목록을 불러오지 못했어요.
      <button type="button" class="button button-small" @click="loadOpen">다시 시도</button>
    </p>
    <p v-else-if="listState === 'ready' && !openUploads.length" class="section-empty">확정하지 않은 사진이 없어요.</p>
    <ul v-else-if="openUploads.length" class="cell-list">
      <li v-for="item in openUploads" :key="item.batchId" class="open-item">
        <RouterLink :to="`/uploads/${item.batchId}`" class="cell open-link">
          <span class="cell-thumb">
            <PhotoThumb v-if="item.thumbnailUrls.length" :url="item.thumbnailUrls[0]" alt="" size="sm" />
            <Images v-else class="open-empty-icon" :size="20" aria-hidden="true" />
          </span>
          <span class="cell-main">
            <span class="cell-title">{{ openTitle(item) }}</span>
            <span class="cell-sub" :class="{ 'text-error': item.status === 'FAILED' }">{{ openStatus(item) }}</span>
          </span>
        </RouterLink>
        <button
          type="button"
          class="open-discard"
          :disabled="isAnalysisActive(item.status) || discarding !== null"
          :aria-label="`${openTitle(item)}에 올린 사진 버리기`"
          @click="discard(item)"
        >
          버리기
        </button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.planned-place { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 20px; padding: 14px 16px; border-radius: 16px; background: var(--primary-soft); color: var(--primary); font-size: 15px; }
.planned-place small { display: block; margin-top: 2px; color: var(--text-2); font-size: 13px; }
.icon-close { flex: none; display: grid; place-items: center; width: 32px; height: 32px; border: 0; border-radius: 50%; background: rgba(255, 255, 255, .7); color: var(--text-2); cursor: pointer; }

.upload-section { margin-bottom: 28px; }
.upload-panel { margin-bottom: 0; }
.upload-panel .form-actions { margin-top: 20px; }

.dropzone { gap: 6px; padding: 32px 20px; }
.dropzone-icon { display: grid; place-items: center; width: 52px; height: 52px; margin-bottom: 4px; border-radius: 16px; background: var(--primary-soft); color: var(--primary); }

.pick-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 6px; margin: 0; padding: 0; list-style: none; }
.pick-tile, .pick-add { position: relative; aspect-ratio: 1; border-radius: 12px; overflow: hidden; background: var(--fill); }
.pick-tile img { display: block; width: 100%; height: 100%; object-fit: cover; }
.pick-tile.is-large { box-shadow: inset 0 0 0 3px var(--red); }
.pick-fallback { display: grid; place-items: center; height: 100%; padding: 6px; color: var(--text-3); font-size: 11px; text-align: center; word-break: break-all; }
.pick-remove { position: absolute; top: 4px; right: 4px; display: grid; place-items: center; width: 24px; height: 24px; padding: 0; border: 0; border-radius: 50%; background: rgba(0, 0, 0, .55); color: #fff; cursor: pointer; }
.pick-add { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 2px; color: var(--text-2); font-size: 13px; font-weight: 600; cursor: pointer; }
.pick-add:active { background: var(--fill-strong); }
.pick-summary { margin: 12px 2px 0; color: var(--text-2); font-size: 14px; }

.image-choice { display: flex; align-items: flex-start; gap: 10px; margin-top: 16px; padding: 14px 16px; border-radius: 16px; background: var(--fill); cursor: pointer; }
.image-choice input { flex: none; width: 20px; height: 20px; margin: 1px 0 0; accent-color: var(--primary); }
.image-choice strong { display: block; font-size: 15px; }
.image-choice small { display: block; margin-top: 2px; color: var(--text-3); font-size: 13px; line-height: 1.5; }

.open-item { display: flex; align-items: center; }
.open-link { flex: 1; min-width: 0; padding-right: 8px; }
.open-empty-icon { margin: 14px; color: var(--text-3); }
.open-discard { flex: none; margin-right: 14px; padding: 8px 10px; border: 0; border-radius: 10px; background: var(--fill); color: var(--text-2); font: inherit; font-size: 13px; font-weight: 600; cursor: pointer; }
.open-discard:disabled { opacity: .4; cursor: default; }
</style>
