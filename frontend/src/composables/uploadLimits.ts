import type { RejectedFile } from '../types/api'

/** Same limits as the server (UploadService): 10 photos per upload, 10MB each. */
export const MAX_FILES = 10
export const MAX_FILE_BYTES = 10 * 1024 * 1024
export const ACCEPTED_TYPES = ['image/jpeg', 'image/png', 'image/webp']
export const ACCEPT_ATTR = ACCEPTED_TYPES.join(',')
export const LIMIT_HINT = 'JPEG·PNG·WebP · 한 번에 10장 · 장당 10MB'

const REJECT_REASONS: Record<string, string> = {
  UNSUPPORTED_TYPE: 'JPEG·PNG·WebP 파일이 아니에요',
  DECODE_FAILED: '이미지를 읽을 수 없어요',
  EMPTY_FILE: '빈 파일이에요',
}

export function rejectReason(item: RejectedFile): string {
  return REJECT_REASONS[item.code] ?? (item.message || item.code)
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes}B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)}KB`
  return `${(bytes / 1024 / 1024).toFixed(1)}MB`
}
