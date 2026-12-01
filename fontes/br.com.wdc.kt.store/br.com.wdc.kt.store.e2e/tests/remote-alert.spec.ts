import { expect, test, type Page } from '@playwright/test'
import { signIn, USER } from './support'

/**
 * An unexpected error on the host reaches the remote views' alert as a message of the catalog (code -3), and the
 * browser shows it in its own language.
 *
 * Nothing a client sends makes the host fail any more — what it gets wrong is discarded with a line in the host's
 * log —, so the test sits between the page and the host on the WebSocket and plays the host for that one alert: it
 * sends the page the browser's scope the host last sent, with the alert the host writes for an unexpected error
 * (`UnexpectedErrorAlertTest`, on the host's side, checks that message), and takes the alert away when the page says
 * OK, as the host does.
 */
const BROWSER_VIEW = '7b32e816a191:0'

type Scope = Record<string, unknown> & { id: string }

async function withHostLine(page: Page): Promise<{ alert: () => void; garbage: () => void }> {
  let toPage: ((message: string) => void) | null = null
  let toHost: ((message: string) => void) | null = null
  let browser: Scope | null = null
  let requestId = 0
  let alerting = false

  const sendBrowser = (alertMessage: unknown) => {
    if (!toPage || !browser) throw new Error('the host has not sent the browser view yet')
    toPage(JSON.stringify({ requestId, scopes: [{ ...browser, alertMessage }] }))
  }

  await page.routeWebSocket(/\/dispatcher\//, (ws) => {
    const server = ws.connectToServer()
    toPage = (message) => ws.send(message)
    toHost = (message) => server.send(message)
    ws.onMessage((message) => {
      server.send(message)
      // the alert's OK: event 1 of the browser's view
      if (alerting && typeof message === 'string' && message.includes(`"${BROWSER_VIEW}:1"`)) {
        alerting = false
        sendBrowser(null)
      }
    })
    server.onMessage((message) => {
      if (typeof message === 'string') {
        const answer = JSON.parse(message) as { requestId?: number; scopes?: Scope[] }
        if (typeof answer.requestId === 'number') requestId = answer.requestId
        const scope = answer.scopes?.find((it) => it.id === BROWSER_VIEW)
        if (scope) browser = scope
      }
      ws.send(message)
    })
  })

  return {
    alert: () => {
      alerting = true
      sendBrowser({ id: -3, args: ['error.unexpectedWithCause', 'cause', 'the database is away'] })
    },
    garbage: () => {
      if (!toHost) throw new Error('the page opened no socket to the host')
      toHost('this is not JSON')
      toHost('{"requestId":1e20,"event":["7b32e816a191:0:2"]}')
    },
  }
}

const CLIENTS = [
  { name: 'TypeScript client', path: '/index.html' },
  { name: 'Kotlin client', path: '/remote-kotlin/index.html' },
]

for (const client of CLIENTS) {
  test.describe(client.name, () => {
    test('in en-US, the host alert reads in English', async ({ page }) => {
      const host = await withHostLine(page)
      await page.goto(client.path)
      await signIn(page)

      host.alert()
      await expect(page.getByText('Warning!')).toBeVisible({ timeout: 10_000 })
      await expect(page.getByText(/Unexpected error: the database is away/)).toBeVisible()
      await page.getByRole('button', { name: 'OK' }).click()
      await expect(page.getByText('Warning!')).toBeHidden()
    })

    test('what a client gets wrong raises no alert, and the session goes on', async ({ page }) => {
      const host = await withHostLine(page)
      await page.goto(client.path)
      await signIn(page)

      // not a message of the protocol, and an id past every client's integers: discarded by the host
      host.garbage()
      await page.waitForTimeout(500)
      await expect(page.getByText('Warning!')).toBeHidden()
      // and the page still talks to its session
      await page.getByRole('button', { name: 'Sign out' }).first().click()
      await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible({ timeout: 10_000 })
    })

    test.describe('in pt-BR', () => {
      test.use({ locale: 'pt-BR' })

      test('the host alert reads in Portuguese', async ({ page }) => {
        const host = await withHostLine(page)
        await page.goto(client.path)
        await signIn(page, { signIn: 'Entrar', greeting: USER.greeting.replace('Hello', 'Olá') })

        host.alert()
        await expect(page.getByText('Atenção!')).toBeVisible({ timeout: 10_000 })
        await expect(page.getByText(/Erro inesperado: the database is away/)).toBeVisible()
        await page.getByRole('button', { name: 'OK' }).click()
        await expect(page.getByText('Atenção!')).toBeHidden()
      })
    })
  })
}
