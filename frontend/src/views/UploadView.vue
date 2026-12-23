<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { X } from 'lucide-vue-next'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { getPlaceDetail } from '../api/lists'
import { errorMessage, isApiError } from '../api/client'
import { getAnalysisCapabilities, getUploadBatch, uploadPhotos } from '../api/uploads'
import NoticeBar from '../components/NoticeBar.vue'
import PhotoThumb from '../components/PhotoThumb.vue'
import { ANALYSIS_POLL_MS, analysisStatusLabel, isAnalysisActive } from '../composables/analysisStatus'
import { newIdempotencyKey } from '../composables/idempotency'
import { useCurrentUser } from '../composables/useCurrentUser'
import { useRecentBatches } from '../composables/useRecentBatches'
import { useToast } from '../composables/useToast'
import { rememberBatchPlace, type PlannedPlace } from '../composables/visitPlan'
import type { RejectedFile, UploadBatch } from '../types/api'
import type { Notice, UploadOutcome } from '../types/ui'

const MAX_FILES = 20
const MAX_FILE_BYTES = 10 * 1024 * 1024
const MAX_TOTAL_BYTES = 59 * 1024 * 1024 // server limit is 60MB; keep headroom for multipart overhead

const fileInput = ref<HTMLInputElement | null>(null)
const files = ref<File[]>([])
const imageHintsAvailable = ref(false)
const imageAnalysis = ref(false)
// One key per selected file set: retrying the same selection after a network failure reuses it,
// so the server can replay the first response instead of creating a second batch.
const idempotencyKey = ref(newIdempotencyKey())
const uploading = ref(false)
const progress = ref(0)
const outcome = ref<UploadOutcome | null>(null)
const notice = ref<Notice | null>(null)
let abortController: AbortController | null = null
let pollingTimer: number | undefined
const requests = new AbortController()
const loadingBatches = new Set<number>()
const { userId } = useCurrentUser()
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

const { batches: recentBatches, remember, forget } = useRecentBatches()
const batchInfo = ref<Record<number, UploadBatch | 'missing' | 'error'>>({})
const outcomeBatch = computed(() => {
  const id = outcome.value?.batchId
  return id == null ? undefined : batchInfo.value[id]
})

const totalBytes = computed(() => files.value.reduce((sum, file) => sum + file.size, 0))

// Count and size limits block the upload: the server would reject the whole request anyway.
const blockers = computed(() => {
  const list: string[] = []
  if (files.value.length > MAX_FILES) list.push(`한 번에 ${MAX_FILES}장까지 올릴 수 있어요. 지금 ${files.value.length}장을 골랐어요.`)
  const large = files.value.filter((file) => file.size > MAX_FILE_BYTES).length
  if (large > 0) list.push(`10MB가 넘는 파일이 ${large}개 있어요. 빼고 다시 골라 주세요.`)
  if (totalBytes.value > MAX_TOTAL_BYTES) list.push(`전체 크기가 ${formatBytes(totalBytes.value)}예요. 한 번에 약 59MB까지 올릴 수 있어요.`)
  return list
})

// Format is only a hint: the server checks file signatures and decoding per file, so these are still sent.
const warnings = computed(() => {
  const list: string[] = []
  const nonImage = files.value.filter((file) => !['image/jpeg', 'image/png'].includes(file.type)).length
  if (nonImage > 0) list.push(`JPEG·PNG가 아닌 것으로 보이는 파일이 ${nonImage}개 있어요. 서버가 파일별로 판단해요.`)
  return list
})

const REJECT_REASONS: Record<string, string> = {
  UNSUPPORTED_TYPE: 'JPEG·PNG 파일이 아니에요',
  DECODE_FAILED: '이미지를 읽을 수 없어요',
  EMPTY_FILE: '빈 파일이에요',
}

function rejectReason(item: RejectedFile): string {
  return REJECT_REASONS[item.code] ?? (item.message || item.code)
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes}B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)}KB`
  return `${(bytes / 1024 / 1024).toFixed(1)}MB`
}

function onFilesChosen(event: Event) {
  const input = event.target as HTMLInputElement
  files.value = Array.from(input.files ?? [])
  imageAnalysis.value = false
  idempotencyKey.value = newIdempotencyKey()
  outcome.value = null
  notice.value = null
}

function clearSelection() {
  files.value = []
  imageAnalysis.value = false
  idempotencyKey.value = newIdempotencyKey()
  if (fileInput.value) fileInput.value.value = ''
}

function isRejectedFile(value: unknown): value is RejectedFile {
  if (typeof value !== 'object' || value === null) return false
  const item = value as Record<string, unknown>
  return typeof item.fileName === 'string' && typeof item.code === 'string'
}

async function upload() {
  if (files.value.length === 0 || uploading.value || blockers.value.length > 0) return
  uploading.value = true
  progress.value = 0
  notice.value = null
  outcome.value = null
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
    outcome.value = { batchId: data.batchId, replayed: status === 200, accepted: data.accepted, rejected: data.rejected }
    remember({ batchId: data.batchId, acceptedCount: data.accepted.length, rejectedCount: data.rejected.length })
    if (plannedPlace.value) rememberBatchPlace(data.batchId, plannedPlace.value)
    void loadBatchInfo(data.batchId)
    clearSelection()
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      useToast().show('업로드를 취소했어요.')
    } else if (isApiError(error, 'VALIDATION') && error.details.some(isRejectedFile)) {
      // No valid file at all: the server lists every rejection in details and creates no batch.
      outcome.value = { batchId: null, replayed: false, accepted: [], rejected: error.details.filter(isRejectedFile) }
      notice.value = { kind: 'error', text: '접수된 사진이 없어 초안을 만들지 않았어요. 파일별 사유를 확인해 주세요.' }
    } else {
      if (isApiError(error, 'IDEMPOTENCY_CONFLICT')) idempotencyKey.value = newIdempotencyKey()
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

onMounted(async () => {
  try {
    imageHintsAvailable.value = (await getAnalysisCapabilities(requests.signal)).imageHints
  } catch {
    imageHintsAvailable.value = false
  }
})

async function loadBatchInfo(batchId: number) {
  if (loadingBatches.has(batchId)) return
  loadingBatches.add(batchId)
  try {
    batchInfo.value[batchId] = await getUploadBatch(batchId, requests.signal)
  } catch (error) {
    if (requests.signal.aborted) return
    if (isApiError(error, 'NOT_FOUND')) batchInfo.value[batchId] = 'missing'
    else if (typeof batchInfo.value[batchId] !== 'object') batchInfo.value[batchId] = 'error'
  } finally {
    loadingBatches.delete(batchId)
  }
}

function recentStatus(batchId: number, acceptedCount: number, rejectedCount: number): string {
  const info = batchInfo.value[batchId]
  if (info === 'missing') return '찾을 수 없는 업로드예요.'
  if (info === 'error') return '상태를 불러오지 못했어요.'
  if (!info) return `접수 ${acceptedCount}장 · 거부 ${rejectedCount}개`
  if (info.photoCount === 0) return '기록을 삭제해서 남은 사진이 없어요.'
  if (isAnalysisActive(info.status)) {
    return `${analysisStatusLabel[info.status]} · ${info.processedPhotoCount} / ${info.photoCount}장 처리`
  }
  if (info.status === 'FAILED') return analysisStatusLabel[info.status]
  return `사진 ${info.photoCount}장 · 초안 ${info.draftCount}개 중 미확정 ${info.openDraftCount}개`
}

function formatUploadedAt(iso: string): string {
  const date = new Date(iso)
  return Number.isNaN(date.getTime())
    ? iso
    : date.toLocaleString('ko-KR', { month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit' })
}

onMounted(() => {
  for (const item of recentBatches.value) void loadBatchInfo(item.batchId)
  pollingTimer = window.setInterval(() => {
    const ids = new Set(recentBatches.value.map((item) => item.batchId))
    if (outcome.value?.batchId != null) ids.add(outcome.value.batchId)
    for (const id of ids) {
      const info = batchInfo.value[id]
      if (info === 'error' || (typeof info === 'object' && isAnalysisActive(info.status))) void loadBatchInfo(id)
    }
  }, ANALYSIS_POLL_MS)
})

onBeforeUnmount(() => {
  window.clearInterval(pollingTimer)
  requests.abort()
  abortController?.abort()
})
</script>

<template>
  <section class="page-head">
    <h1 class="sr-only">기록 남기기</h1>
    <p>사진을 한 번에 올리면 촬영 시각과 위치로 기록 초안을 나눠 드려요.</p>
  </section>

  <div v-if="plannedPlace" class="planned-place" role="status">
    <span>
      <strong>{{ plannedPlace.name }}</strong> 기록 남기기
      <small>사진을 올리면 초안에서 이 장소로 바로 지정할 수 있어요.</small>
    </span>
    <button type="button" class="icon-close" aria-label="장소 지정 안 하기" @click="dropPlannedPlace"><X :size="18" aria-hidden="true" /></button>
  </div>

  <section class="panel" aria-labelledby="upload-title">
    <h2 id="upload-title" class="panel-title">사진 선택</h2>
    <label class="dropzone" :class="{ 'is-disabled': uploading }">
      <input
        ref="fileInput"
        type="file"
        multiple
        accept="image/jpeg,image/png"
        :disabled="uploading"
        @change="onFilesChosen"
      />
      <span class="dropzone-title">사진 파일 고르기</span>
      <span class="dropzone-hint">JPEG·PNG, 한 번에 20장, 장당 10MB, 전체 60MB까지</span>
    </label>

    <div v-if="files.length > 0" class="file-summary">
      <p>
        <strong>{{ files.length }}개 파일</strong> · {{ formatBytes(totalBytes) }}
      </p>
      <ul class="file-list">
        <li v-for="(file, index) in files" :key="index">
          <span class="file-name">{{ file.name }}</span>
          <span class="muted">{{ formatBytes(file.size) }}</span>
        </li>
      </ul>
      <ul v-if="blockers.length" class="warning-list blocker-list" role="alert">
        <li v-for="blocker in blockers" :key="blocker">{{ blocker }}</li>
      </ul>
      <ul v-if="warnings.length" class="warning-list">
        <li v-for="warning in warnings" :key="warning">{{ warning }}</li>
      </ul>
    </div>

    <div v-if="imageHintsAvailable && files.length" class="notice image-analysis-choice">
      <label>
        <input v-model="imageAnalysis" type="checkbox" :disabled="uploading" @change="idempotencyKey = newIdempotencyKey()" />
        <strong>사진 속 간판과 장소 유형도 읽기</strong>
      </label>
      <p class="small muted">선택하면 이 업로드의 대표 썸네일을 최대 4장 OpenAI에 보내요. 촬영 메타데이터와 파일 이름은 보내지 않아요.</p>
    </div>

    <div v-if="uploading" class="progress" role="status" aria-live="polite">
      <div class="progress-track">
        <div class="progress-bar" :style="{ width: `${Math.round(progress * 100)}%` }"></div>
      </div>
      <span>{{ progress < 1 ? `올리는 중 ${Math.round(progress * 100)}%` : '서버에서 사진을 확인하는 중…' }}</span>
    </div>

    <div class="actions">
      <button type="button" class="button button-primary button-cta" :disabled="files.length === 0 || uploading || blockers.length > 0" @click="upload">
        {{ uploading ? '올리는 중…' : files.length ? `사진 ${files.length}장 올리기` : '사진을 골라 주세요' }}
      </button>
      <button v-if="uploading" type="button" class="button" @click="cancelUpload">취소</button>
      <button v-else-if="files.length > 0" type="button" class="button" @click="clearSelection">선택 지우기</button>
    </div>

    <NoticeBar :notice="notice" @close="notice = null" />
  </section>

  <section v-if="outcome" class="panel" aria-labelledby="result-title">
    <h2 id="result-title" class="panel-title">업로드 결과</h2>
    <p v-if="outcome.replayed" class="muted">이미 접수된 업로드예요. 현재 배치 상태를 보여 드려요.</p>
    <p v-if="outcome.replayed && outcome.accepted.length === 0" class="muted">
      기록을 삭제해서 남은 사진이 없어요. 사진을 다시 고르면 새로 올릴 수 있어요.
    </p>
    <p>
      접수 <strong>{{ outcome.accepted.length }}장</strong>
      <template v-if="outcome.rejected.length"> · 거부 <strong class="text-error">{{ outcome.rejected.length }}개</strong></template>
    </p>

    <div v-if="outcome.accepted.length" class="thumb-grid">
      <PhotoThumb v-for="photo in outcome.accepted" :key="photo.id" :url="photo.thumbnailUrl" :alt="photo.fileName" size="sm" />
    </div>

    <ul v-if="outcome.rejected.length" class="reject-list">
      <li v-for="item in outcome.rejected" :key="`${item.index}-${item.fileName}`">
        <span class="file-name">{{ item.fileName }}</span>
        <span class="text-error">{{ rejectReason(item) }}</span>
      </li>
    </ul>

    <template v-if="outcome.batchId !== null">
      <p class="muted" role="status">
        {{ recentStatus(outcome.batchId, outcome.accepted.length, outcome.rejected.length) }}
      </p>
      <div class="actions">
        <RouterLink :to="`/uploads/${outcome.batchId}`" class="button button-primary button-cta">
          {{ typeof outcomeBatch === 'object' && outcomeBatch.editable ? '초안 보기' : '분석 상태 보기' }}
        </RouterLink>
      </div>
    </template>
  </section>

  <section class="panel" aria-labelledby="recent-title">
    <h2 id="recent-title" class="panel-title">최근 업로드</h2>
    <p v-if="recentBatches.length === 0" class="muted">이 브라우저에서 올린 업로드가 아직 없어요.</p>
    <ul v-else class="recent-list">
      <li v-for="item in recentBatches" :key="item.batchId" class="recent-item">
        <div>
          <RouterLink :to="`/uploads/${item.batchId}`" class="recent-link">업로드 #{{ item.batchId }}</RouterLink>
          <span class="muted"> · {{ formatUploadedAt(item.uploadedAt) }}</span>
          <div class="muted small">{{ recentStatus(item.batchId, item.acceptedCount, item.rejectedCount) }}</div>
        </div>
        <button type="button" class="button button-small" @click="forget(item.batchId)">목록에서 빼기</button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.planned-place { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 12px; padding: 14px 16px; border-radius: 16px; background: var(--primary-soft); color: var(--primary); font-size: 15px; }
.planned-place small { display: block; margin-top: 2px; color: var(--text-2); font-size: 13px; }
.icon-close { flex: none; display: grid; place-items: center; width: 32px; height: 32px; border: 0; border-radius: 50%; background: rgba(255, 255, 255, .7); color: var(--text-2); cursor: pointer; }
</style>
