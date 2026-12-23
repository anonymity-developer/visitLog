<script setup lang="ts">
import { Camera, ChevronRight, NotebookPen } from 'lucide-vue-next'
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import VisitCalendar from './VisitCalendar.vue'
import BottomSheet from './ui/BottomSheet.vue'
import { toIsoDate } from '../composables/useDateFilter'

/**
 * The tab bar's + : upload photos, or write a journal. A journal first asks for its day (today is picked),
 * so a day with no visits can still get one.
 */
const open = defineModel<boolean>('open', { required: true })
const router = useRouter()
const step = ref<'choose' | 'date'>('choose')

watch(open, (value) => { if (value) step.value = 'choose' })

function go(to: string) {
  open.value = false
  void router.push(to)
}
</script>

<template>
  <BottomSheet v-model:open="open" :title="step === 'choose' ? '무엇을 남길까요?' : '어느 날의 일기인가요?'"
    :description="step === 'date' ? '날짜를 고르면 그날 일기를 써요.' : undefined">
    <ul v-if="step === 'choose'" class="cell-list create-list">
      <li>
        <button type="button" class="cell" @click="go('/upload')">
          <span class="create-icon is-photo" aria-hidden="true"><Camera :size="20" /></span>
          <span class="cell-main">
            <span class="cell-title">사진 올리기</span>
            <span class="cell-sub">사진으로 다녀온 곳을 기록해요</span>
          </span>
          <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
        </button>
      </li>
      <li>
        <button type="button" class="cell" @click="step = 'date'">
          <span class="create-icon is-journal" aria-hidden="true"><NotebookPen :size="20" /></span>
          <span class="cell-main">
            <span class="cell-title">일기 쓰기</span>
            <span class="cell-sub">기록이 없는 날에도 쓸 수 있어요</span>
          </span>
          <ChevronRight class="cell-chevron" :size="20" aria-hidden="true" />
        </button>
      </li>
    </ul>
    <template v-else>
      <VisitCalendar hide-today :selected="toIsoDate(new Date())" @select="go(`/days/${$event}?write=1`)" />
      <button type="button" class="button create-today" @click="go(`/days/${toIsoDate(new Date())}?write=1`)">오늘 일기 쓰기</button>
    </template>
  </BottomSheet>
</template>

<style scoped>
.create-list { margin: 4px 0 8px; }
.create-list .cell { width: 100%; border: 0; background: var(--card); font: inherit; text-align: left; cursor: pointer; }
.create-icon { display: grid; flex: none; place-items: center; width: 40px; height: 40px; border-radius: 12px; }
.create-icon.is-photo { background: var(--primary-soft); color: var(--primary); }
.create-icon.is-journal { background: #f3e8ff; color: #9333ea; }
.create-today { width: 100%; margin-top: 8px; }
</style>
