import type { ApiError } from '../types/api'
import { getCurrentUserId } from '../composables/useCurrentUser'

export const API_BASE = '/api/v1'

/** Thrown for every non-2xx response and for network failures (status 0, code NETWORK). */
export class ApiRequestError extends Error {
  readonly status: number
  readonly code: ApiError['code']
  readonly details: unknown[]

  constructor(status: number, body: ApiError) {
    super(body.message)
    this.name = 'ApiRequestError'
    this.status = status
    this.code = body.code
    this.details = body.details ?? []
  }
}

export function isApiError(error: unknown, ...codes: string[]): error is ApiRequestError {
  return error instanceof ApiRequestError && (codes.length === 0 || codes.includes(error.code))
}

/** Edit conflicts the UI resolves by reloading: stale version or draft confirmed elsewhere. */
export function isConflict(error: unknown): error is ApiRequestError {
  return isApiError(error, 'VERSION_CONFLICT', 'DRAFT_CONFIRMED')
}

const FALLBACK_CODE: Record<number, string> = {
  400: 'VALIDATION',
  401: 'UNAUTHORIZED',
  404: 'NOT_FOUND',
  409: 'VERSION_CONFLICT',
  413: 'PAYLOAD_TOO_LARGE',
}

/** Parses the contract error body `{code, message, details?}`, tolerating proxies that return HTML. */
export function parseErrorBody(status: number, text: string): ApiError {
  try {
    const parsed: unknown = JSON.parse(text)
    if (typeof parsed === 'object' && parsed !== null) {
      const body = parsed as Record<string, unknown>
      if (typeof body.code === 'string') {
        return {
          code: body.code,
          message: typeof body.message === 'string' ? body.message : '',
          details: Array.isArray(body.details) ? body.details : undefined,
        }
      }
    }
  } catch {
    // Not JSON; fall through.
  }
  return { code: FALLBACK_CODE[status] ?? (status >= 500 ? 'INTERNAL_ERROR' : 'UNKNOWN'), message: '' }
}

export const networkError = () =>
  new ApiRequestError(0, { code: 'NETWORK', message: '서버에 연결하지 못했어요. 백엔드가 실행 중인지 확인해 주세요.' })

type QueryValue = string | number | boolean | null | undefined

export function buildQuery(query?: Record<string, QueryValue>): string {
  if (!query) return ''
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined && value !== null && value !== '') params.set(key, String(value))
  }
  const text = params.toString()
  return text ? `?${text}` : ''
}

export interface RequestOptions {
  query?: Record<string, QueryValue>
  json?: unknown
  signal?: AbortSignal
}

export interface ApiResponse<T> {
  status: number
  data: T
}

export async function apiRequestWithStatus<T>(
  method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE',
  path: string,
  options: RequestOptions = {},
): Promise<ApiResponse<T>> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    'X-User-Id': String(getCurrentUserId()),
  }
  let body: string | undefined
  if (options.json !== undefined) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(options.json)
  }

  let response: Response
  try {
    response = await fetch(`${API_BASE}${path}${buildQuery(options.query)}`, {
      method,
      headers,
      body,
      cache: 'no-store',
      signal: options.signal,
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error
    throw networkError()
  }

  if (!response.ok) {
    throw new ApiRequestError(response.status, parseErrorBody(response.status, await response.text()))
  }
  if (response.status === 204) return { status: 204, data: undefined as T }
  return { status: response.status, data: (await response.json()) as T }
}

export async function apiRequest<T>(
  method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE',
  path: string,
  options: RequestOptions = {},
): Promise<T> {
  return (await apiRequestWithStatus<T>(method, path, options)).data
}

const SERVER_ERROR_MESSAGE = '서버에서 문제가 생겼어요. 잠시 후 다시 시도해 주세요.'

const CODE_MESSAGES: Record<string, string> = {
  UNAUTHORIZED: '사용자를 확인하지 못했어요. 오른쪽 위에서 데모 사용자를 다시 골라 주세요.',
  NOT_FOUND: '찾을 수 없어요. 삭제됐거나 다른 사용자의 기록일 수 있어요.',
  VALIDATION: '입력값을 확인해 주세요.',
  PAYLOAD_TOO_LARGE: '파일이 너무 커요. 사진은 장당 10MB, 한 번에 60MB까지 올릴 수 있어요.',
  VERSION_CONFLICT: '다른 곳에서 바뀌었어요. 최신 내용을 다시 불러왔어요.',
  DRAFT_CONFIRMED: '이미 확정된 초안이에요. 최신 내용을 다시 불러왔어요.',
  IDEMPOTENCY_CONFLICT: '같은 업로드 키로 다른 파일을 보냈어요. 새 키로 다시 시도해 주세요.',
  AI_DISABLED: '지금은 AI 기능을 쓸 수 없어요.',
  AI_RATE_LIMITED: '잠시 후 다시 시도해 주세요.',
  AI_UNAVAILABLE: 'AI가 응답하지 않았어요. 잠시 후 다시 시도해 주세요.',
  NO_VISITS: '이 날 확정한 방문이 없어요.',
  INTERNAL_ERROR: SERVER_ERROR_MESSAGE,
  SERVER_ERROR: SERVER_ERROR_MESSAGE,
}

/** User-facing Korean message. Prefers our copy for known codes, appending the server message for validation. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiRequestError) {
    if (error.code === 'NETWORK') return error.message
    if (error.code === 'VALIDATION' && error.message) return `${CODE_MESSAGES.VALIDATION} (${error.message})`
    return CODE_MESSAGES[error.code] ?? (error.message || `요청이 실패했어요 (HTTP ${error.status}).`)
  }
  return '알 수 없는 오류가 생겼어요.'
}
