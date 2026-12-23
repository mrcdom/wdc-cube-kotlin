// The conformance runner plays a host over a fake socket, with real waits (the handshake's Web Crypto, a quiet
// half second, the delay before a reconnection), and every client fixture runs in one test: well past Mocha's
// default 2 s, and past 30 s since the fixtures with a dropped socket grew in number. Karma, which hears nothing
// from the browser while that one test runs, waits as long.
config.set({
  browserNoActivityTimeout: 120000,
  client: {
    mocha: {
      timeout: 120000,
    },
  },
})
