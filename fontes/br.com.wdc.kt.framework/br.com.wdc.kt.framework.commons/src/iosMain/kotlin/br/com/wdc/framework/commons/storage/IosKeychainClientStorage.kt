package br.com.wdc.framework.commons.storage

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithBytes
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * The persistent storage of an iOS app, in the Keychain: it is its own [secure] view. Each value is a
 * generic-password item of the service [service], readable only on this device after its first unlock, and left out of
 * backups.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosKeychainClientStorage(
    private val service: String = "wdc_session"
) : ClientStorage {

    override fun get(key: String): String? = read(key)

    override fun set(key: String, value: String?) {
        remove(key)
        if (value == null) return
        val bytes = value.encodeToByteArray()
        val data = bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) }
        val status = withQuery(key) { query, retain ->
            CFDictionaryAddValue(query, kSecValueData, retain(data))
            CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            SecItemAdd(query, null)
        }
        // a value that could not be kept is an error, not a silent loss of the session
        check(status == errSecSuccess) { "The Keychain refused to keep '$key' (OSStatus $status)" }
    }

    override fun remove(key: String) {
        withQuery(key) { query, _ -> SecItemDelete(query) }
    }

    override fun secure(): ClientStorage = this

    private fun read(key: String): String? = memScoped {
        val result = alloc<CFTypeRefVar>()
        val status = withQuery(key) { query, _ ->
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            SecItemCopyMatching(query, result.ptr)
        }
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(result.value) as? NSData ?: return null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    /**
     * Runs [block] with a query for the items of [service] — one of them when [key] is given. [block] adds what it
     * needs; what it bridges with the given `retain` is released afterwards.
     */
    private fun <T> withQuery(key: String?, block: (CFMutableDictionaryRef?, retain: (Any?) -> CFTypeRef?) -> T): T = memScoped {
        val retained = mutableListOf<CFTypeRef?>()
        val retain: (Any?) -> CFTypeRef? = { value -> CFBridgingRetain(value).also { retained += it } }
        val query = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, retain(service))
            if (key != null) CFDictionaryAddValue(query, kSecAttrAccount, retain(key))
            block(query, retain)
        } finally {
            retained.forEach { if (it != null) CFRelease(it) }
            CFRelease(query)
        }
    }
}
