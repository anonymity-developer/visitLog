import type { AuthConfig, AuthUser, ProfileRequest } from '../types/auth'
import { apiRequest } from './client'

/**
 * Full-page navigation target that starts Kakao login on the server. A literal on purpose: client.ts imports
 * the current-user module, which imports this file, so client exports are not initialized yet at load time.
 */
export const KAKAO_LOGIN_URL = '/api/v1/auth/kakao/login'

export const getAuthConfig = () => apiRequest<AuthConfig>('GET', '/auth/config')

/** 401 when there is no live session (and no allowed demo user). */
export const getMe = (signal?: AbortSignal) => apiRequest<AuthUser>('GET', '/auth/me', { signal })

/** Onboarding and later nickname edits. */
export const updateProfile = (request: ProfileRequest) => apiRequest<AuthUser>('PUT', '/auth/profile', { json: request })

/** Ends the session and clears the cookie; always 204. */
export const logout = () => apiRequest<void>('POST', '/auth/logout')
