import type { AnalysisStatus } from '../types/api'

export const ANALYSIS_POLL_MS = 2000

export const analysisStatusLabel: Record<AnalysisStatus, string> = {
  QUEUED: '분석 대기 중',
  RUNNING: '사진 분석 중',
  RETRY_WAIT: '자동 재시도 대기 중',
  READY: '분석 완료',
  FAILED: '분석 실패',
}

export function isAnalysisActive(status: AnalysisStatus): boolean {
  return status === 'QUEUED' || status === 'RUNNING' || status === 'RETRY_WAIT'
}
