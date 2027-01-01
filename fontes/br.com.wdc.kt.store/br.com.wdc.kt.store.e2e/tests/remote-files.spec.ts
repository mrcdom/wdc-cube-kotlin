import { readFile } from 'node:fs/promises'
import { expect, test } from '@playwright/test'
import { ADMIN, answerDialog, signIn, USER, watchErrors } from './support'

/** The smallest PNG there is: one transparent pixel. */
const PIXEL_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=',
  'base64',
)

/**
 * Files go over the session's socket (ADR 0135), in both remote clients: an admin replaces a product's image, which
 * the client sends when the host asks for it, and a receipt is saved as a text file, from a signed address of the
 * session. The tests share one backend: the image replaced is the one of a product no other test reads, and it is
 * put back.
 */
for (const client of [
  { name: 'TypeScript', path: '/remote.react.typescript/index.html' },
  { name: 'Kotlin', path: '/remote.react.kotlin/index.html' },
]) {
  test(`remote view, ${client.name} client: an admin replaces a product's image`, async ({ page }) => {
    const errors = watchErrors(page)
    await page.goto(client.path)
    await signIn(page, { signIn: 'Sign in', greeting: ADMIN.greeting }, ADMIN)
    await page.getByText('Wilson Ball').first().click()

    const image = page.locator('img[alt="Wilson Ball"]')
    const original = await page.request.get(new URL((await image.getAttribute('src')) ?? '', page.url()).href)
    expect(original.ok()).toBe(true)
    const originalType = original.headers()['content-type'] ?? 'image/png'

    await page
      .locator('#product-change-image')
      .setInputFiles({ name: 'pixel.png', mimeType: 'image/png', buffer: PIXEL_PNG })
    await answerDialog(page, 'OK', 'The image of Wilson Ball was replaced.')
    // the image is fetched again: its address stays, its content changed
    await expect(image).toHaveAttribute('src', /\?v=1$/)
    const replaced = await page.request.get(new URL((await image.getAttribute('src')) ?? '', page.url()).href)
    expect(Buffer.compare(await replaced.body(), PIXEL_PNG)).toBe(0)

    // put back
    await page.locator('#product-change-image').setInputFiles({
      name: originalType.includes('jpeg') ? 'ball.jpg' : 'ball.png',
      mimeType: originalType.split(';')[0],
      buffer: await original.body(),
    })
    await answerDialog(page, 'OK', 'The image of Wilson Ball was replaced.')
    expect(errors).toEqual([])
  })

  test(`remote view, ${client.name} client: a customer is not offered to replace an image`, async ({ page }) => {
    const errors = watchErrors(page)
    await page.goto(client.path)
    await signIn(page, { signIn: 'Sign in', greeting: USER.greeting }, USER)
    await page.getByText('Wilson Ball').first().click()
    await expect(page.getByRole('button', { name: 'Add to Cart' })).toBeVisible()
    await expect(page.locator('#product-change-image')).toHaveCount(0)
    expect(errors).toEqual([])
  })

  test(`remote view, ${client.name} client: a receipt is saved as a text file`, async ({ page }) => {
    const errors = watchErrors(page)
    await page.goto(client.path)
    await signIn(page, { signIn: 'Sign in', greeting: USER.greeting }, USER)
    await page.getByText('2GB Flash Drive').first().click()
    await page.getByRole('button', { name: 'Add to Cart' }).click()
    await page.getByRole('button', { name: 'Checkout' }).click()

    const downloaded = page.waitForEvent('download')
    await page.locator('#receipt-download').click()
    const download = await downloaded
    expect(download.suggestedFilename()).toMatch(/^receipt-\d+\.txt$/)
    const text = await readFile(await download.path(), 'utf-8')
    expect(text).toContain('2GB Flash Drive')
    expect(text).toContain('TOTAL:')
    expect(errors).toEqual([])
  })
}
