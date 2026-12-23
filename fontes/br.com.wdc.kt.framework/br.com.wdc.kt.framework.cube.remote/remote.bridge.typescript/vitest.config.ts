import { defineConfig } from 'vitest/config'

// The bridge runs in a browser: the tests run in Node, with the few browser globals it reads (test/browserGlobals.ts)
// and Node's Web Crypto.
export default defineConfig({
  test: {
    environment: 'node',
    include: ['test/**/*.test.ts'],
    setupFiles: ['test/browserGlobals.ts'],
    testTimeout: 30000,
  },
})
