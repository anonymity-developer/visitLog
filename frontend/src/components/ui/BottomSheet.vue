<script setup lang="ts">
import { X } from 'lucide-vue-next'
import { DrawerClose, DrawerContent, DrawerDescription, DrawerOverlay, DrawerPortal, DrawerRoot, DrawerTitle } from 'vaul-vue'

/** Modal bottom sheet (vaul-vue): drag the handle down or tap outside to close. */
withDefaults(defineProps<{
  title: string
  description?: string
  /** Hide the title visually but keep it for screen readers. */
  hideTitle?: boolean
  dismissible?: boolean
}>(), { dismissible: true })

const open = defineModel<boolean>('open', { required: true })

/** The app confirm dialog opens above the sheet; using it must not close the sheet. */
function keepOpenForConfirm(event: Event) {
  const target = (event as CustomEvent<{ originalEvent?: Event }>).detail?.originalEvent?.target ?? event.target
  if (target instanceof Element && target.closest('.confirm-dialog')) event.preventDefault()
}
</script>

<template>
  <DrawerRoot v-model:open="open" :dismissible="dismissible">
    <DrawerPortal>
      <DrawerOverlay class="sheet-overlay" />
      <DrawerContent class="sheet-content" @interact-outside="keepOpenForConfirm" @focus-outside="keepOpenForConfirm">
        <div class="sheet-handle" aria-hidden="true"></div>
        <!-- Dragging down and tapping outside also close it; this is the visible way out. -->
        <DrawerClose v-if="dismissible" class="sheet-close" aria-label="닫기"><X :size="20" aria-hidden="true" /></DrawerClose>
        <header class="sheet-header" :class="{ 'sr-only': hideTitle }">
          <DrawerTitle class="sheet-title">{{ title }}</DrawerTitle>
          <DrawerDescription v-if="description" class="sheet-description">{{ description }}</DrawerDescription>
        </header>
        <div class="sheet-body">
          <slot />
        </div>
        <footer v-if="$slots.footer" class="sheet-footer">
          <slot name="footer" />
        </footer>
      </DrawerContent>
    </DrawerPortal>
  </DrawerRoot>
</template>

<style>
.sheet-close {
  position: absolute; top: 14px; right: 14px; z-index: 1; display: grid; place-items: center; width: 36px; height: 36px;
  border: 0; border-radius: 50%; background: var(--fill); color: var(--text-2); cursor: pointer;
}
.sheet-header { padding-right: 44px; }
</style>
