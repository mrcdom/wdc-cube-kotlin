import { type CatalogMessage, languageOf, Messages } from '@root/messages'
import type { Message } from '@root/generated/contract/i18n/Message'

/** The UI texts in the browser's language (pt-BR or, for any other, en-US), chosen once when the page loads. */
export const messages = new Messages(languageOf(navigator.language))

/**
 * A presenter's message in the browser's language; `undefined` when there is none. The contract types the message
 * loosely (its key may be missing, its arguments are any value); `Messages.translate` checks the key itself, and gives
 * an empty text for a message without one.
 */
export function translate(message: Message | null | undefined): string | undefined {
  return message ? messages.translate(message as CatalogMessage) : undefined
}
