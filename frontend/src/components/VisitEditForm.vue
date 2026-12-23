<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { fieldsOf, formOf, sameFields } from '../composables/recordForm'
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
  save: [fields: DraftFields]
  cancel: []
  'load-latest': []
  'place-created': [place: Place]
  'place-removed': [id: number]
  'dirty-change': [dirty: boolean]
}>()

const form = reactive<DraftForm>(formOf(props.visit))
const baseFields = fieldsOf(formOf(props.visit))
const dirty = computed(() => !sameFields(fieldsOf(form), baseFields))
const dateInput = ref<HTMLInputElement | null>(null)
const fieldId = (name: string) => `visit-${props.visit.id}-${name}`

watch(dirty, (value) => emit('dirty-change', value), { immediate: true })
onMounted(() => dateInput.value?.focus())

function save() {
  if (dirty.value && !props.busy && form.localDate) emit('save', fieldsOf(form))
}
</script>

<template>
  <section class="visit-edit">
  <h2 :id="fieldId('form-title')" class="section-title">기록 수정</h2>
  <form class="panel" :aria-labelledby="fieldId('form-title')" :aria-busy="busy" @submit.prevent="save">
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
      <button type="submit" class="button button-primary" :disabled="!dirty || busy || !form.localDate">{{ saving ? '저장 중…' : '수정' }}</button>
    </div>
  </form>
  </section>
</template>

<style scoped>
/* The title sits outside the card, so the first row starts at the top. */
.form-grid:first-child .field { margin-top: 0; }
</style>
