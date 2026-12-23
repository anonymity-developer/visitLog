// Auth contract. Source of truth: docs/data-api.md "로그인과 세션".

/**
 * `GET /auth/me`. `demo` is true for the seeded demo users (local development only). `onboarded` is false until
 * a new member chose a nickname and agreed to the terms.
 */
export interface AuthUser {
  id: number
  nickname: string
  profileImageUrl: string | null
  demo: boolean
  onboarded: boolean
}

/** `PUT /auth/profile`. `termsAgreed` is required until the terms were agreed once. */
export interface ProfileRequest {
  nickname: string
  termsAgreed?: boolean
}

/** `GET /auth/config`: which sign-in options the login page shows. */
export interface AuthConfig {
  kakao: boolean
  demo: boolean
}
