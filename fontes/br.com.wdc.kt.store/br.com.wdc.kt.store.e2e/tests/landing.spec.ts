import { expect, test } from '@playwright/test'

const contexts = ['compose', 'native', 'remote.react.kotlin', 'remote.react.typescript']

test('the root is the landing page, with a card for every deployed context, in order', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1, name: 'WeDoCode — Experimental Frontends' })).toBeVisible()
  const cards = page.locator('.context-card')
  await expect(cards).toHaveCount(contexts.length)
  for (const [index, context] of contexts.entries()) {
    const link = cards.nth(index).getByRole('link', { name: context, exact: true })
    await expect(link).toHaveAttribute('href', `/${context}/index.html`)
    // each client describes itself, in its context.html
    await expect(cards.nth(index).locator('.description strong')).toBeVisible()
  }
})

test('a card opens its client', async ({ page }) => {
  await page.goto('/')
  await page.getByRole('link', { name: 'remote.react.typescript', exact: true }).click()
  await expect(page).toHaveURL(/\/remote\.react\.typescript\/index\.html$/)
})

test.describe('in Portuguese', () => {
  test.use({ locale: 'pt-BR' })

  test('the landing page speaks the language the browser asks first', async ({ page }) => {
    await page.goto('/')
    await expect(page.locator('html')).toHaveAttribute('lang', 'pt-BR')
    await expect(page.getByRole('heading', { level: 1, name: 'WeDoCode — Frontends experimentais' })).toBeVisible()
  })
})
