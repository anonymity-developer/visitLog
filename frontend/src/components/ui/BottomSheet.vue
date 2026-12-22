<script setup lang="ts">
import { DrawerContent, DrawerDescription, DrawerOverlay, DrawerPortal, DrawerRoot, DrawerTitle } from 'vaul-vue'

/** Modal bottom sheet (vaul-vue): drag the handle down or tap outside to close. */
defineProps<{
  title: string
  description?: string
  /** Hide the title visually but keep it for screen readers. */
  hideTitle?: boolean
  dismissible?: boolean
}>()

const open = defineModel<boolean>('open', { required: true })

/** The app confirm dialog opens above the sheet; using it must not close the sheet. */
function keepOpenForConfirm(event: Event) {
  const target = (event as CustomEvent<{ originalEvent?: Event }>).detail?.originalEvent?.target ?? event.target
  if (target instanceof Element && target.closest('.confirm-dialog')) event.preventDefault()
}
</script>

<template>
  <DrawerRoot v-model:open="open" :dismissible="dismissible ?? true">
    <DrawerPortal>
      <DrawerOverlay class="sheet-overlay" />
      <DrawerContent class="sheet-content" @interact-outside="keepOpenForConfirm" @focus-outside="keepOpenForConfirm">
        <div class="sheet-handle" aria-hidden="true"></div>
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
