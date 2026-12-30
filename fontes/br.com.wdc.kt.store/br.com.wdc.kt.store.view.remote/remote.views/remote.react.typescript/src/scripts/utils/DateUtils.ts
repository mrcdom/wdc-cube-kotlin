import { messages } from '@root/i18n'
import { IsoDate } from '@root/generated/contract/iso'

/**
 * A day the scope carries (ISO 8601, already the client's day) in the language's order. A text that is no real day
 * (`2026-02-30`) is unavailable, as the Kotlin/JS client reads it.
 */
export function formatDate(date: IsoDate | null | undefined) {
  const day = IsoDate.of(date)
  if (day == null) {
    console.error('Date missing or invalid!')
    return messages.text('format.dateUnavailable')
  }
  // IsoDate.of took only a real day: three numbers
  const [year = 0, month = 0, dayOfMonth = 0] = day.split('-').map(Number)
  return messages.date(year, month, dayOfMonth)
}
