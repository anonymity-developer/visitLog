<script setup lang="ts">
import { CalendarRange } from 'lucide-vue-next'
import { DatePicker } from 'v-calendar'
import { computed, nextTick, ref, watch } from 'vue'
import { formatShortDate, toIsoDate, useDateFilter } from '../composables/useDateFilter'
import BottomSheet from './ui/BottomSheet.vue'

/** Shared date filter for the timeline and the map: presets as chips, custom range in a calendar sheet. */
defineProps<{
  /** Kept for callers; both screens are one tab apart now. */
  linkTo?: '/map' | '/timeline'
  /** Chips float over the map. */
  floating?: boolean
  /** Hide the period chip unless a custom period is already set (Days jumps by date instead). */
  presetsOnly?: boolean
}>()

// Two roots (chips + sheet): pass classes such as list-filter to the chips.
defineOptions({ inheritAttrs: false })

const { from, to, isValid, setAll, setRange } = useDateFilter()

/** Fixed chip order: 전체 · 이번 주 · 이번 달 · 이번 년도, then the period chip. Weeks start on Monday. */
const presets = computed(() => {
  const today = new Date()
  const y = today.getFullYear()
  const m = today.getMonth()
  const monday = new Date(y, m, today.getDate() - ((today.getDay() + 6) % 7))
  return [
    { key: 'all', label: '전체', from: '', to: '' },
    { key: 'week', label: '이번 주', from: toIsoDate(monday), to: toIsoDate(new Date(y, m, monday.getDate() + 6)) },
    { key: 'month', label: '이번 달', from: toIsoDate(new Date(y, m, 1)), to: toIsoDate(new Date(y, m + 1, 0)) },
    { key: 'year', label: '이번 년도', from: toIsoDate(new Date(y, 0, 1)), to: toIsoDate(new Date(y, 11, 31)) },
  ]
})

const activePreset = computed(() => presets.value.find((p) => p.from === from.value && p.to === to.value)?.key ?? null)
const isCustom = computed(() => activePreset.value === null)
/** "12.1" or "2025.12.1" outside this year, to keep a range chip short. */
function compact(date: string) {
  const [y, m, d] = date.split('-').map(Number)
  return `${y === new Date().getFullYear() ? '' : `${y}.`}${m}.${d}`
}

/** Chip label for a custom period: "12월 23일" for one day, "12.1 ~ 12.9" for a range. */
const customLabel = computed(() => {
  if (from.value && from.value === to.value) return formatShortDate(from.value)
  if (from.value && to.value) return `${compact(from.value)} ~ ${compact(to.value)}`
  return from.value ? `${compact(from.value)}부터` : `${compact(to.value)}까지`
})

// The row scrolls sideways on narrow screens; keep the chosen chip in view.
const row = ref<HTMLElement | null>(null)
watch([from, to], async () => {
  await nextTick()
  row.value?.querySelector('[aria-pressed="true"]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}, { immediate: true, flush: 'post' })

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
  <section v-bind="$attrs" class="date-filter" :class="{ 'is-floating': floating }" aria-label="날짜 필터">
    <div ref="row" class="chip-row">
      <button
        v-for="preset in presets"
        :key="preset.key"
        type="button"
        class="chip"
        :aria-pressed="activePreset === preset.key"
        @click="apply(preset)"
      >{{ preset.label }}</button>
      <!-- Always last, so picking a day or range never reorders the chips. -->
      <button v-if="!presetsOnly || isCustom" type="button" class="chip" :aria-pressed="isCustom" @click="openSheet">
        <CalendarRange :size="16" aria-hidden="true" />
        {{ isCustom ? customLabel : '기간 선택' }}
      </button>
    </div>
    <p v-if="!isValid" class="text-error small" role="alert">시작일이 종료일보다 늦어요.</p>
  </section>

  <BottomSheet v-model:open="sheetOpen" title="기간을 골라 주세요" description="시작일과 종료일을 차례로 누르세요.">
    <div data-vaul-no-drag>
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
    </div>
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
