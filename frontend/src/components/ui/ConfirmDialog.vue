<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { useConfirm } from '../../composables/useConfirm'

const { pending, settle } = useConfirm()
const dialog = ref<HTMLDialogElement | null>(null)

// A modal <dialog> traps focus and closes on Escape; focus starts on the cancel button.
watch(pending, async (request) => {
  await nextTick()
  if (request && !dialog.value?.open) dialog.value?.showModal()
  if (!request && dialog.value?.open) dialog.value.close()
})

function answer(ok: boolean) {
  settle(ok)
}
</script>

<template>
  <dialog
    ref="dialog"
    class="dialog confirm-dialog"
    role="alertdialog"
    aria-labelledby="confirm-title"
    :aria-describedby="pending?.description ? 'confirm-description' : undefined"
    @close="pending && answer(false)"
  >
    <template v-if="pending">
      <h2 id="confirm-title" class="panel-title">{{ pending.title }}</h2>
      <p v-if="pending.description" id="confirm-description">{{ pending.description }}</p>
      <div class="actions">
        <button v-if="!pending.noticeOnly" type="button" class="button" autofocus @click="answer(false)">취소</button>
        <button
          type="button"
          class="button"
          :autofocus="pending.noticeOnly"
          :class="pending.danger === false ? 'button-primary' : 'button-danger'"
          @click="answer(true)"
        >
          {{ pending.confirmLabel }}
        </button>
      </div>
    </template>
  </dialog>
</template>

<style scoped>
/* A modal bottom sheet turns pointer events off on <body>; the dialog sits above it. */
.confirm-dialog { pointer-events: auto; }
</style>
