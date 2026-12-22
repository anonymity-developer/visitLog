import { onMounted, ref } from 'vue'
import { getAiCapabilities } from '../api/ai'
import type { AiCapabilities } from '../types/keywords'

/** AI controls stay hidden until the server says AI is available. */
export function useAiCapabilities() {
  const capabilities = ref<AiCapabilities>({ keywords: false, journalDraft: false })
  onMounted(async () => {
    capabilities.value = await getAiCapabilities()
  })
  return capabilities
}
