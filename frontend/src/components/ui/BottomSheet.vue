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
</script>

<template>
  <DrawerRoot v-model:open="open" :dismissible="dismissible ?? true">
    <DrawerPortal>
      <DrawerOverlay class="sheet-overlay" />
      <DrawerContent class="sheet-content">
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
