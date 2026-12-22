import { onBeforeUnmount, onMounted, type Ref } from 'vue'

/**
 * Reports how far a tall element has been scrolled through, from 0 (its top meets
 * the viewport top) to 1 (its bottom meets the viewport bottom), at most once per frame.
 */
export function useScrollProgress(target: Ref<HTMLElement | undefined>, onProgress: (progress: number) => void) {
  let frame = 0

  function measure() {
    frame = 0
    const el = target.value
    if (!el) return
    const rect = el.getBoundingClientRect()
    const distance = rect.height - window.innerHeight
    onProgress(distance > 0 ? Math.min(1, Math.max(0, -rect.top / distance)) : 1)
  }

  function schedule() {
    if (!frame) frame = window.requestAnimationFrame(measure)
  }

  onMounted(() => {
    window.addEventListener('scroll', schedule, { passive: true })
    window.addEventListener('resize', schedule)
    schedule()
  })
  onBeforeUnmount(() => {
    window.removeEventListener('scroll', schedule)
    window.removeEventListener('resize', schedule)
    window.cancelAnimationFrame(frame)
  })

  return { refresh: schedule }
}
