import { expect, test, type Page } from '@playwright/test'
import { ADMIN, answerDialog, signIn, USER, watchErrors } from './support'

/**
 * Changing a price is for ADMIN or MANAGER (ProductPriceUpdate): the product screen offers the editor only to them,
 * in both remote clients. A change is asked first and told once done (the root's dialog). The tests share one backend:
 * the price changed is the one of a product no other test reads, and it is put back.
 */
for (const client of [
  { name: 'TypeScript', path: '/remote.react.typescript/index.html' },
  { name: 'Kotlin', path: '/remote.react.kotlin/index.html' },
]) {
  test(`remote view, ${client.name} client: an admin changes a price`, async ({ page }) => {
    const errors = watchErrors(page)
    await page.goto(client.path)
    await signIn(page, { signIn: 'Sign in', greeting: ADMIN.greeting }, ADMIN)
    await page.getByText('Thread Seal Tape').first().click()

    await changePrice(page, '3.15')
    await answerDialog(page, 'No', /to \$3\.15\?/)
    await expect(page.getByRole('button', { name: 'Change price' })).toBeVisible()

    await changePrice(page, '3.15')
    await answerDialog(page, 'Yes', /to \$3\.15\?/)
    await answerDialog(page, 'OK', 'The price of Thread Seal Tape is now $3.15.')
    await expect(page.getByText('$3.15').first()).toBeVisible()

    await changePrice(page, 'abc')
    await expect(page.getByText('Enter the price as a number, such as 19.99.')).toBeVisible()

    await changePrice(page, '2.67')
    await answerDialog(page, 'Yes', /to \$2\.67\?/)
    await answerDialog(page, 'OK', 'The price of Thread Seal Tape is now $2.67.')
    await expect(page.getByText('$2.67').first()).toBeVisible()
    expect(errors).toEqual([])
  })

  test(`remote view, ${client.name} client: a customer is not offered the price editor`, async ({ page }) => {
    const errors = watchErrors(page)
    await page.goto(client.path)
    await signIn(page, { signIn: 'Sign in', greeting: USER.greeting }, USER)
    await page.getByText('Italian Design Coffee Maker').first().click()
    await expect(page.getByRole('button', { name: 'Add to Cart' })).toBeVisible()
    await expect(page.getByRole('button', { name: 'Change price' })).toHaveCount(0)
    expect(errors).toEqual([])
  })
}

async function changePrice(page: Page, typed: string) {
  const field = page.getByLabel('New price')
  await field.fill(typed)
  await page.getByRole('button', { name: 'Change price' }).click()
}
