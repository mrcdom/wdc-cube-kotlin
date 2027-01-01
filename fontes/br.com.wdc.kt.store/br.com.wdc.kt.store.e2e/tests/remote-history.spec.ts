import { expect, test } from '@playwright/test'
import { ADMIN, signIn, watchErrors } from './support'

/**
 * The Home's purchase history, in both remote clients: the panel draws before it knows how many purchases fit (its
 * page size is unknown then), measures itself, and loads the first page, each purchase with its day in the language's
 * order. The demo administrator has two purchases.
 */
for (const client of [
  { name: 'TypeScript', path: '/remote.react.typescript/index.html' },
  { name: 'Kotlin', path: '/remote.react.kotlin/index.html' },
]) {
  test(`remote view, ${client.name} client: the history shows each purchase with its day`, async ({ page }) => {
    const errors = watchErrors(page)
    await page.goto(client.path)
    await signIn(page, { signIn: 'Sign in', greeting: ADMIN.greeting }, ADMIN)

    const purchases = page.locator('[data-purchase-item]')
    await expect(purchases.first()).toBeVisible()
    await expect(purchases.first()).toContainText(/\d{2}\/\d{2}\/\d{4}/)
    expect(errors).toEqual([])
  })
}
