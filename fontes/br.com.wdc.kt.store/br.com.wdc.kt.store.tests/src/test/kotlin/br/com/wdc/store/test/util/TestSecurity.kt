package br.com.wdc.store.test.util

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.store.view.remote.RemoteStoreApplication

/** The signatures of the remote hosts these tests make: one random key for the whole run. */
val TEST_SECURITY = RemoteAppSecurity(RemoteAppSecurity.newKey())

/** What makes the Store's remote sessions in these tests, signed with [TEST_SECURITY]. */
val REMOTE_HOSTING = RemoteStoreApplication.hosting(TEST_SECURITY)

/** The Store's remote sessions in these tests. */
val REMOTE_APPS = REMOTE_HOSTING.registry()
