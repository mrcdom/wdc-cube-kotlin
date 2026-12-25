package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.remote.RemoteAppSecurity

/** The signatures of the remote hosts these tests make: one random key for the whole run. */
val TEST_SECURITY = RemoteAppSecurity(RemoteAppSecurity.newKey())
