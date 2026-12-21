<script setup lang="ts">
import { onMounted, ref } from 'vue'

const props = defineProps<{
  photoCount: number
  deleting: boolean
  error: string
}>()

const emit = defineEmits<{ confirm: []; close: [] }>()

const dialog = ref<HTMLDialogElement | null>(null)

// A modal <dialog> traps focus and closes on Escape. Focus starts on the cancel button.
onMounted(() => dialog.value?.showModal())

function onEscape(event: Event) {
  if (props.deleting) event.preventDefault()
}
</script>

<template>
  <dialog
    ref="dialog"
    class="dialog"
    role="alertdialog"
    aria-labelledby="delete-visit-title"
    aria-describedby="delete-visit-description"
    @cancel="onEscape"
    @close="emit('close')"
  >
    <h2 id="delete-visit-title" class="panel-title">이 방문을 삭제할까요?</h2>
    <p id="delete-visit-description">사진 {{ photoCount }}장과 원본 초안이 함께 지워지고 되돌릴 수 없어요. 장소는 남아요.</p>
    <p v-if="error" class="text-error small" role="alert">{{ error }}</p>
    <div class="actions">
      <button type="button" class="button" autofocus :disabled="deleting" @click="dialog?.close()">취소</button>
      <button type="button" class="button button-danger" :disabled="deleting" @click="emit('confirm')">
        {{ deleting ? '삭제하는 중…' : '완전히 삭제' }}
      </button>
    </div>
  </dialog>
</template>
