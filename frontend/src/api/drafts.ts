import type { ConfirmDraftRequest, Draft, UpdateDraftRequest, Visit } from '../types/api'
import { apiRequest, apiRequestWithStatus } from './client'

export const updateDraft = (draftId: number, request: UpdateDraftRequest) =>
  apiRequest<Draft>('PATCH', `/drafts/${draftId}`, { json: request })

export const deleteDraft = (draftId: number) => apiRequest<void>('DELETE', `/drafts/${draftId}`)

/** 201 on first confirmation, 200 with the existing visit when the draft was already confirmed. */
export const confirmDraft = (draftId: number, request: ConfirmDraftRequest) =>
  apiRequestWithStatus<Visit>('POST', `/drafts/${draftId}/confirm`, { json: request })
