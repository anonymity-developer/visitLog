<script setup lang="ts">
import { Check, Plus } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import { colorHex, createSavedList, LIST_COLORS, listSavedLists, setPlaceLists, type ListColor, type SavedList } from '../api/lists'
import { useToast } from '../composables/useToast'
import FolderForm from './FolderForm.vue'
import BottomSheet from './ui/BottomSheet.vue'

/** Picks the saved lists (찜 폴더) that hold one place. */
const props = defineProps<{ placeId: number | null; placeName: string; listIds: number[] }>()
const emit = defineEmits<{ saved: [listIds: number[]] }>()
const open = defineModel<boolean>('open', { required: true })
const toast = useToast()

const lists = ref<SavedList[]>([])
const chosen = ref<Set<number>>(new Set())
const state = ref<'loading' | 'ready' | 'error'>('loading')
const failure = ref('')
const busy = ref(false)
const creating = ref(false)
const newName = ref('')
const newColor = ref<ListColor>('red')

const changed = computed(() => {
  const before = new Set(props.listIds)
  return before.size !== chosen.value.size || [...chosen.value].some((id) => !before.has(id))
})

watch(open, async (isOpen) => {
  if (!isOpen) return
  chosen.value = new Set(props.listIds)
  failure.value = ''
  creating.value = false
  state.value = 'loading'
  try {
    lists.value = await listSavedLists()
    state.value = 'ready'
    // First save: start with a folder ready to name.
    if (lists.value.length === 0) startCreate('가고 싶은 곳')
  } catch (error) {
    failure.value = errorMessage(error)
    state.value = 'error'
  }
}, { immediate: true })

function toggle(id: number) {
  const next = new Set(chosen.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  chosen.value = next
}

function startCreate(name = '') {
  newName.value = name
  newColor.value = LIST_COLORS[lists.value.length % LIST_COLORS.length].value
  creating.value = true
}

async function create(name: string, color: ListColor) {
  newName.value = name
  newColor.value = color
  if (busy.value) return
  busy.value = true
  failure.value = ''
  try {
    const list = await createSavedList(name, color)
    lists.value = [...lists.value, list]
    chosen.value = new Set([...chosen.value, list.id])
    creating.value = false
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    busy.value = false
  }
}

async function save() {
  if (props.placeId === null || busy.value) return
  busy.value = true
  failure.value = ''
  try {
    const result = await setPlaceLists(props.placeId, [...chosen.value])
    emit('saved', result.listIds)
    toast.show(result.listIds.length ? '찜했어요.' : '찜을 해제했어요.')
    open.value = false
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <BottomSheet v-model:open="open" title="찜 폴더에 저장" :description="placeName">
    <p v-if="state === 'loading'" class="muted">폴더를 불러오는 중이에요…</p>
    <template v-else>
      <ul class="folder-list">
        <li v-for="list in lists" :key="list.id">
          <button type="button" class="folder-row" :aria-pressed="chosen.has(list.id)" @click="toggle(list.id)">
            <span class="folder-dot" :style="{ background: colorHex(list.color) }" aria-hidden="true"></span>
            <span class="folder-name">{{ list.name }}</span>
            <span class="folder-count tnum">{{ list.placeCount }}</span>
            <span class="folder-check" aria-hidden="true"><Check v-if="chosen.has(list.id)" :size="16" stroke-width="3" /></span>
          </button>
        </li>
      </ul>

      <div v-if="creating" class="folder-new">
        <FolderForm :name="newName" :color="newColor" submit-label="만들기" :busy="busy" @submit="create" />
        <button v-if="lists.length" type="button" class="link-button folder-cancel" @click="creating = false">취소</button>
      </div>
      <button v-else type="button" class="folder-add" @click="startCreate()">
        <Plus :size="18" aria-hidden="true" /> 새 폴더
      </button>
      <p v-if="failure" class="small text-error" role="alert">{{ failure }}</p>
    </template>

    <template #footer>
      <button type="button" class="button button-primary button-block" :disabled="!changed || busy || creating || state !== 'ready'" @click="save">
        {{ busy ? '저장 중…' : '저장' }}
      </button>
    </template>
  </BottomSheet>
</template>

<style scoped>
.folder-list { display: grid; gap: 4px; margin: 0; padding: 0; list-style: none; }
.folder-row { display: flex; align-items: center; gap: 12px; width: 100%; min-height: 52px; padding: 0 12px; border: 0; border-radius: 14px; background: none; color: var(--text); font: inherit; text-align: left; cursor: pointer; }
.folder-row:active { background: var(--fill); }
.folder-dot { flex: none; width: 14px; height: 14px; border-radius: 50%; }
.folder-name { flex: 1; min-width: 0; overflow: hidden; font-size: 16px; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.folder-count { color: var(--text-3); font-size: 14px; }
.folder-check { display: grid; place-items: center; flex: none; width: 24px; height: 24px; border-radius: 50%; background: var(--fill); color: #fff; }
.folder-row[aria-pressed="true"] .folder-check { background: var(--primary); }
.folder-add { display: inline-flex; align-items: center; gap: 6px; margin-top: 8px; padding: 10px 12px; border: 0; border-radius: 12px; background: none; color: var(--primary); font: inherit; font-size: 15px; font-weight: 700; cursor: pointer; }
.folder-new { margin-top: 8px; padding: 12px 4px 4px; border-top: 1px solid var(--divider); }
.folder-cancel { margin-top: 8px; color: var(--text-3); }
</style>
