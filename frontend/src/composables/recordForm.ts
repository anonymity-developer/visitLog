import type { Place } from '../types/api'
import type { DraftFields, DraftForm } from '../types/ui'

// Drafts and confirmed visits share the same editable fields, so their forms share these helpers.

interface EditableRecord {
  localDate: string | null
  localTime: string | null
  place: Place | null
  companion: string | null
  note: string | null
}

export function formOf(record: EditableRecord): DraftForm {
  return {
    localDate: record.localDate ?? '',
    localTime: record.localTime ? record.localTime.slice(0, 5) : '',
    placeId: record.place?.id ?? null,
    companion: record.companion ?? '',
    note: record.note ?? '',
  }
}

export function fieldsOf(form: DraftForm): DraftFields {
  const text = (value: string) => (value.trim() === '' ? null : value.trim())
  return {
    localDate: form.localDate || null,
    localTime: form.localTime ? form.localTime.slice(0, 5) : null,
    placeId: form.placeId,
    companion: text(form.companion),
    note: text(form.note),
  }
}

export const sameFields = (a: DraftFields, b: DraftFields) => JSON.stringify(a) === JSON.stringify(b)
