<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import RatingPicker from './RatingPicker.vue'
import { fieldsOf, formOf, sameFields } from '../composables/recordForm'
import { formatLocalDate, formatLocalTime } from '../composables/useDateFilter'
import type { Draft, Place } from '../types/api'
import type { DraftFields, DraftForm } from '../types/ui'
import GroupingEvidence from './GroupingEvidence.vue'
import PhotoThumb from './PhotoThumb.vue'
import PlacePicker from './PlacePicker.vue'

const props = defineProps<{
  draft: Draft
  index: number
  places: Place[]
  selectedIds: ReadonlySet<number>
  /** Number of selected photos that would actually move into this draft. */
  movableCount: number
  busy: boolean
}>()

const emit = defineEmits<{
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

const canConfirm = computed(() => isOpen.value && missingForConfirm.value.length === 0 && !props.busy)
const confirmLabel = computed(() => {
  const label = form.localDate ? '확정' : '날짜 미상으로 확정'
  return dirty.value ? `저장하고 ${label}` : label
})
const formElement = ref<HTMLFormElement | null>(null)
const canDelete = computed(() => isOpen.value && props.draft.photos.length === 0)
const fieldId = (name: string) => `draft-${props.draft.id}-${name}`

function save() {
  if (dirty.value) emit('save', fieldsOf(form), baseVersion.value)
}

function confirm() {
  if (!canConfirm.value) return
  // A half-typed date reads as ''. Let the browser point it out instead of confirming as date unknown.
  if (formElement.value && !formElement.value.reportValidity()) return
  emit('confirm', dirty.value ? fieldsOf(form) : null, baseVersion.value)
}

function revert() {
  rebase(props.draft, true)
}
</script>

<template>
  <article class="draft-card" :data-status="draft.status" :aria-busy="busy">
    <header class="draft-head">
      <h2 class="draft-title">초안 {{ index + 1 }}</h2>
      <span class="badge" :data-status="draft.status">{{ isOpen ? '편집 중' : '확정됨' }}</span>
      <span v-if="isOpen && draft.grouping?.kind === 'REVIEW'" class="badge" data-status="REVIEW">확인 필요</span>
      <span v-if="dirty" class="badge" data-status="DIRTY">저장 안 됨</span>
      <span class="muted small draft-meta">사진 {{ draft.photos.length }}장</span>
    </header>

    <!-- Photos -->
    <div v-if="draft.photos.length" class="draft-photos">
      <label
        v-for="photo in draft.photos"
        :key="photo.id"
        class="photo-select"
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
      <div v-if="draft.companion">
        <dt>동행인</dt>
        <dd>{{ draft.companion }}</dd>
      </div>
      <div v-if="draft.note">
        <dt>소감</dt>
        <dd class="pre-line">{{ draft.note }}</dd>
      </div>
      <div v-if="draft.rating">
        <dt>내 별점</dt>
        <dd>★ {{ draft.rating }} / 5</dd>
      </div>
      <RouterLink v-if="draft.visitId !== null" :to="`/visits/${draft.visitId}`" class="button button-small">방문 기록 보기</RouterLink>
    </dl>

    <!-- Open: edit form -->
    <form v-else ref="formElement" class="draft-form" @submit.prevent="save">
      <div class="form-grid">
        <label class="field" :for="fieldId('date')">
          <span>방문 날짜 <em class="optional">선택, 비우면 날짜 미상</em></span>
          <input :id="fieldId('date')" v-model="form.localDate" type="date" :disabled="busy" />
        </label>
        <label class="field" :for="fieldId('time')">
          <span>시각 <em class="optional">선택</em></span>
          <input :id="fieldId('time')" v-model="form.localTime" type="time" :disabled="busy" />
        </label>
      </div>

      <div class="field">
        <label :for="fieldId('place')">장소 <em class="optional">선택, 비우면 장소 미정</em></label>
        <PlacePicker
          v-model="form.placeId"
          :draft-id="draft.id"
          :input-id="fieldId('place')"
          :places="places"
          :current="draft.place"
          :disabled="busy"
          @created="emit('place-created', $event)"
        />
      </div>

      <label class="field" :for="fieldId('companion')">
        <span>동행인</span>
        <input :id="fieldId('companion')" v-model="form.companion" type="text" placeholder="예: 가족" :disabled="busy" />
      </label>
      <RatingPicker v-model="form.rating" :name="fieldId('rating')" :disabled="busy" />
      <label class="field" :for="fieldId('note')">
        <span>소감 <em class="optional">선택</em></span>
        <textarea :id="fieldId('note')" v-model="form.note" rows="3" maxlength="1000" :disabled="busy"></textarea>
      </label>

      <p v-if="stale" class="small text-error" role="alert">
        다른 곳에서 이 초안이 바뀌었어요. 저장하면 충돌로 안내되고 최신 내용을 다시 불러와요.
        <button type="button" class="link-button" :disabled="busy" @click="revert">내 변경 버리고 최신 내용 보기</button>
      </p>
      <p v-if="missingForConfirm.length" class="small muted">확정하려면 {{ missingForConfirm.join(', ') }}이 필요해요.</p>

      <div class="actions">
        <button type="submit" class="button" :disabled="!dirty || busy">저장</button>
        <button type="button" class="button button-primary" :disabled="!canConfirm" @click="confirm">
          {{ confirmLabel }}
        </button>
        <button v-if="dirty" type="button" class="link-button" :disabled="busy" @click="revert">변경 취소</button>
      </div>
    </form>
  </article>
</template>
