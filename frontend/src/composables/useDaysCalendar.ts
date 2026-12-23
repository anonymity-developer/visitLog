import { ref } from 'vue'

/** The Days tab's date sheet: opened from the app bar's calendar button, shown by DaysView. */
const open = ref(false)

export function useDaysCalendar() {
  return open
}
