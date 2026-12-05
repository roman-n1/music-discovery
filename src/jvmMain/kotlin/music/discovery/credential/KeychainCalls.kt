package music.discovery.credential

import com.sun.jna.FunctionMapper
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation
import com.sun.jna.platform.mac.CoreFoundation.CFDataRef
import com.sun.jna.platform.mac.CoreFoundation.CFIndex
import com.sun.jna.platform.mac.CoreFoundation.CFMutableDictionaryRef
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import com.sun.jna.platform.mac.CoreFoundation.CFTypeRef
import com.sun.jna.ptr.PointerByReference

private const val SECURITY = "Security"
private const val KEY_EXISTS = -25299
private const val KEY_ABSENT = -25300

internal class KeychainCalls {
    private val names = FunctionMapper { _, method -> method.name.replaceFirstChar(Char::uppercaseChar) }
    private val options = mapOf(Library.OPTION_FUNCTION_MAPPER to names)
    private val os = Native.load(SECURITY, SecurityFramework::class.java, options)
    private val security = NativeLibrary.getInstance(SECURITY)
    private val foundation = NativeLibrary.getInstance("CoreFoundation")
    private val cf = CoreFoundation.INSTANCE

    fun open(
        scope: KeychainScope,
        result: PointerByReference,
    ): Int =
        when (scope) {
            KeychainScope.Default -> os.secKeychainCopyDefault(result)
            is KeychainScope.File -> os.secKeychainOpen(scope.path.toAbsolutePath().toString(), result)
        }

    fun read(
        handle: Pointer,
        service: String,
        account: String,
        output: PointerByReference,
    ): Int =
        matching(handle, service, account) {
            setValue(key("kSecReturnData"), coreValue("kCFBooleanTrue"))
            os.secItemCopyMatching(this, output)
        }

    fun delete(
        handle: Pointer,
        service: String,
        account: String,
    ): Int = matching(handle, service, account) { os.secItemDelete(this) }

    fun put(
        handle: Pointer,
        service: String,
        account: String,
        bytes: ByteArray,
    ): Int {
        return keychainData(bytes).releasing { payload ->
            val updated = update(handle, service, account, payload)
            if (updated != KEY_ABSENT) return@releasing updated
            val added =
                identity(service, account) {
                    setValue(key("kSecUseKeychain"), CFTypeRef(handle))
                    setValue(key("kSecValueData"), payload)
                    os.secItemAdd(this, null)
                }
            if (added == KEY_EXISTS) update(handle, service, account, payload) else added
        }
    }

    private fun update(
        handle: Pointer,
        service: String,
        account: String,
        payload: CFDataRef,
    ): Int =
        matching(handle, service, account) {
            val query = this
            dictionary {
                setValue(key("kSecValueData"), payload)
                os.secItemUpdate(query, this)
            }
        }

    private fun <T> identity(
        service: String,
        account: String,
        block: CFMutableDictionaryRef.() -> T,
    ): T =
        CFStringRef.createCFString(service).releasing { serviceRef ->
            CFStringRef.createCFString(account).releasing { accountRef ->
                dictionary {
                    setValue(key("kSecClass"), key("kSecClassGenericPassword"))
                    setValue(key("kSecAttrService"), serviceRef)
                    setValue(key("kSecAttrAccount"), accountRef)
                    block()
                }
            }
        }

    private fun <T> matching(
        handle: Pointer,
        service: String,
        account: String,
        block: CFMutableDictionaryRef.() -> T,
    ): T =
        Memory(Native.POINTER_SIZE.toLong()).use { data ->
            data.setPointer(0, handle)
            val callback = foundation.getGlobalVariableAddress("kCFTypeArrayCallBacks")
            cf.CFArrayCreate(null, data, CFIndex(1), callback).releasing { list ->
                identity(service, account) {
                    setValue(key("kSecMatchSearchList"), list)
                    setValue(key("kSecUseAuthenticationUI"), key("kSecUseAuthenticationUIFail"))
                    block()
                }
            }
        }

    private fun key(symbol: String): CFTypeRef = CFTypeRef(security.getGlobalVariableAddress(symbol).getPointer(0))

    private fun coreValue(symbol: String): CFTypeRef {
        val address = foundation.getGlobalVariableAddress(symbol)
        return CFTypeRef(address.getPointer(0))
    }

    private fun <T> dictionary(block: CFMutableDictionaryRef.() -> T): T {
        val keys = foundation.getGlobalVariableAddress("kCFTypeDictionaryKeyCallBacks")
        val values = foundation.getGlobalVariableAddress("kCFTypeDictionaryValueCallBacks")
        return cf.CFDictionaryCreateMutable(null, CFIndex(0), keys, values).releasing(block)
    }
}

internal inline fun <R : CFTypeRef, T> R.releasing(block: (R) -> T): T =
    try {
        block(this)
    } finally {
        release()
    }
