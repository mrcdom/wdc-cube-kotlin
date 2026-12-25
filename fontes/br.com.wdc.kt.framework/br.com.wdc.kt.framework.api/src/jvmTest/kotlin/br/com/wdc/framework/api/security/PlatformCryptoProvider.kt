package br.com.wdc.framework.api.security

actual fun platformCryptoProvider(): CryptoProvider = JceCryptoProvider()
