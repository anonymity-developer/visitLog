<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { Plus, X } from 'lucide-vue-next'
import type { VisitPhotoSlot } from '../api/visits'
import { fieldsOf, formOf, sameFields } from '../composables/recordForm'
import { useToast } from '../composables/useToast'
import { thumbnailSrc } from '../composables/useCurrentUser'
import { ACCEPT_ATTR, ACCEPTED_TYPES, MAX_FILE_BYTES, MAX_FILES } from '../composables/uploadLimits'
import type { Place, Visit } from '../types/api'
import type { DraftFields, DraftForm } from '../types/ui'
import PlacePicker from './PlacePicker.vue'
import RatingPicker from './RatingPicker.vue'

const props = defineProps<{
  /** The version the edits start from. Remount (change the key) to start over from another one. */
  visit: Visit
  places: Place[]
  busy: boolean
  saving: boolean
  /** The last save got a 409: the visit changed elsewhere. */
  conflict: boolean
}>()

const emit = defineEmits<{
  /** photos is null when the photos stay as they were. */
  save: [fields: DraftFields, photos: VisitPhotoSlot[] | null]
  cancel: []
  'load-latest': []
  'place-created': [place: Place]
  'place-removed': [id: number]
  'dirty-change': [dirty: boolean]
}>()

const form = reactive<DraftForm>(formOf(props.visit))
const baseFields = fieldsOf(formOf(props.visit))
const dateInput = ref<HTMLInputElement | null>(null)
const fieldId = (name: string) => `visit-${props.visit.id}-${name}`
const toast = useToast()

/** One tile: a photo the visit already has, or a file picked here (previewed by an object URL). */
interface Slot {
  key: string
  url: string
  name: string
  photoId: number | null
  file: File | null
  broken: boolean
}

const basePhotoIds = props.visit.photos.map((photo) => photo.id)
const slots = ref<Slot[]>(
  props.visit.photos.map((photo) => ({
    key: `photo-${photo.id}`,
    url: thumbnailSrc(photo.thumbnailUrl),
    name: photo.fileName,
    photoId: photo.id,
    file: null,
    broken: false,
  })),
)
/** The tile showing its '대표로' button. */
const selected = ref<string | null>(null)
let nextKey = 0

const photosChanged = computed(
  () => slots.value.length !== basePhotoIds.length || slots.value.some((slot, index) => slot.photoId !== basePhotoIds[index]),
)
const largeCount = computed(() => slots.value.filter((slot) => slot.file && slot.file.size > MAX_FILE_BYTES).length)
const photosOk = computed(() => slots.value.length > 0 && slots.value.length <= MAX_FILES && largeCount.value === 0)
const fieldsChanged = computed(() => !sameFields(fieldsOf(form), baseFields))
const dirty = computed(() => fieldsChanged.value || photosChanged.value)
const canSave = computed(() => dirty.value && !props.busy && !!form.localDate && photosOk.value)

watch(dirty, (value) => emit('dirty-change', value), { immediate: true })
onMounted(() => dateInput.value?.focus())
onBeforeUnmount(() => {
  for (const slot of slots.value) if (slot.file) URL.revokeObjectURL(slot.url)
})

function onFilesChosen(event: Event) {
  const input = event.target as HTMLInputElement
  const chosen = Array.from(input.files ?? [])
  input.value = ''
  if (!chosen.length) return
  const accepted = chosen.filter((file) => !file.type || ACCEPTED_TYPES.includes(file.type))
  if (accepted.length < chosen.length) toast.show('JPEG·PNG·WebP 사진만 넣을 수 있어요.')
  const room = MAX_FILES - slots.value.length
  if (accepted.length > room) toast.show(`한 기록에는 사진을 ${MAX_FILES}장까지 넣을 수 있어요. 앞의 ${room}장만 담았어요.`)
  slots.value = [
    ...slots.value,
    ...accepted.slice(0, room).map((file) => ({
      key: `new-${nextKey++}`,
      url: URL.createObjectURL(file),
      name: file.name,
      photoId: null,
      file,
      broken: false,
    })),
  ]
  selected.value = null
}

function removeSlot(index: number) {
  const [removed] = slots.value.splice(index, 1)
  if (removed?.file) URL.revokeObjectURL(removed.url)
  selected.value = null
}

function toggleSelected(index: number) {
  const key = slots.value[index]?.key ?? null
  selected.value = index === 0 || selected.value === key ? null : key
}

function makeCover(index: number) {
  const [slot] = slots.value.splice(index, 1)
  if (slot) slots.value.unshift(slot)
  selected.value = null
}

function save() {
  if (!canSave.value) return
  const photos = photosChanged.value
    ? slots.value.map((slot): VisitPhotoSlot => (slot.photoId !== null ? { photoId: slot.photoId } : { file: slot.file as File }))
    : null
  emit('save', fieldsOf(form), photos)
}
</script>

<template>
  <section class="visit-edit">
  <h2 :id="fieldId('form-title')" class="section-title">기록 수정</h2>
  <form class="panel" :aria-labelledby="fieldId('form-title')" :aria-busy="busy" @submit.prevent="save">
    <div class="field photo-field">
      <span :id="fieldId('photos')">사진 <span class="count tnum">{{ slots.length }} / {{ MAX_FILES }}</span></span>
      <ul class="pick-grid" :aria-labelledby="fieldId('photos')">
        <li
          v-for="(slot, index) in slots"
          :key="slot.key"
          class="pick-tile"
          :class="{ 'is-large': slot.file && slot.file.size > MAX_FILE_BYTES, 'is-selected': selected === slot.key }"
        >
          <button type="button" class="pick-open" :disabled="busy" :aria-label="index === 0 ? `${slot.name} (대표 사진)` : `${slot.name} 대표로 고르기`" @click="toggleSelected(index)">
            <img v-if="!slot.broken" :src="slot.url" :alt="slot.name" @error="slot.broken = true" />
            <span v-else class="pick-fallback">{{ slot.name }}</span>
          </button>
          <span v-if="index === 0" class="pick-cover">대표</span>
          <button v-else-if="selected === slot.key" type="button" class="pick-make-cover" :disabled="busy" @click="makeCover(index)">대표로</button>
          <button type="button" class="pick-remove" :disabled="busy" :aria-label="`${slot.name} 빼기`" @click="removeSlot(index)">
            <X :size="14" aria-hidden="true" />
          </button>
        </li>
        <li v-if="slots.length < MAX_FILES">
          <label class="pick-add" :class="{ 'is-disabled': busy }">
            <input type="file" class="sr-only" multiple :accept="ACCEPT_ATTR" :disabled="busy" @change="onFilesChosen" />
            <Plus :size="22" aria-hidden="true" />
            <span>추가</span>
          </label>
        </li>
      </ul>
      <p v-if="!slots.length" class="small text-error">수정하려면 사진이 1장 이상 필요해요.</p>
      <p v-else-if="largeCount" class="small text-error">10MB가 넘는 사진 {{ largeCount }}장은 넣을 수 없어요. 빨간 테두리 사진을 빼 주세요.</p>
      <p v-else class="small muted">사진을 누르면 대표 사진으로 바꿀 수 있어요. 새로 넣은 사진은 날짜·장소를 바꾸지 않아요.</p>
    </div>

    <div class="form-grid">
      <label class="field" :for="fieldId('date')">
        <span>날짜 <em class="optional">필수</em></span>
        <input :id="fieldId('date')" ref="dateInput" v-model="form.localDate" type="date" required :disabled="busy" />
      </label>
      <label class="field" :for="fieldId('time')">
        <span>시각</span>
        <input :id="fieldId('time')" v-model="form.localTime" type="time" :disabled="busy" />
      </label>
    </div>

    <div class="field">
      <label :for="fieldId('place')">장소</label>
      <PlacePicker
        v-model="form.placeId"
        :input-id="fieldId('place')"
        :places="places"
        :current="visit.place"
        :disabled="busy"
        @created="emit('place-created', $event)"
        @removed="emit('place-removed', $event)"
      />
    </div>

    <label class="field" :for="fieldId('companion')">
      <span>동행인</span>
      <input :id="fieldId('companion')" v-model="form.companion" type="text" placeholder="예: 가족" :disabled="busy" />
    </label>
    <RatingPicker v-model="form.rating" :name="fieldId('rating')" :disabled="busy" />
    <label class="field" :for="fieldId('note')">
      <span>메모</span>
      <textarea :id="fieldId('note')" v-model="form.note" rows="3" maxlength="1000" :disabled="busy"></textarea>
    </label>

    <div v-if="conflict" class="notice" data-kind="error" role="alert">
      <span>
        다른 곳에서 이 기록이 바뀌어 저장하지 않았어요. 입력한 내용은 그대로 있어요. 최신 내용을 불러오면 지금 입력한 내용은 사라져요.
        <button type="button" class="link-button" :disabled="busy" @click="emit('load-latest')">최신 내용 불러오기</button>
      </span>
    </div>

    <p v-if="!form.localDate" class="small muted">수정하려면 날짜가 필요해요.</p>
    <div class="form-actions">
      <button type="button" class="button" :disabled="busy" @click="emit('cancel')">취소</button>
      <button type="submit" class="button button-primary" :disabled="!canSave">{{ saving ? '저장 중…' : '수정' }}</button>
    </div>
  </form>
  </section>
</template>

<style scoped>
/* The title sits outside the card, so the first row starts at the top. */
.photo-field { margin-top: 0; }
.photo-field .count { margin-left: 4px; color: var(--text-3); font-weight: 600; }
.photo-field p { margin: 0 2px; }

/* Same tiles as the upload picker. */
.pick-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 6px; margin: 0; padding: 0; list-style: none; }
.pick-tile, .pick-add { position: relative; aspect-ratio: 1; border-radius: 12px; overflow: hidden; background: var(--fill); }
.pick-open { display: block; width: 100%; height: 100%; padding: 0; border: 0; background: none; cursor: pointer; }
.pick-tile img { display: block; width: 100%; height: 100%; object-fit: cover; }
.pick-tile.is-large { box-shadow: inset 0 0 0 3px var(--red); }
.pick-tile.is-large img { opacity: .85; }
.pick-tile.is-selected img { filter: brightness(.7); }
.pick-fallback { display: grid; place-items: center; height: 100%; padding: 6px; color: var(--text-3); font-size: 11px; text-align: center; word-break: break-all; }
.pick-remove { position: absolute; top: 4px; right: 4px; display: grid; place-items: center; width: 24px; height: 24px; padding: 0; border: 0; border-radius: 50%; background: rgba(0, 0, 0, .55); color: #fff; cursor: pointer; }
.pick-cover { position: absolute; left: 4px; bottom: 4px; padding: 2px 7px; border-radius: 8px; background: var(--primary); color: #fff; font-size: 11px; font-weight: 700; pointer-events: none; }
.pick-make-cover { position: absolute; left: 50%; bottom: 6px; transform: translateX(-50%); padding: 5px 9px; border: 0; border-radius: 10px; background: #fff; color: var(--text); font: inherit; font-size: 12px; font-weight: 700; white-space: nowrap; cursor: pointer; box-shadow: 0 2px 8px rgba(0, 0, 0, .2); }
.pick-add { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 2px; color: var(--text-2); font-size: 13px; font-weight: 600; cursor: pointer; }
.pick-add:active { background: var(--fill-strong); }
.pick-add.is-disabled { opacity: .4; cursor: default; }
</style>
