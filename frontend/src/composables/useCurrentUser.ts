import { computed, readonly, ref } from 'vue'
import { resetAiCapabilities } from '../api/ai'
import { getMe, logout, updateProfile } from '../api/auth'
import { isApiError } from '../api/client'
import type { AuthUser, ProfileRequest } from '../types/auth'
import type { DemoUser } from '../types/ui'

/**
 * Who is using the app. A Kakao member is identified by the HttpOnly session cookie, which this code never
 * sees. Demo users exist only where the server enables them (tests, local development): their id goes in the
 * X-User-Id header and in thumbnail URLs.
 */
export const DEMO_USERS: readonly DemoUser[] = [
  { id: 1, label: '데모 A' },
  { id: 2, label: '데모 B' },
]

const DEMO_KEY = 'visitlog.demoUserId'

function loadDemoId(): number | null {
  try {
    const stored = Number(window.localStorage.getItem(DEMO_KEY))
    return DEMO_USERS.some((user) => user.id === stored) ? stored : null
  } catch {
    return null
  }
}

function saveDemoId(id: number | null) {
  try {
    if (id === null) window.localStorage.removeItem(DEMO_KEY)
    else window.localStorage.setItem(DEMO_KEY, String(id))
  } catch {
    // Storage can be unavailable; the choice still applies to this page session.
  }
}

// Module-level state shared by every caller.
const user = ref<AuthUser | null>(null)
const demoId = ref<number | null>(loadDemoId())
let loading: Promise<void> | null = null
let onSignedOut: (() => void) | null = null

/** Demo user id for request headers, or null for a Kakao session. */
export function getDemoUserId(): number | null {
  return demoId.value
}

/**
 * Thumbnail URL usable in <img src>. A Kakao session cookie goes with image requests by itself; only demo
 * users need `?u=`.
 */
export function thumbnailSrc(thumbnailUrl: string): string {
  if (demoId.value === null) return thumbnailUrl
  const separator = thumbnailUrl.includes('?') ? '&' : '?'
  return `${thumbnailUrl}${separator}u=${demoId.value}`
}

/** Loads the current user once (the router waits for it before the first screen). */
export function loadCurrentUser(): Promise<void> {
  loading ??= (async () => {
    resetAiCapabilities()
    try {
      user.value = await getMe()
    } catch (error) {
      if (!isApiError(error, 'UNAUTHORIZED')) throw error
      user.value = null
      if (demoId.value !== null) {
        // The server no longer accepts this demo user (or demo sign-in is off).
        demoId.value = null
        saveDemoId(null)
      }
    }
  })().finally(() => {
    loading = null
  })
  return loading
}

/** Called by the API client on any 401: the session ended, so the app returns to the login page. */
export function handleUnauthorized() {
  if (user.value === null) return
  user.value = null
  onSignedOut?.()
}

/** The router registers how to show the login page. */
export function setSignedOutHandler(handler: () => void) {
  onSignedOut = handler
}

export function useCurrentUser() {
  const isSignedIn = computed(() => user.value !== null)
  const needsOnboarding = computed(() => user.value !== null && !user.value.onboarded)
  /** A stable id for keying screens: the signed-in user's id, or null. */
  const userId = computed(() => user.value?.id ?? null)

  async function signInAsDemo(id: number) {
    demoId.value = id
    saveDemoId(id)
    await loadCurrentUser()
  }

  async function saveProfile(request: ProfileRequest) {
    user.value = await updateProfile(request)
    resetAiCapabilities()
  }

  async function signOut() {
    if (demoId.value === null) {
      await logout()
    } else {
      demoId.value = null
      saveDemoId(null)
    }
    user.value = null
    resetAiCapabilities()
    onSignedOut?.()
  }

  return {
    user: readonly(user), userId, isSignedIn, needsOnboarding, demoUsers: DEMO_USERS, signInAsDemo, saveProfile, signOut,
  }
}
