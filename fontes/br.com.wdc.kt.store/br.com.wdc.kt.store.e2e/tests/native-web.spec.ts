import { readFile } from 'node:fs/promises'
import { expect, test } from '@playwright/test'
import { signIn, watchErrors } from './support'

test('native web (presenters in the browser, REST): sign in and fill the cart', async ({ page }) => {
  const errors = watchErrors(page)
  await page.goto('/native/index.html')
  await signIn(page)

  await page.getByText('Italian Design Coffee Maker').first().click()
  await page.getByRole('button', { name: 'Add to Cart' }).click()
  await expect(page.getByRole('button', { name: 'Checkout' })).toBeVisible()
  await expect(page.getByText('$199.99').first()).toBeVisible()

  expect(errors).toEqual([])
})

test('native web: a receipt is saved as a text file, once each time it is asked for', async ({ page }) => {
  const errors = watchErrors(page)
  const downloads: string[] = []
  page.on('download', (download) => downloads.push(download.suggestedFilename()))
  await page.goto('/native/index.html')
  await signIn(page)
  await page.getByText('2GB Flash Drive').first().click()
  await page.getByRole('button', { name: 'Add to Cart' }).click()
  await page.getByRole('button', { name: 'Checkout' }).click()

  // the view takes the download while drawing: the redraws that follow do not save it again
  const downloaded = page.waitForEvent('download')
  await page.locator('#receipt-download').click()
  const download = await downloaded
  expect(download.suggestedFilename()).toMatch(/^receipt-\d+\.txt$/)
  const text = await readFile(await download.path(), 'utf-8')
  expect(text).toContain('2GB Flash Drive')
  expect(text).toContain('TOTAL:')
  await page.waitForTimeout(1000)
  expect(downloads).toHaveLength(1)

  await page.locator('#receipt-download').click()
  await expect.poll(() => downloads.length).toBe(2)
  await page.waitForTimeout(1000)
  expect(downloads).toHaveLength(2)
  expect(errors).toEqual([])
})
