package music.discovery.credential

import com.sun.jna.Library
import com.sun.jna.platform.mac.CoreFoundation.CFMutableDictionaryRef
import com.sun.jna.ptr.PointerByReference

internal interface SecurityFramework : Library {
    fun secKeychainCopyDefault(result: PointerByReference): Int

    fun secKeychainOpen(
        path: String,
        result: PointerByReference,
    ): Int

    fun secItemAdd(
        query: CFMutableDictionaryRef,
        result: PointerByReference?,
    ): Int

    fun secItemCopyMatching(
        query: CFMutableDictionaryRef,
        result: PointerByReference,
    ): Int

    fun secItemUpdate(
        query: CFMutableDictionaryRef,
        attributes: CFMutableDictionaryRef,
    ): Int

    fun secItemDelete(query: CFMutableDictionaryRef): Int
}
