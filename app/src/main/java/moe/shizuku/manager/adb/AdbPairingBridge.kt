package moe.shizuku.manager.adb

/**
 * 预编译 `libadb.so` 的最小 JNI 桥接壳（严格对齐 `JNI_OnLoad` 注册的类名与方法签名）。
 *
 * 仅提供 SPAKE2 密钥交换与加密通道原语，零外部依赖，受 `proguard-rules.pro` 显式保留。
 * 注意：`libadb.so` 的 `JNI_OnLoad` 仅注册 `PairingContext` 的 6 个 native 方法，
 * 不包含 `AdbPairingClient.available()`，因此此处通过加载结果判定可用性。
 */
internal class PairingContext private constructor(private val nativePtr: Long) {

    val msg: ByteArray = nativeMsg(nativePtr)

    fun initCipher(theirMsg: ByteArray): Boolean = nativeInitCipher(nativePtr, theirMsg)

    fun encrypt(input: ByteArray): ByteArray? = nativeEncrypt(nativePtr, input)

    fun decrypt(input: ByteArray): ByteArray? = nativeDecrypt(nativePtr, input)

    fun destroy() = nativeDestroy(nativePtr)

    private external fun nativeMsg(nativePtr: Long): ByteArray
    private external fun nativeInitCipher(nativePtr: Long, inbuf: ByteArray): Boolean
    private external fun nativeEncrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?
    private external fun nativeDecrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?
    private external fun nativeDestroy(nativePtr: Long)

    companion object {
        init {
            AdbPairingClient.ensureLoaded()
        }

        fun create(password: ByteArray): PairingContext? {
            if (!AdbPairingClient.ensureLoaded()) return null
            val ptr = nativeConstructor(true, password)
            return if (ptr != 0L) PairingContext(ptr) else null
        }

        @JvmStatic
        private external fun nativeConstructor(isClient: Boolean, password: ByteArray): Long
    }
}

internal object AdbPairingClient {
    @Volatile
    private var loaded = false

    @Volatile
    private var lastLoadError: String? = null

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (loaded) return true
            return try {
                System.loadLibrary("adb")
                loaded = true
                lastLoadError = null
                true
            } catch (t: Throwable) {
                lastLoadError = t.message ?: t.javaClass.simpleName
                false
            }
        }
    }

    fun loadError(): String? = lastLoadError
}
