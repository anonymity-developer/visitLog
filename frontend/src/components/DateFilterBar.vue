<script setup lang="ts">
import { CalendarRange } from 'lucide-vue-next'
import { DatePicker } from 'v-calendar'
import { computed, ref } from 'vue'
import { formatShortDate, toIsoDate, useDateFilter } from '../composables/useDateFilter'
import BottomSheet from './ui/BottomSheet.vue'

/** Shared date filter for the timeline and the map: presets as chips, custom range in a calendar sheet. */
defineProps<{
  /** Kept for callers; both screens are one tab apart now. */
  linkTo?: '/map' | '/timeline'
  /** Chips float over the map. */
  floating?: boolean
}>()

const { from, to, isValid, setAll, setRange } = useDateFilter()

function startOfMonth(offset: number) {
  const now = new Date()
  return new Date(now.getFullYear(), now.getMonth() + offset, 1)
}

const presets = computed(() => {
  const today = new Date()
  const thisMonth = startOfMonth(0)
  const lastMonth = startOfMonth(-1)
  const lastMonthEnd = new Date(thisMonth.getFullYear(), thisMonth.getMonth(), 0)
  const weekAgo = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 6)
  return [
    { key: 'all', label: '전체', from: '', to: '' },
    { key: 'week', label: '최근 7일', from: toIsoDate(weekAgo), to: toIsoDate(today) },
    { key: 'month', label: '이번 달', from: toIsoDate(thisMonth), to: toIsoDate(today) },
    { key: 'last', label: '지난 달', from: toIsoDate(lastMonth), to: toIsoDate(lastMonthEnd) },
  ]
})

const activePreset = computed(() => presets.value.find((p) => p.from === from.value && p.to === to.value)?.key ?? null)
const isCustom = computed(() => activePreset.value === null)
/** Short chip label for a custom range: "12월 23일" or "12월 1일 ~ 12월 9일". */
const customLabel = computed(() => {
  if (from.value && from.value === to.value) return formatShortDate(from.value)
  if (from.value && to.value) return `${formatShortDate(from.value)} ~ ${formatShortDate(to.value)}`
  return from.value ? `${formatShortDate(from.value)}부터` : `${formatShortDate(to.value)}까지`
})

function apply(preset: { from: string; to: string }) {
  if (!preset.from && !preset.to) setAll()
  else setRange(preset.from, preset.to)
}

// Range sheet
const sheetOpen = ref(false)
const range = ref<{ start: Date; end: Date } | null>(null)

function parse(date: string): Date | null {
  if (!date) return null
  const [y, m, d] = date.split('-').map(Number)
  return new Date(y, m - 1, d)
}

function openSheet() {
  const start = parse(from.value)
  const end = parse(to.value)
  range.value = start && end ? { start, end } : null
  sheetOpen.value = true
}

function applyRange() {
  if (!range.value) return
  setRange(toIsoDate(range.value.start), toIsoDate(range.value.end))
  sheetOpen.value = false
}
</script>

<template>
  <section class="date-filter" :class="{ 'is-floating': floating }" aria-label="날짜 필터">
    <div class="chip-row">
      <!-- A chosen day or range goes first so it is visible without scrolling. -->
      <button v-if="isCustom" type="button" class="chip" aria-pressed="true" @click="openSheet">
        <CalendarRange :size="16" aria-hidden="true" />
        {{ customLabel }}
      </button>
      <button
        v-for="preset in presets"
        :key="preset.key"
        type="button"
        class="chip"
        :aria-pressed="activePreset === preset.key"
        @click="apply(preset)"
      >{{ preset.label }}</button>
      <button v-if="!isCustom" type="button" class="chip" aria-pressed="false" @click="openSheet">
        <CalendarRange :size="16" aria-hidden="true" />
        기간 선택
      </button>
    </div>
    <p v-if="!isValid" class="text-error small" role="alert">시작일이 종료일보다 늦어요.</p>
  </section>

  <BottomSheet v-model:open="sheetOpen" title="기간을 골라 주세요" description="시작일과 종료일을 차례로 누르세요.">
    <DatePicker
      v-model.range="range"
      class="vl-calendar"
      locale="ko"
      color="blue"
      expanded
      borderless
      transparent
      :masks="{ title: 'YYYY년 MMMM' }"
    />
    <template #footer>
      <button type="button" class="button" @click="sheetOpen = false">닫기</button>
      <button type="button" class="button button-primary" :disabled="!range" @click="applyRange">이 기간 보기</button>
    </template>
  </BottomSheet>
</template>

<style scoped>
.date-filter { margin: 0 0 16px; }
.date-filter.is-floating .chip { box-shadow: 0 2px 10px rgba(2, 32, 71, .1); }
.date-filter.is-floating { margin: 0; }
</style>
