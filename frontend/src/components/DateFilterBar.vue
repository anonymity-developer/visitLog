<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useDateFilter } from '../composables/useDateFilter'

defineProps<{
  /** Link to the other view that shares this filter. */
  linkTo: '/map' | '/timeline'
}>()

const { from, to, isValid, label, setAll, setDay } = useDateFilter()
const singleDay = ref('')

// Mirror the shared filter (it can change from the timeline date headers or the other view).
watch(
  [from, to],
  ([nextFrom, nextTo]) => {
    singleDay.value = nextFrom && nextFrom === nextTo ? nextFrom : ''
  },
  { immediate: true },
)

function applySingleDay() {
  if (singleDay.value) setDay(singleDay.value)
}

function clearAll() {
  setAll()
}
</script>

<template>
  <section class="filter" aria-label="날짜 필터">
    <div class="filter-row">
      <label class="field field-inline">
        <span>시작일</span>
        <input v-model="from" type="date" :max="to || undefined" />
      </label>
      <label class="field field-inline">
        <span>종료일</span>
        <input v-model="to" type="date" :min="from || undefined" />
      </label>
    </div>
    <div class="filter-row">
      <button type="button" class="chip" :aria-pressed="!from && !to" @click="clearAll">전체</button>
      <label class="field field-inline">
        <span>하루만</span>
        <input v-model="singleDay" type="date" @change="applySingleDay" />
      </label>
    </div>
    <p class="filter-summary">
      <strong>{{ label }}</strong>
      <span v-if="!isValid" class="text-error" role="alert"> 시작일이 종료일보다 늦어요.</span>
      <RouterLink :to="linkTo" class="filter-link">
        {{ linkTo === '/map' ? '같은 기간 지도 보기' : '같은 기간 타임라인 보기' }}
      </RouterLink>
    </p>
    <p v-if="from || to" class="filter-note">기간을 정하면 날짜 미상 방문은 빠져요. ‘전체’를 누르면 함께 보여요.</p>
  </section>
</template>
