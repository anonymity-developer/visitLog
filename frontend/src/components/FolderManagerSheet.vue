<script setup lang="ts">
import { Pencil, Plus } from 'lucide-vue-next'
import { ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import { colorHex, createSavedList, deleteSavedList, LIST_COLORS, updateSavedList, type ListColor, type SavedList } from '../api/lists'
import { useConfirm } from '../composables/useConfirm'
import { useToast } from '../composables/useToast'
import FolderForm from './FolderForm.vue'
import BottomSheet from './ui/BottomSheet.vue'

/** Create, rename, recolour and delete saved lists (찜 폴더). */
const props = defineProps<{ lists: SavedList[] }>()
const emit = defineEmits<{ changed: [] }>()
const open = defineModel<boolean>('open', { required: true })
const toast = useToast()
const { ask } = useConfirm()

/** Folder being edited, 'new' for a new one, or null. */
const editing = ref<number | 'new' | null>(null)
const busy = ref(false)
const failure = ref('')

watch(open, (isOpen) => {
  if (isOpen) {
    editing.value = props.lists.length ? null : 'new'
    failure.value = ''
  }
})

async function run(action: () => Promise<unknown>, message: string) {
  if (busy.value) return
  busy.value = true
  failure.value = ''
  try {
    await action()
    editing.value = null
    toast.show(message)
    emit('changed')
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    busy.value = false
  }
}

function save(list: SavedList, name: string, color: ListColor) {
  void run(() => updateSavedList(list.id, name, color), '폴더를 바꿨어요.')
}

function create(name: string, color: ListColor) {
  void run(() => createSavedList(name, color), '폴더를 만들었어요.')
}

async function remove(list: SavedList) {
  const confirmed = await ask({
    title: `'${list.name}' 폴더를 삭제할까요?`,
    description: list.placeCount ? `찜한 장소 ${list.placeCount}곳이 이 폴더에서 빠져요. 장소와 기록은 그대로예요.` : undefined,
    confirmLabel: '삭제',
  })
  if (confirmed) void run(() => deleteSavedList(list.id), '폴더를 삭제했어요.')
}
</script>

<template>
  <BottomSheet v-model:open="open" title="찜 폴더 관리">
    <ul class="manage-list">
      <li v-for="list in lists" :key="list.id">
        <div v-if="editing !== list.id" class="manage-row">
          <span class="folder-dot" :style="{ background: colorHex(list.color) }" aria-hidden="true"></span>
          <span class="folder-name">{{ list.name }}</span>
          <span class="folder-count tnum">{{ list.placeCount }}곳</span>
          <button type="button" class="icon-button" :aria-label="`${list.name} 폴더 바꾸기`" :disabled="busy" @click="editing = list.id">
            <Pencil :size="17" aria-hidden="true" />
          </button>
        </div>
        <div v-else class="manage-edit">
          <FolderForm :name="list.name" :color="list.color" submit-label="저장" :busy="busy" autofocus @submit="(name, color) => save(list, name, color)" />
          <div class="manage-edit-actions">
            <button type="button" class="link-button danger" :disabled="busy" @click="remove(list)">폴더 삭제</button>
            <button type="button" class="link-button" :disabled="busy" @click="editing = null">취소</button>
          </div>
        </div>
      </li>
    </ul>

    <div v-if="editing === 'new'" class="manage-edit">
      <FolderForm :color="LIST_COLORS[lists.length % LIST_COLORS.length].value" submit-label="만들기" :busy="busy" autofocus @submit="create" />
      <div v-if="lists.length" class="manage-edit-actions">
        <span></span>
        <button type="button" class="link-button" :disabled="busy" @click="editing = null">취소</button>
      </div>
    </div>
    <button v-else type="button" class="folder-add" :disabled="busy" @click="editing = 'new'">
      <Plus :size="18" aria-hidden="true" /> 새 폴더
    </button>
    <p v-if="failure" class="small text-error" role="alert">{{ failure }}</p>
  </BottomSheet>
</template>

<style scoped>
.manage-list { display: grid; gap: 2px; margin: 0; padding: 0; list-style: none; }
.manage-row { display: flex; align-items: center; gap: 12px; min-height: 52px; padding: 0 4px 0 12px; }
.folder-dot { flex: none; width: 14px; height: 14px; border-radius: 50%; }
.folder-name { flex: 1; min-width: 0; overflow: hidden; font-size: 16px; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.folder-count { color: var(--text-3); font-size: 14px; }
.icon-button { display: grid; place-items: center; width: 40px; height: 40px; border: 0; border-radius: 12px; background: none; color: var(--text-3); cursor: pointer; }
.icon-button:active { background: var(--fill); }
.manage-edit { display: grid; gap: 8px; margin: 6px 0; padding: 14px; border-radius: 16px; background: var(--fill); }
.manage-edit :deep(input) { background: var(--card); }
.manage-edit-actions { display: flex; justify-content: space-between; }
.manage-edit-actions .link-button { padding: 4px 2px; color: var(--text-3); }
.manage-edit-actions .danger { color: var(--red); }
.folder-add { display: inline-flex; align-items: center; gap: 6px; margin-top: 8px; padding: 10px 12px; border: 0; border-radius: 12px; background: none; color: var(--primary); font: inherit; font-size: 15px; font-weight: 700; cursor: pointer; }
</style>
