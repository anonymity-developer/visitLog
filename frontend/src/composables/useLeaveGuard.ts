import { onBeforeUnmount, onMounted } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'

/** Asks before leaving the current route or closing the tab while there are unsaved edits. */
export function useLeaveGuard(hasUnsaved: () => boolean, message: string) {
  function onBeforeUnload(event: BeforeUnloadEvent) {
    if (hasUnsaved()) event.preventDefault()
  }

  onBeforeRouteLeave(() => !hasUnsaved() || window.confirm(message))
  onMounted(() => window.addEventListener('beforeunload', onBeforeUnload))
  onBeforeUnmount(() => window.removeEventListener('beforeunload', onBeforeUnload))
}
