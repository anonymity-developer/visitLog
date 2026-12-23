<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import WeatherLabel from './WeatherLabel.vue'
import { apiRequest } from '../api/client'
import { useVisitWeather, type VisitWeather } from '../composables/useVisitWeather'
import RatingPicker from './RatingPicker.vue'
import { draftTitle } from '../composables/draftLabel'
import { fieldsOf, formOf, sameFields } from '../composables/recordForm'
import { formatLocalDate, formatLocalTime } from '../composables/dateFormat'
import type { Draft, Place } from '../types/api'
import type { DraftFields, DraftForm } from '../types/ui'
import GroupingEvidence from './GroupingEvidence.vue'
import PhotoThumb from './PhotoThumb.vue'
import NearbySuggestions from './NearbySuggestions.vue'
import PlacePicker from './PlacePicker.vue'
import StarScore from './ui/StarScore.vue'

const props = defineProps<{
  draft: Draft
  index: number
  places: Place[]
  selectedIds: ReadonlySet<number>
  /** Number of selected photos that would actually move into this draft. */
  movableCount: number
  active: boolean
  busy: boolean
  photoDeletionDisabled: boolean
  /** Place chosen before the upload ("다녀왔어요"); offered, never applied on its own. */
  suggestedPlace?: { id: number; name: string } | null
}>()

const emit = defineEmits<{
  'remove-photo': [photoId: number, fileName: string]
  'place-removed': [id: number]
  'toggle-photo': [photoId: number]
  'move-here': []
  /** baseVersion: the server version the edits started from, so concurrent edits get a 409. */
  save: [fields: DraftFields, baseVersion: number]
  confirm: [fields: DraftFields | null, baseVersion: number]
  delete: []
  'place-created': [place: Place]
  'dirty-change': [dirty: boolean]
}>()

const serverFields = (draft: Draft) => fieldsOf(formOf(draft))

const form = reactive<DraftForm>(formOf(props.draft))
// Server version and field values the local edits are based on. Save/confirm send baseVersion,
// never the latest parent version, so edits made elsewhere are not silently overwritten.
const baseVersion = ref(props.draft.version)
const baseFields = ref<DraftFields>(serverFields(props.draft))
const isOpen = computed(() => props.draft.status === 'OPEN')
const dirty = computed(() => isOpen.value && !sameFields(fieldsOf(form), baseFields.value))
/** Editable fields changed on the server while this card had unsaved edits. */
const stale = computed(() => dirty.value && !sameFields(serverFields(props.draft), baseFields.value))

function rebase(draft: Draft, resetForm: boolean) {
  baseVersion.value = draft.version
  baseFields.value = serverFields(draft)
  if (resetForm) Object.assign(form, formOf(draft))
}

watch(
  () => props.draft,
  (next) => {
    const nextFields = serverFields(next)
    if (sameFields(fieldsOf(form), nextFields)) {
      // Our own save came back, or the server already matches the form.
      rebase(next, true)
    } else if (sameFields(fieldsOf(form), baseFields.value)) {
      // No local edits: follow the server.
      rebase(next, true)
    } else if (sameFields(nextFields, baseFields.value)) {
      // Local edits, but only the version moved (e.g. photos moved): keep edits, accept the new version.
      rebase(next, false)
    }
    // Otherwise the editable fields changed elsewhere: keep baseVersion so saving yields a 409.
  },
)

watch(dirty, (value) => emit('dirty-change', value), { immediate: true })

const missingForConfirm = computed(() => {
  const missing: string[] = []
  if (props.draft.photos.length === 0) missing.push('사진 1장 이상')
  return missing
})

/**
 * Nearby Kakao places are offered while the draft has photo coordinates and its place is not a Kakao place yet
 * (for example the automatic "사진 촬영 위치" pin).
 */
const showNearby = computed(() => {
  if (!isOpen.value || !props.draft.photos.some((photo) => photo.hasGps)) return false
  const chosen = props.places.find((place) => place.id === form.placeId)
    ?? (props.draft.place?.id === form.placeId ? props.draft.place : null)
  return !chosen?.providerUrl
})

function onNearbyPicked(place: Place) {
  emit('place-created', place)
  form.placeId = place.id
}

const canConfirm = computed(() => isOpen.value && missingForConfirm.value.length === 0 && !props.busy)
const weather = useVisitWeather(() => !props.active || props.draft.visitId === null ? [] : [props.draft.visitId])
const draftWeather = ref<VisitWeather>()
const weatherMatchesSavedLocation = computed(() => form.localDate === props.draft.localDate
  && form.placeId === props.draft.place?.id && props.draft.place?.latitude != null && props.draft.place?.longitude != null)
watch([() => props.active && isOpen.value, () => props.draft.localDate, () => props.draft.place?.id,
  () => props.draft.place?.latitude, () => props.draft.place?.longitude], async ([active, date, , lat, lon], _, onCleanup) => {
  draftWeather.value = undefined
  if (!active || !date || lat == null || lon == null) return
  const controller = new AbortController()
  let timer: number | undefined
  onCleanup(() => {
    controller.abort()
    window.clearTimeout(timer)
  })
  const { signal } = controller
  async function load(remaining: number) {
    try {
      const result = await apiRequest<VisitWeather | undefined>('GET', `/drafts/${props.draft.id}/weather`, { signal })
      if (signal.aborted) return
      draftWeather.value = result
      if (!result && remaining) timer = window.setTimeout(() => void load(remaining - 1), 4500)
    } catch {
      // Weather is optional and the draft remains editable when lookup fails.
    }
  }
  await load(4)
}, { immediate: true })
const formElement = ref<HTMLFormElement | null>(null)
const canDelete = computed(() => isOpen.value && props.draft.photos.length === 0)
const fieldId = (name: string) => `draft-${props.draft.id}-${name}`

function save() {
  if (dirty.value) emit('save', fieldsOf(form), baseVersion.value)
}

function confirm() {
  if (!canConfirm.value || !formElement.value?.reportValidity()) return

  emit('confirm', dirty.value ? fieldsOf(form) : null, baseVersion.value)
}

function revert() {
  rebase(props.draft, true)
}
</script>

<template>
  <article class="draft-card" :data-status="draft.status" :aria-busy="busy">
    <header class="draft-head">
      <h2 class="draft-title">{{ draftTitle(draft, index) }}</h2>
      <span class="badge" :data-status="draft.status">{{ isOpen ? '편집 중' : '확정됨' }}</span>
      <span v-if="isOpen && draft.grouping?.kind === 'REVIEW'" class="badge" data-status="REVIEW">확인 필요</span>
      <span v-if="dirty" class="badge" data-status="DIRTY">저장 안 됨</span>
      <span class="muted small draft-meta">사진 {{ draft.photos.length }}장</span>
    </header>

    <!-- Photos -->
    <div v-if="draft.photos.length" class="draft-photos">
      <div v-for="photo in draft.photos" :key="photo.id" class="draft-photo-item">
      <label class="photo-select"
        :class="{ 'is-selected': selectedIds.has(photo.id), 'is-locked': !isOpen }"
      >
        <input
          v-if="isOpen"
          type="checkbox"
          :checked="selectedIds.has(photo.id)"
          :disabled="busy"
          :aria-label="`${photo.fileName} 선택`"
          @change="emit('toggle-photo', photo.id)"
        />
        <PhotoThumb :url="photo.thumbnailUrl" :alt="photo.fileName" size="md" />
      </label>
      <button v-if="isOpen" type="button" class="draft-photo-remove" :disabled="busy || photoDeletionDisabled"
        :aria-label="`${photo.fileName} 삭제`" @click="emit('remove-photo', photo.id, photo.fileName)">×</button>
      </div>
    </div>
    <p v-else class="muted draft-empty">사진이 없는 초안이에요. 다른 초안에서 사진을 골라 옮기거나 삭제하세요.</p>

    <GroupingEvidence v-if="isOpen && draft.grouping" :grouping="draft.grouping" :photos="draft.photos" />

    <div v-if="isOpen" class="actions">
      <button
        v-if="movableCount > 0"
        type="button"
        class="button button-small"
        :disabled="busy"
        @click="emit('move-here')"
      >
        선택한 사진 {{ movableCount }}장을 이 초안으로 이동
      </button>
      <button v-if="canDelete" type="button" class="button button-small button-danger" :disabled="busy" @click="emit('delete')">
        빈 초안 삭제
      </button>
    </div>

    <!-- Confirmed: read only -->
    <dl v-if="!isOpen" class="draft-summary">
      <div>
        <dt>날짜</dt>
        <dd>{{ formatLocalDate(draft.localDate) }}</dd>
      </div>
      <div>
        <dt>시각</dt>
        <dd>{{ formatLocalTime(draft.localTime) }}</dd>
      </div>
      <div>
        <dt>장소</dt>
        <dd>{{ draft.place?.name ?? '장소 미정' }}</dd>
      </div>
      <div v-if="draft.visitId !== null && weather[draft.visitId]">
        <dt>날씨</dt>
        <dd><WeatherLabel :weather="weather[draft.visitId]" /></dd>
      </div>
      <div v-if="draft.note">
        <dt>메모</dt>
        <dd class="pre-line">{{ draft.note }}</dd>
      </div>
      <div v-if="draft.rating">
        <dt>내 별점</dt>
        <dd><StarScore :value="draft.rating" /></dd>
      </div>
      <RouterLink v-if="draft.visitId !== null" :to="`/visits/${draft.visitId}`" class="button button-small">기록 보기</RouterLink>
    </dl>

    <!-- Open: edit form -->
    <form v-else ref="formElement" class="draft-form" novalidate @submit.prevent="save">
      <div class="form-grid">
        <label class="field" :for="fieldId('date')">
          <span>날짜 <em class="optional">필수</em></span>
          <input :id="fieldId('date')" v-model="form.localDate" type="date" required :disabled="busy" />
        </label>
        <div class="field">
          <span class="draft-label-row">
            <label :for="fieldId('time')">시각</label>
            <button v-if="form.localTime" type="button" class="link-button draft-time-clear" :disabled="busy"
              @click="form.localTime = ''">지우기</button>
          </span>
          <input :id="fieldId('time')" v-model="form.localTime" type="time" :disabled="busy" />
        </div>
      </div>

      <div class="field">
        <label :for="fieldId('place')">장소</label>
        <button v-if="isOpen && suggestedPlace && form.placeId !== suggestedPlace.id" type="button"
          class="suggested-place" :disabled="busy" @click="form.placeId = suggestedPlace.id">
          <strong>{{ suggestedPlace.name }}</strong>에서 찍은 사진이면 눌러서 장소 지정
        </button>
        <NearbySuggestions v-if="showNearby" :draft-id="draft.id" :disabled="busy" @picked="onNearbyPicked" />
        <PlacePicker
          v-model="form.placeId"
          :draft-id="draft.id"
          :input-id="fieldId('place')"
          :places="places"
          :current="draft.place"
          :disabled="busy"
          @created="emit('place-created', $event)"
          @removed="emit('place-removed', $event)"
        />
      </div>

      <div class="field">
        <span>날씨</span>
        <WeatherLabel v-if="weatherMatchesSavedLocation && draftWeather" :weather="draftWeather" />
        <small v-else class="muted">{{
          !form.localDate || !form.placeId ? '날짜와 장소가 필요해요.'
            : weatherMatchesSavedLocation ? '날씨 정보 없음'
              : '날짜와 좌표가 있는 장소를 저장하면 날씨를 조회해요.'
        }}</small>
      </div>
      <RatingPicker v-model="form.rating" :name="fieldId('rating')" :disabled="busy" />
      <label class="field" :for="fieldId('note')">
        <span>메모</span>
        <textarea :id="fieldId('note')" v-model="form.note" rows="3" maxlength="1000" :disabled="busy"></textarea>
      </label>

      <p v-if="stale" class="small text-error" role="alert">
        다른 곳에서 이 초안이 바뀌었어요. 저장하면 충돌로 안내되고 최신 내용을 다시 불러와요.
        <button type="button" class="link-button" :disabled="busy" @click="revert">내 변경 버리고 최신 내용 보기</button>
      </p>
      <p v-if="missingForConfirm.length" class="small muted">확정하려면 {{ missingForConfirm.join(', ') }}이 필요해요.</p>

      <!-- Confirm also saves pending edits, so a draft never needs saving first. -->
      <div class="form-actions">
        <button type="button" class="button" :disabled="!dirty || busy" @click="revert">취소</button>
        <button type="submit" class="button" :disabled="!dirty || busy">임시저장</button>
        <button type="button" class="button button-primary" :disabled="!canConfirm" @click="confirm">확정</button>
      </div>
    </form>
  </article>
</template>

<style scoped>
.suggested-place { display: block; width: 100%; margin-bottom: 8px; padding: 10px 14px; border: 1px dashed var(--primary); border-radius: 12px; background: var(--primary-soft); color: var(--primary); font: inherit; font-size: 14px; text-align: left; cursor: pointer; }

.draft-title { overflow-wrap: anywhere; }
.draft-photo-item { position: relative; }
.draft-photo-remove {
  position: absolute;
  top: 2px;
  right: 2px;
  width: 30px;
  height: 30px;
  border: 1px solid #fff;
  border-radius: 50%;
  background: #171c24;
  color: #fff;
  line-height: 1;
}
.draft-photo-remove:disabled { opacity: .5; }
.draft-form .form-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.draft-form .form-grid input { width: 100%; min-width: 0; }
.draft-form .form-grid { align-items: start; }
.draft-label-row { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.draft-time-clear { padding: 0; font-size: 13px; line-height: inherit; }
@media (max-width: 420px) {
  .draft-form .form-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
