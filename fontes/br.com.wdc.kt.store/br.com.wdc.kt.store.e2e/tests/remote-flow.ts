import { expect, type Page } from '@playwright/test'
import { answerDialog, signIn, watchErrors, watchSocket } from './support'

/** The vids the host gives the cart and its rows (each scope declares its own). */
const CART_VID = '7eb485e5f843'
const CART_ROW_VID = 'c8a1f0e2b7d4'

/**
 * The remote view's journey, the same for every client of the protocol: sign in with the password ciphered on the
 * wire, open a product, add it to the cart, leave the cart (the host releases its views), come back through the
 * browser history, and remove the row (answering yes to the question).
 */
export async function remoteJourney(page: Page, path: string) {
  const errors = watchErrors(page)
  const socket = watchSocket(page)

  await page.goto(path)
  await signIn(page)

  // the password went ciphered, inside the login's form data (the event's parameter p.password)
  const loginForm = socket.sent
    .flatMap((m) => Object.values(m ?? {}))
    .find((v): v is Record<string, unknown> => typeof v === 'object' && v !== null && 'p.password' in v)
  expect(loginForm, 'the login sent its form').toBeTruthy()
  expect(loginForm?.['p.password']).not.toBe('jdoe')
  // the session's key was agreed by ECDH: the client sent its key and the host answered with its own
  expect(socket.sent.some((m) => m?.clientKey)).toBe(true)
  expect(socket.received.some((m) => m?.serverKey)).toBe(true)

  await page.getByText('Italian Design Coffee Maker').first().click()
  await page.getByRole('button', { name: 'Add to Cart' }).click()
  await expect(page.getByRole('button', { name: 'Checkout' })).toBeVisible()
  await expect(page.getByText('$199.99').first()).toBeVisible()

  const beforeLeaving = socket.received.length
  await page.getByRole('button', { name: 'Continue shopping' }).click()
  await expect(page.getByRole('button', { name: 'Checkout' })).toBeHidden()
  await expect
    .poll(() => socket.releasedSince(beforeLeaving).map((id) => id.split(':')[0]))
    .toEqual(expect.arrayContaining([CART_VID, CART_ROW_VID]))

  // back in the browser's history: the host follows the signed address
  await page.goBack()
  await expect(page.getByRole('button', { name: 'Checkout' })).toBeVisible()

  await page.getByRole('button', { name: 'Remove' }).click()
  await answerDialog(page, 'Yes', 'Remove Italian Design Coffee Maker from the cart?')
  await expect(page.getByRole('button', { name: 'Checkout' })).toBeHidden()

  expect(errors).toEqual([])
}
