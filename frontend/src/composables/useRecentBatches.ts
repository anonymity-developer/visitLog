import { computed, ref } from 'vue'
import type { RecentBatch } from '../types/ui'
import { useCurrentUser } from './useCurrentUser'

const STORAGE_KEY = 'visitlog.recentBatches'
const MAX_PER_USER = 10

function isRecentBatch(value: unknown): value is RecentBatch {
  if (typeof value !== 'object' || value === null) return false
  const item = value as Record<string, unknown>
  return (
    typeof item.userId === 'number' &&
    typeof item.batchId === 'number' &&
    typeof item.uploadedAt === 'string' &&
    typeof item.acceptedCount === 'number' &&
    typeof item.rejectedCount === 'number'
  )
}

function load(): RecentBatch[] {
  try {
    const parsed: unknown = JSON.parse(window.localStorage.getItem(STORAGE_KEY) ?? '[]')
    return Array.isArray(parsed) ? parsed.filter(isRecentBatch) : []
  } catch {
    return []
  }
}

const all = ref<RecentBatch[]>(load())

function persist() {
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(all.value))
  } catch {
    // Storage unavailable: keep the in-memory list only.
  }
}

export function useRecentBatches() {
  const { userId } = useCurrentUser()

  const batches = computed(() => all.value.filter((item) => item.userId === userId.value))

  function remember(entry: Omit<RecentBatch, 'userId' | 'uploadedAt'>) {
    const record: RecentBatch = { ...entry, userId: userId.value, uploadedAt: new Date().toISOString() }
    const others = all.value.filter((item) => !(item.userId === record.userId && item.batchId === record.batchId))
    const mine = [record, ...others.filter((item) => item.userId === record.userId)].slice(0, MAX_PER_USER)
    all.value = [...mine, ...others.filter((item) => item.userId !== record.userId)]
    persist()
  }

  function forget(batchId: number) {
    all.value = all.value.filter((item) => !(item.userId === userId.value && item.batchId === batchId))
    persist()
  }

  return { batches, remember, forget }
}
