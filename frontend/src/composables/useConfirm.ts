import { ref } from 'vue'

export interface ConfirmRequest {
  title: string
  description?: string
  /** Label of the confirming button, e.g. "삭제". */
  confirmLabel: string
  /** Red confirming button for destructive actions. Default true. */
  danger?: boolean
  /** Only the confirming button, for notices that need no choice (e.g. "준비 중이에요"). */
  noticeOnly?: boolean
}

interface PendingConfirm extends ConfirmRequest {
  resolve: (ok: boolean) => void
}

const pending = ref<PendingConfirm | null>(null)

/**
 * App-wide confirm dialog, the same look as the visit delete dialog.
 * Replaces window.confirm for in-app actions; route-leave guards keep the browser dialog.
 */
export function useConfirm() {
  function ask(request: ConfirmRequest): Promise<boolean> {
    pending.value?.resolve(false)
    return new Promise((resolve) => {
      pending.value = { ...request, resolve }
    })
  }

  function settle(ok: boolean) {
    const current = pending.value
    pending.value = null
    current?.resolve(ok)
  }

  return { pending, ask, settle }
}
