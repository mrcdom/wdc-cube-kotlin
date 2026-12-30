import { type CatalogMessage, languageOf, loadLanguage, Messages } from '@root/messages'
import type { Message } from '@root/generated/contract/i18n/Message'

/** The browser's language (pt-BR or, for any other, en-US), chosen once when the page loads. */
const language = languageOf(navigator.language)

/** The UI texts in the browser's language. */
export const messages = new Messages(language)

/**
 * Settles once the texts of the browser's language are here: each language but the default comes in a file of its own,
 * and the page draws after it, so no text shows in the default language first.
 */
export const languageLoaded: Promise<void> = loadLanguage(language)

/**
 * A presenter's message in the browser's language; `undefined` when there is none. The contract types the message
 * loosely (its key may be missing, its arguments are any value); `Messages.translate` checks the key itself, and gives
 * an empty text for a message without one.
 */
export function translate(message: Message | null | undefined): string | undefined {
  return message ? messages.translate(message as CatalogMessage) : undefined
}
