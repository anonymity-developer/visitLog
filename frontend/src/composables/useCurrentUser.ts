import { readonly, ref, watch } from 'vue'
import type { DemoUser } from '../types/ui'

export const DEMO_USERS: readonly DemoUser[] = [
  { id: 1, label: '데모 A' },
  { id: 2, label: '데모 B' },
]

const STORAGE_KEY = 'visitlog.userId'

function loadUserId(): number {
  try {
    const stored = Number(window.localStorage.getItem(STORAGE_KEY))
    if (DEMO_USERS.some((user) => user.id === stored)) return stored
  } catch {
    // Storage can be unavailable (private mode, disabled cookies). Fall back to the default user.
  }
  return DEMO_USERS[0].id
}

// Module-level state: every caller shares the same current user.
const userId = ref<number>(loadUserId())

watch(userId, (value) => {
  try {
    window.localStorage.setItem(STORAGE_KEY, String(value))
  } catch {
    // Ignore storage failures; the selection still applies for this page session.
  }
})

/** Current user id for request headers (read outside components). */
export function getCurrentUserId(): number {
  return userId.value
}

/**
 * Thumbnail URL usable in <img src>. Browsers cannot send X-User-Id for images,
 * so the phase 1 contract accepts `?u={userId}` on the thumbnail endpoint.
 */
export function thumbnailSrc(thumbnailUrl: string): string {
  const separator = thumbnailUrl.includes('?') ? '&' : '?'
  return `${thumbnailUrl}${separator}u=${userId.value}`
}

export function useCurrentUser() {
  function setUser(id: number) {
    if (DEMO_USERS.some((user) => user.id === id)) userId.value = id
  }
  return { userId: readonly(userId), users: DEMO_USERS, setUser }
}
