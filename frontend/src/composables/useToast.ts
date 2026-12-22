import { ref } from 'vue'

export interface Toast {
  id: number
  kind: 'success' | 'error'
  text: string
}

const toasts = ref<Toast[]>([])
let nextId = 1

/** App-wide toast queue. Short sentences in the user's words: "장소를 저장했어요". */
export function useToast() {
  function show(text: string, kind: Toast['kind'] = 'success', duration = 2200) {
    const id = nextId++
    toasts.value = [...toasts.value.slice(-2), { id, kind, text }]
    window.setTimeout(() => dismiss(id), duration)
  }

  function dismiss(id: number) {
    toasts.value = toasts.value.filter((toast) => toast.id !== id)
  }

  return { toasts, show, dismiss }
}
