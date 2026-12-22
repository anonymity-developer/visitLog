import { ref } from 'vue'

/**
 * How visible the fixed site header is, from 0 (hidden) to 1 (shown).
 * The home hero lowers it while its own logo stands in for the header wordmark.
 */
export const headerReveal = ref(1)
