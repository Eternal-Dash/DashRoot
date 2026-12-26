package com.dashroot.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.ssl.SSLSockets
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.adb.AdbPairingClient
import moe.shizuku.manager.adb.PairingContext
import java.util.concurrent.atomic.AtomicBoolean
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

private val uidField = Regex("""uid=[0-9]+(?:\([^\s()]+\))?(?=\s|$)""")
private val shellUid = Regex("""\buid=2000\b""")

/** 仅展示 id 输出开头的真实 UID 字段，拒绝含多个身份的输出。 */
internal fun formatUidSummary(idOutput: String): String {
    val output = idOutput.trim()
    if ('\n' in output || '\r' in output) return ""
    val field = uidField.matchAt(output, 0) ?: return ""
    if (output.indexOf("uid=", field.value.length) >= 0) return ""
    return field.value
}

internal fun isVerifiedShellIdentity(idOutput: String): Boolean =
    shellUid.matchesAt(formatUidSummary(idOutput), 0)

/** 内置迷你无线调试（UID 2000）状态枚举。 */
internal enum class WirelessAdbPhase {
    IDLE,
    CHECKING,
    NEED_ENABLE_WIFI_ADB,
    NEED_TAP_PAIR,
    READY_FOR_CODE,
    PAIRING,
    CONNECTING,
    AUTHORIZING,
    READY,
    ERROR,
}

internal data class WirelessAdbUiState(
    val phase: WirelessAdbPhase = WirelessAdbPhase.IDLE,
    val message: String = "",
    val pairingHost: String = "",
    val pairingPort: Int = -1,
    val connectHost: String = "",
    val connectPort: Int = -1,
    val hasPairedBefore: Boolean = false,
    val hasWriteSecureSettings: Boolean = false,
    val dashrootAuthorized: Boolean = false,
    val uidSummary: String = "",
    /** 是否处于独立键盘配对页面（仅点击开始配对后打开；确认激活授权成功后自动撤掉并还原原步骤页）。 */
    val pairingScreenOpen: Boolean = false,
    /** 用户在独立键盘页主动点击「返回说明」时的单调序号，避免进入步骤首帧与 IDLE 态产生竞态。 */
    val cancelSeq: Long = 0L,
    /** 每次交互配对会话的唯一递增 ID，用于防重复拉起系统设置。 */
    val sessionId: Long = 0L,
    /** 待由前台独立配对页在首帧布局完成后消费一次的自动分屏启动会话 ID。 */
    val pendingSettingsLaunchSessionId: Long = 0L,
    /** 宿主 Activity 当前是否真实处于分屏/多窗口模式。 */
    val inMultiWindow: Boolean = false,
    /** 宿主 Activity 当前是否处于前台可见态（onStop 后为 false）。 */
    val hostVisible: Boolean = true,
    /** 本次配对会话中发起相邻分屏跳转后，检测到被系统设置全屏覆盖切到后台（例如设置不支持分屏）。 */
    val splitCoverDetected: Boolean = false,
    /** 已向用户展示「请切小窗」教程，待检测到宿主进入小窗模式后自动帮用户切回底层「无线调试」页。 */
    val awaitingFreeformAutoOpen: Boolean = false,
    /** 本次交互配对期间曾使用或激活了后台通知栏直输模式（用于在后台配对完成后推送一次返回提示）。 */
    val notificationPairingActive: Boolean = false,
    /** 静默检测到开发者选项未开启时，在说明页展示开启指引弹窗，绝不强行跳转分屏。 */
    val developerOptionsGuideVisible: Boolean = false,
) {
    val ready: Boolean get() = phase == WirelessAdbPhase.READY && connectPort > 0 && dashrootAuthorized
    val busySubmitting: Boolean
        get() = phase == WirelessAdbPhase.PAIRING ||
            phase == WirelessAdbPhase.CONNECTING ||
            phase == WirelessAdbPhase.AUTHORIZING
}

/** 已配对设备的静默自动重连总预算（毫秒）：超时后自动切入分屏配对页。 */
internal const val SILENT_RECONNECT_TIMEOUT_MS: Long = 5_000L

internal fun shouldAttemptSilentReconnect(hasPairedBefore: Boolean): Boolean = hasPairedBefore

internal fun silentRemainingMs(deadlineElapsedMs: Long, nowElapsedMs: Long): Long =
    (deadlineElapsedMs - nowElapsedMs).coerceAtLeast(0L)

internal fun silentProbeTimeoutMs(remainingMs: Long, capMs: Int = 1800): Int =
    remainingMs.coerceIn(0L, capMs.toLong()).toInt()

/**
 * 静默检测系统「开发者选项」是否已开启（零权限要求）。
 * 开发者选项关闭时，直接分屏拉起「无线调试」会被系统拒绝并显示灰屏，因此须在进入分屏前先做前置判断。
 */
internal fun isDeveloperOptionsEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getInt(
        context.applicationContext.contentResolver,
        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
        0,
    ) == 1
}.getOrDefault(false)

/** 打开系统「关于平板 / 关于本机」页面，方便用户连续点击版本号开启开发者选项。 */
internal fun openDeviceInfoSettings(context: Context): Boolean {
    val about = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching { context.startActivity(about); true }.getOrElse {
        val fallback = Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback); true }.getOrDefault(false)
    }
}

/**
 * 一步空降系统「无线调试」二级详情页，附加 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 实现左右 50/50 分屏。
 */
internal fun launchWirelessDebugging(context: Context, adjacent: Boolean = true): Boolean {
    val flags = if (adjacent) {
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
    } else {
        Intent.FLAG_ACTIVITY_NEW_TASK
    }
    val tiles = listOf(
        ComponentName("com.android.settings", "com.android.settings.development.qstile.AdbWirelessDebuggingDevelopmentTile"),
        ComponentName("com.android.settings", "com.android.settings.development.qstile.DevelopmentTiles\$WirelessDebugging"),
    )
    for (tile in tiles) {
        val exists = runCatching {
            context.packageManager.getServiceInfo(tile, PackageManager.MATCH_DISABLED_COMPONENTS)
            true
        }.getOrDefault(false)
        if (exists) {
            val intent = Intent("android.service.quicksettings.action.QS_TILE_PREFERENCES").apply {
                setPackage("com.android.settings")
                putExtra(Intent.EXTRA_COMPONENT_NAME, tile)
                addFlags(flags)
            }
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return true
        }
    }
    return launchDeveloperSettings(context, adjacent)
}

/** 直接打开「开发者选项」并提示定位到「无线调试」（绕过 QS 透明网关，供分屏异常时备选）。 */
internal fun launchDeveloperSettings(context: Context, adjacent: Boolean = true): Boolean {
    val flags = if (adjacent) {
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
    } else {
        Intent.FLAG_ACTIVITY_NEW_TASK
    }
    val fallback = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
        setPackage("com.android.settings")
        addFlags(flags)
        putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
    }
    return runCatching { context.startActivity(fallback); true }.getOrElse {
        val plain = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply { addFlags(flags) }
        runCatching { context.startActivity(plain); true }.getOrDefault(false)
    }
}

internal fun launchWirelessDebuggingAdjacent(context: Context): Boolean =
    launchWirelessDebugging(context, adjacent = true)

/* =========================== 零依赖纯 Kotlin X.509 & ADB Key =========================== */

internal object SelfSignedX509Der {
    private val OID_RSA_SHA256 = byteArrayOf(
        0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B,
    )
    private val OID_CN = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    private fun derLength(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len < 0x100 -> byteArrayOf(0x81.toByte(), len.toByte())
        len < 0x10000 -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        else -> byteArrayOf(0x83.toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte())
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val len = derLength(content.size)
        return ByteArray(1 + len.size + content.size).apply {
            this[0] = tag.toByte()
            len.copyInto(this, 1)
            content.copyInto(this, 1 + len.size)
        }
    }

    private fun seq(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return tlv(0x30, out.toByteArray())
    }

    private fun nameCn(cn: String): ByteArray {
        val atv = seq(OID_CN, tlv(0x0C, cn.toByteArray(Charsets.UTF_8)))
        return seq(tlv(0x31, atv))
    }

    /** 零 BouncyCastle 依赖生成标准自签名 RSA X.509 v3 证书（有效期 2020-01-01 ~ 2048-01-01）。 */
    fun generate(privateKey: RSAPrivateKey, publicKey: RSAPublicKey, commonName: String = "DashRoot"): X509Certificate {
        val algId = seq(OID_RSA_SHA256, byteArrayOf(0x05, 0x00))
        val version = tlv(0xA0, tlv(0x02, byteArrayOf(0x02))) // v3
        val serial = tlv(0x02, byteArrayOf(0x01))
        val dn = nameCn(commonName)
        val validity = seq(
            tlv(0x17, "200101000000Z".toByteArray(Charsets.US_ASCII)),
            tlv(0x17, "480101000000Z".toByteArray(Charsets.US_ASCII)),
        )
        val spki = publicKey.encoded
        val tbs = seq(version, serial, algId, dn, validity, dn, spki)

        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(tbs)
        }.sign()
        val bitString = ByteArray(1 + sig.size).apply {
            this[0] = 0x00
            sig.copyInto(this, 1)
        }
        val certDer = seq(tbs, algId, tlv(0x03, bitString))
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }
}

internal class DashAdbKey private constructor(
    private val privateKey: RSAPrivateKey,
    private val publicKey: RSAPublicKey,
    private val certificate: X509Certificate,
    private val name: String,
) {
    val adbPublicKey: ByteArray by lazy { encodeAdbPublicKey(publicKey, name) }

    val sslContext: SSLContext by lazy {
        val keyManager = object : X509ExtendedKeyManager() {
            private val alias = "dashroot"
            override fun chooseClientAlias(keyTypes: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
                if (keyTypes?.any { it == "RSA" } == true) alias else null
            override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
                if (alias == this.alias) arrayOf(certificate) else null
            override fun getPrivateKey(alias: String?): PrivateKey? =
                if (alias == this.alias) privateKey else null
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        }
        val trustManager = object : X509ExtendedTrustManager() {
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {}
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {}
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {}
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {}
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        SSLContext.getInstance("TLSv1.3").apply {
            init(arrayOf(keyManager), arrayOf(trustManager), SecureRandom())
        }
    }

    fun signToken(data: ByteArray?): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        cipher.update(PKCS1_SHA1_PADDING)
        return cipher.doFinal(data ?: ByteArray(0))
    }

    companion object {
        private const val MODULUS_BYTES = 2048 / 8
        private const val MODULUS_WORDS = MODULUS_BYTES / 4
        private const val ADB_RSA_KEY_SIZE = 524

        private val PKCS1_SHA1_PADDING = ByteArray(236).apply {
            this[0] = 0x00
            this[1] = 0x01
            for (i in 2 until 220) this[i] = 0xFF.toByte()
            this[220] = 0x00
            val asn1 = byteArrayOf(
                0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
                0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14,
            )
            asn1.copyInto(this, 221)
        }

        fun loadOrCreate(keyFile: File, name: String = "dashroot@localhost"): DashAdbKey {
            var priv: RSAPrivateKey? = if (keyFile.isFile) {
                runCatching {
                    KeyFactory.getInstance("RSA")
                        .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())) as RSAPrivateKey
                }.getOrNull()
            } else null
            if (priv == null) {
                val kp = KeyPairGenerator.getInstance("RSA").apply {
                    initialize(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
                }.generateKeyPair()
                priv = kp.private as RSAPrivateKey
                runCatching {
                    keyFile.parentFile?.mkdirs()
                    keyFile.writeBytes(priv.encoded)
                    keyFile.setReadable(false, false)
                    keyFile.setReadable(true, true)
                }
            }
            val pub = KeyFactory.getInstance("RSA")
                .generatePublic(RSAPublicKeySpec(priv.modulus, RSAKeyGenParameterSpec.F4)) as RSAPublicKey
            val cert = SelfSignedX509Der.generate(priv, pub, "DashRoot")
            return DashAdbKey(priv, pub, cert, name)
        }

        private fun encodeAdbPublicKey(pub: RSAPublicKey, name: String): ByteArray {
            val r32 = BigInteger.ZERO.setBit(32)
            val n0inv = pub.modulus.remainder(r32).modInverse(r32).negate()
            val r = BigInteger.ZERO.setBit(MODULUS_BYTES * 8)
            val rr = r.modPow(BigInteger.valueOf(2), pub.modulus)

            fun writeWords(buf: ByteBuffer, value: BigInteger) {
                var tmp = value
                repeat(MODULUS_WORDS) {
                    val dr = tmp.divideAndRemainder(r32)
                    tmp = dr[0]
                    buf.putInt(dr[1].toInt())
                }
            }

            val buf = ByteBuffer.allocate(ADB_RSA_KEY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(MODULUS_WORDS)
            buf.putInt(n0inv.toInt())
            writeWords(buf, pub.modulus)
            writeWords(buf, rr)
            buf.putInt(pub.publicExponent.toInt())

            val b64 = Base64.encode(buf.array(), Base64.NO_WRAP)
            val tail = " $name\u0000".toByteArray(Charsets.UTF_8)
            return ByteArray(b64.size + tail.size).apply {
                b64.copyInto(this, 0)
                tail.copyInto(this, b64.size)
            }
        }
    }
}

/* =========================== TLS ADB Client & SPAKE2 Pairing =========================== */

private object DashAdbProtocol {
    const val A_CNXN = 0x4e584e43
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_STLS = 0x534C5453
    const val A_VERSION = 0x01000000
    const val A_MAXDATA = 4096
    const val A_STLS_VERSION = 0x01000000
    const val ADB_AUTH_SIGNATURE = 2
    const val ADB_AUTH_RSAPUBLICKEY = 3
}

private class DashAdbMessage(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val dataLength: Int,
    val dataCrc: Int,
    val magic: Int,
    val data: ByteArray?,
) {
    constructor(command: Int, arg0: Int, arg1: Int, text: String) :
        this(command, arg0, arg1, "$text\u0000".toByteArray(Charsets.UTF_8))

    constructor(command: Int, arg0: Int, arg1: Int, payload: ByteArray?) :
        this(command, arg0, arg1, payload?.size ?: 0, checksum(payload), (command.toLong() xor 0xFFFFFFFFL).toInt(), payload)

    fun validateOrThrow() {
        if (command != (magic xor -1)) throw IOException("ADB 帧魔数校验失败")
        if (dataLength != 0 && checksum(data) != dataCrc) throw IOException("ADB 帧校验和不匹配")
    }

    fun toBytes(): ByteArray = ByteBuffer.allocate(24 + (data?.size ?: 0))
        .order(ByteOrder.LITTLE_ENDIAN)
        .apply {
            putInt(command); putInt(arg0); putInt(arg1)
            putInt(dataLength); putInt(dataCrc); putInt(magic)
            if (data != null) put(data)
        }.array()

    companion object {
        private fun checksum(payload: ByteArray?): Int {
            if (payload == null) return 0
            var sum = 0
            for (b in payload) sum += (b.toInt() and 0xFF)
            return sum
        }
    }
}

internal class DashAdbClient(
    private val host: String,
    private val port: Int,
    private val key: DashAdbKey,
) : Closeable {

    private var rawSocket: Socket? = null
    private var tlsSocket: SSLSocket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null

    fun connect(timeoutMs: Int = 5000, ioTimeoutMs: Int = 15_000) {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), timeoutMs)
        sock.tcpNoDelay = true
        sock.soTimeout = ioTimeoutMs
        rawSocket = sock
        input = DataInputStream(sock.getInputStream())
        output = DataOutputStream(sock.getOutputStream())

        write(DashAdbProtocol.A_CNXN, DashAdbProtocol.A_VERSION, DashAdbProtocol.A_MAXDATA, "host::")
        var msg = read()
        if (msg.command == DashAdbProtocol.A_STLS) {
            write(DashAdbProtocol.A_STLS, DashAdbProtocol.A_STLS_VERSION, 0, null as ByteArray?)
            val ssl = key.sslContext.socketFactory.createSocket(sock, host, port, true) as SSLSocket
            ssl.soTimeout = ioTimeoutMs
            ssl.startHandshake()
            tlsSocket = ssl
            input = DataInputStream(ssl.inputStream)
            output = DataOutputStream(ssl.outputStream)
            msg = read()
        } else if (msg.command == DashAdbProtocol.A_AUTH) {
            write(DashAdbProtocol.A_AUTH, DashAdbProtocol.ADB_AUTH_SIGNATURE, 0, key.signToken(msg.data))
            msg = read()
            if (msg.command != DashAdbProtocol.A_CNXN) {
                write(DashAdbProtocol.A_AUTH, DashAdbProtocol.ADB_AUTH_RSAPUBLICKEY, 0, key.adbPublicKey)
                msg = read()
            }
        }
        if (msg.command != DashAdbProtocol.A_CNXN) throw IOException("ADB 连接握手失败(${msg.command})")
    }

    fun shell(command: String, readTimeoutMs: Int = 15_000, onChunk: ((ByteArray) -> Unit)? = null): String {
        val out = ByteArrayOutputStream()
        tlsSocket?.soTimeout = readTimeoutMs
        rawSocket?.soTimeout = readTimeoutMs
        val localId = 1
        write(DashAdbProtocol.A_OPEN, localId, 0, "shell:$command")
        var msg = read()
        when (msg.command) {
            DashAdbProtocol.A_OKAY -> {
                while (true) {
                    msg = read()
                    val remoteId = msg.arg0
                    when (msg.command) {
                        DashAdbProtocol.A_WRTE -> {
                            val bytes = msg.data
                            if (bytes != null && bytes.isNotEmpty()) {
                                out.write(bytes)
                                onChunk?.invoke(bytes)
                            }
                            write(DashAdbProtocol.A_OKAY, localId, remoteId, null as ByteArray?)
                        }
                        DashAdbProtocol.A_CLSE -> {
                            write(DashAdbProtocol.A_CLSE, localId, remoteId, null as ByteArray?)
                            break
                        }
                        else -> throw IOException("ADB shell 收到未知帧(${msg.command})")
                    }
                }
            }
            DashAdbProtocol.A_CLSE -> {
                write(DashAdbProtocol.A_CLSE, localId, msg.arg0, null as ByteArray?)
            }
            else -> throw IOException("ADB shell 打开通道失败(${msg.command})")
        }
        return out.toString("UTF-8")
    }

    private fun write(cmd: Int, a0: Int, a1: Int, text: String) {
        val o = output ?: throw IOException("ADB 未连接")
        o.write(DashAdbMessage(cmd, a0, a1, text).toBytes())
        o.flush()
    }

    private fun write(cmd: Int, a0: Int, a1: Int, payload: ByteArray?) {
        val o = output ?: throw IOException("ADB 未连接")
        o.write(DashAdbMessage(cmd, a0, a1, payload).toBytes())
        o.flush()
    }

    private fun read(): DashAdbMessage {
        val inp = input ?: throw IOException("ADB 未连接")
        val hdr = ByteArray(24)
        inp.readFully(hdr, 0, 24)
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val a0 = bb.int
        val a1 = bb.int
        val len = bb.int
        val crc = bb.int
        val magic = bb.int
        val data = if (len > 0) ByteArray(len).also { inp.readFully(it, 0, len) } else null
        return DashAdbMessage(cmd, a0, a1, len, crc, magic, data).also { it.validateOrThrow() }
    }

    override fun close() {
        runCatching { tlsSocket?.close() }
        runCatching { rawSocket?.close() }
    }
}

private class InvalidPairingCodeException : IOException("配对码不正确，请核对当前显示的 6 位数字后重新输入")

private class DashAdbPairingClient(
    private val host: String,
    private val port: Int,
    private val code: String,
    private val key: DashAdbKey,
) : Closeable {
    private var sock: Socket? = null
    private var ssl: SSLSocket? = null
    private var pairing: PairingContext? = null

    fun pair(): Boolean {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), 5000)
        s.tcpNoDelay = true
        s.soTimeout = 10_000
        sock = s

        val tls = key.sslContext.socketFactory.createSocket(s, host, port, true) as SSLSocket
        tls.soTimeout = 10_000
        tls.startHandshake()
        ssl = tls

        val input = DataInputStream(tls.inputStream)
        val output = DataOutputStream(tls.outputStream)

        val keyMaterial = exportKeyingMaterial(tls)
        val codeBytes = code.toByteArray(Charsets.UTF_8)
        val password = ByteArray(codeBytes.size + keyMaterial.size).apply {
            codeBytes.copyInto(this, 0)
            keyMaterial.copyInto(this, codeBytes.size)
        }
        val ctx = PairingContext.create(password)
            ?: throw IOException("无法初始化 SPAKE2 配对上下文(${AdbPairingClient.loadError() ?: "native error"})")
        pairing = ctx

        // 1. 交换 SPAKE2 消息
        val ourMsg = ctx.msg
        writePacket(output, 0.toByte(), ourMsg)
        val theirSpake = readPacket(input, expectedType = 0.toByte()) ?: return false
        if (!ctx.initCipher(theirSpake)) return false

        // 2. 交换加密后的 PeerInfo (8192 B: type 0 + ADB RSA 公钥)
        val peerBuf = ByteArray(8192)
        peerBuf[0] = 0
        key.adbPublicKey.copyInto(peerBuf, 1, 0, minOf(key.adbPublicKey.size, peerBuf.size - 1))
        val encrypted = ctx.encrypt(peerBuf) ?: return false
        writePacket(output, 1.toByte(), encrypted)

        val theirEncrypted = readPacket(input, expectedType = 1.toByte()) ?: return false
        val decrypted = ctx.decrypt(theirEncrypted) ?: throw InvalidPairingCodeException()
        return decrypted.size == 8192
    }

    private fun writePacket(out: DataOutputStream, type: Byte, payload: ByteArray) {
        val hdr = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
            .put(1.toByte())
            .put(type)
            .putInt(payload.size)
            .array()
        out.write(hdr)
        out.write(payload)
        out.flush()
    }

    private fun readPacket(inp: DataInputStream, expectedType: Byte): ByteArray? {
        val hdr = ByteArray(6)
        inp.readFully(hdr)
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
        val version = bb.get()
        val type = bb.get()
        val size = bb.int
        if (version != 1.toByte() || type != expectedType || size <= 0 || size > 16384) return null
        return ByteArray(size).also { inp.readFully(it) }
    }

    /**
     * 导出 TLS Keying Material：
     * - Android 14+ (API 34+) 直接使用官方公开 API `android.net.ssl.SSLSockets.exportKeyingMaterial`，
     *   完全无 hidden API 限制；
     * - Android 11–13 回退反射调用系统 Conscrypt。
     */
    private fun exportKeyingMaterial(tlsSocket: SSLSocket): ByteArray {
        if (Build.VERSION.SDK_INT >= 34) {
            return SSLSockets.exportKeyingMaterial(tlsSocket, "adb-label\u0000", null, 64)
                ?: throw IOException("SSLSockets.exportKeyingMaterial 返回空值")
        }
        val clazz = Class.forName("com.android.org.conscrypt.Conscrypt")
        val method = clazz.getMethod(
            "exportKeyingMaterial",
            SSLSocket::class.java,
            String::class.java,
            ByteArray::class.java,
            Int::class.javaPrimitiveType,
        )
        return (method.invoke(null, tlsSocket, "adb-label\u0000", null, 64) as? ByteArray)
            ?: throw IOException("Conscrypt.exportKeyingMaterial 返回空值")
    }

    override fun close() {
        runCatching { pairing?.destroy() }
        runCatching { ssl?.close() }
        runCatching { sock?.close() }
    }
}

/* =========================== 双路 mDNS 本机发现 =========================== */

private class LocalAdbMdns(
    context: Context,
    private val serviceType: String,
    private val onResult: (String, Int) -> Unit,
) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    @Volatile private var running = false
    @Volatile private var registered = false
    @Volatile private var activeName: String? = null

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String?) { registered = true }
        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) { registered = false }
        override fun onDiscoveryStopped(serviceType: String?) { registered = false }
        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (!running) return
            runCatching {
                @Suppress("DEPRECATION")
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) {}
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        handleResolved(resolved)
                    }
                })
            }
        }
        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            if (!running) return
            if (serviceInfo.serviceName == activeName) {
                activeName = null
                onResult("", -1)
            }
        }
    }

    fun start() {
        if (running) return
        running = true
        if (!registered) {
            runCatching { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener) }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        if (registered) {
            runCatching { nsd.stopServiceDiscovery(discoveryListener) }
            registered = false
        }
    }

    private fun handleResolved(info: NsdServiceInfo) {
        if (!running) return
        @Suppress("DEPRECATION")
        val host = info.host?.hostAddress ?: return
        val port = info.port
        if (port <= 0) return
        val isLocal = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence().any { iface ->
                iface.inetAddresses.asSequence().any { it.hostAddress == host }
            }
        }.getOrDefault(false)
        if (!isLocal) return
        val portOccupied = try {
            ServerSocket().use {
                it.bind(InetSocketAddress(host, port), 1)
                false
            }
        } catch (_: IOException) {
            true
        }
        if (portOccupied) {
            activeName = info.serviceName
            onResult(host, port)
        }
    }

    companion object {
        const val TLS_CONNECT = "_adb-tls-connect._tcp"
        const val TLS_PAIRING = "_adb-tls-pairing._tcp"
    }
}

/* =========================== 进程级内置无线 ADB 引擎 =========================== */

/**
 * DashRoot 内置极简无线调试引擎（零外部 Shizuku 依赖，进程级单例，不占用 DashRootApp 寄存器）。
 *
 * 严格遵守 TB322FC（Android 17 / ZUXOS 2.5）实测避坑规则：
 * - 不引入无障碍服务；
 * - 激活后不主动写 `adb_wifi_enabled = 0`（避免 `stopAdbd()` 触发 cgroup v2 `KillProcessGroup`）；
 * - 不以 `Settings.Global.ADB_ENABLED` 做前置阻断，只信双路 mDNS 与真实本地 TLS 连接结果；
 * - 二次运行若曾配对且拥有 `WRITE_SECURE_SETTINGS`，先注册监听再静默打开 `adb_wifi_enabled = 1`。
 */
internal object WirelessAdbEngine {

    private const val TAG = "DashRootWirelessAdb"
    private const val PREFS = "dashroot_wireless_adb"
    private const val KEY_PAIRED = "paired_once"
    private const val KEY_SELF_GRANTED = "dashroot_self_granted"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(WirelessAdbUiState())
    val status = mutable.asStateFlow()

    @Volatile private var connectMdns: LocalAdbMdns? = null
    @Volatile private var pairingMdns: LocalAdbMdns? = null
    @Volatile private var activeJob: Job? = null
    @Volatile private var activeExecClient: DashAdbClient? = null
    @Volatile private var activeProbeClient: DashAdbClient? = null
    @Volatile private var autoDirectTriedForPort: Int = -1
    private val pairingInFlight = AtomicBoolean(false)

    private fun adbKey(context: Context): DashAdbKey =
        DashAdbKey.loadOrCreate(File(context.applicationContext.filesDir, "dashroot-adb.key"))

    private fun hasPairedBefore(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false)

    private fun markPairedOnly(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PAIRED, true)
            .apply()
    }

    private fun markPairedAndGranted(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PAIRED, true)
            .putBoolean(KEY_SELF_GRANTED, true)
            .apply()
    }

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.applicationContext.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /** 实时同步宿主 Activity 是否处于系统分屏/多窗口态（兼容既有调用点）。 */
    fun updateMultiWindowState(inMultiWindow: Boolean) {
        mutable.update { if (it.inMultiWindow == inMultiWindow) it else it.copy(inMultiWindow = inMultiWindow) }
    }

    /** 由 `MainActivity` 生命周期统一推送宿主可见性、多窗口状态与分屏覆盖判定。 */
    fun onHostWindowUpdate(
        context: Context,
        visible: Boolean,
        inMultiWindow: Boolean,
        splitCoverDetected: Boolean,
    ) {
        val app = context.applicationContext
        var nextState: WirelessAdbUiState? = null
        mutable.update { cur ->
            val nextCover = when {
                inMultiWindow || cur.ready -> false
                splitCoverDetected -> true
                else -> cur.splitCoverDetected
            }
            val nextAwaitFreeform = when {
                cur.ready || !cur.pairingScreenOpen -> false
                nextCover && !inMultiWindow -> true
                else -> cur.awaitingFreeformAutoOpen
            }
            val nextNotifActive = when {
                cur.ready && visible -> false
                cur.pairingScreenOpen && !visible -> true
                else -> cur.notificationPairingActive
            }
            if (cur.hostVisible == visible &&
                cur.inMultiWindow == inMultiWindow &&
                cur.splitCoverDetected == nextCover &&
                cur.awaitingFreeformAutoOpen == nextAwaitFreeform &&
                cur.notificationPairingActive == nextNotifActive
            ) {
                cur
            } else {
                cur.copy(
                    hostVisible = visible,
                    inMultiWindow = inMultiWindow,
                    splitCoverDetected = nextCover,
                    awaitingFreeformAutoOpen = nextAwaitFreeform,
                    notificationPairingActive = nextNotifActive,
                ).also { nextState = it }
            }
        }
        nextState?.let { WirelessPairingNotifier.sync(app, it) }
    }

    /** 原子消费一次「用户已切入小窗，自动帮用户切回系统无线调试页」事件。 */
    fun consumeFreeformAutoOpen(sessionId: Long): Boolean {
        var consumed = false
        mutable.update { cur ->
            if (cur.awaitingFreeformAutoOpen && cur.sessionId == sessionId && sessionId > 0L && cur.pairingScreenOpen && !cur.ready) {
                consumed = true
                cur.copy(awaitingFreeformAutoOpen = false)
            } else {
                cur
            }
        }
        return consumed
    }

    /** 通知栏 RemoteInput 收到非 6 位数字时，原地刷新通知报错并保持输入框可重填。 */
    fun reportNotificationInputInvalid(context: Context) {
        val app = context.applicationContext
        var nextState: WirelessAdbUiState? = null
        mutable.update { cur ->
            if (!cur.pairingScreenOpen || cur.ready || cur.busySubmitting) {
                cur
            } else {
                cur.copy(
                    phase = WirelessAdbPhase.ERROR,
                    message = "配对码必须为 6 位数字，请核对当前 6 位配对码后重试。",
                    notificationPairingActive = true,
                ).also { nextState = it }
            }
        }
        nextState?.let { WirelessPairingNotifier.sync(app, it) }
    }

    /** 消费一次自动拉起系统设置的事件（在独立配对页首帧布局完成且宿主处于 RESUMED 时调用）。 */
    fun consumePendingSettingsLaunch(sessionId: Long): Boolean {
        var consumed = false
        mutable.update { cur ->
            if (cur.pendingSettingsLaunchSessionId == sessionId && sessionId > 0L) {
                consumed = true
                cur.copy(pendingSettingsLaunchSessionId = 0L)
            } else {
                cur
            }
        }
        return consumed
    }

    /** 检查当前已有连接是否仍然存活（不弹出任何界面）。 */
    fun isSessionAlive(context: Context): Boolean {
        val current = mutable.value
        val port = current.connectPort
        if (port <= 0) return false
        val candidates = listOfNotNull("127.0.0.1", current.connectHost.takeIf { it.isNotBlank() && it != "127.0.0.1" })
        for (host in candidates) {
            val alive = runCatching {
                DashAdbClient(host, port, adbKey(context)).use { client ->
                    client.connect(2500)
                    val idOut = client.shell("id", readTimeoutMs = 3000)
                    isVerifiedShellIdentity(idOut)
                }
            }.getOrDefault(false)
            if (alive) return true
        }
        return false
    }

    /** 显示「请先开启开发者选项」指引弹窗，不进入分屏配对页。 */
    fun showDeveloperOptionsGuide() {
        mutable.update { cur ->
            cur.copy(
                phase = WirelessAdbPhase.IDLE,
                pairingScreenOpen = false,
                pendingSettingsLaunchSessionId = 0L,
                developerOptionsGuideVisible = true,
            )
        }
    }

    /** 关闭「请先开启开发者选项」指引弹窗。 */
    fun dismissDeveloperOptionsGuide() {
        mutable.update { cur ->
            if (!cur.developerOptionsGuideVisible) cur else cur.copy(developerOptionsGuideVisible = false)
        }
    }

    /**
     * 触发无线调试激活：
     * 0) 先静默检测「开发者选项」是否已开启；未开启则直接弹出开启教程弹窗，绝不强行跳分屏；
     * 1) 从未配对过的新设备 → 不白等 5 秒，直接进入独立配对页并拉起分屏设置；
     * 2) 已配对过的设备 → 停留在当前说明页静默尝试自动重连（单调时钟总预算 5 秒），
     *    期间绝不跳转配对页；5 秒内校验 UID 2000 通过直接就绪，超时后原子切入分屏配对页。
     */
    fun startActivation(context: Context, autoSplitScreen: Boolean = true) {
        val app = context.applicationContext
        if (!isDeveloperOptionsEnabled(app)) {
            activeJob?.cancel()
            runCatching { activeProbeClient?.close() }
            activeProbeClient = null
            pairingInFlight.set(false)
            mutable.update { cur ->
                cur.copy(
                    phase = WirelessAdbPhase.IDLE,
                    message = "",
                    uidSummary = "",
                    dashrootAuthorized = false,
                    pairingScreenOpen = false,
                    pendingSettingsLaunchSessionId = 0L,
                    developerOptionsGuideVisible = true,
                    cancelSeq = cur.cancelSeq + 1L,
                )
            }
            return
        }

        activeJob?.cancel()
        runCatching { activeProbeClient?.close() }
        activeProbeClient = null
        pairingInFlight.set(false)
        autoDirectTriedForPort = -1

        val paired = hasPairedBefore(app)
        val canWriteSecure = hasWriteSecureSettings(app)
        val cachedHost = mutable.value.connectHost
        val cachedPort = mutable.value.connectPort
        val nextSession = mutable.value.sessionId + 1L

        // 未配对过的新设备：直接切入独立配对页，不空等 5 秒
        WirelessWindowTracker.clearLaunchObservation()
        WirelessPairingNotifier.resetSessionAlerts(nextSession)
        WirelessPairingNotifier.cancel(app)
        if (!shouldAttemptSilentReconnect(paired)) {
            mutable.update { cur ->
                cur.copy(
                    phase = WirelessAdbPhase.NEED_ENABLE_WIFI_ADB,
                    message = "请在设置中打开「无线调试」开关",
                    uidSummary = "",
                    dashrootAuthorized = false,
                    pairingHost = "",
                    pairingPort = -1,
                    connectHost = "",
                    connectPort = -1,
                    hasPairedBefore = false,
                    hasWriteSecureSettings = canWriteSecure,
                    pairingScreenOpen = true,
                    splitCoverDetected = false,
                    awaitingFreeformAutoOpen = false,
                    notificationPairingActive = false,
                    sessionId = nextSession,
                    pendingSettingsLaunchSessionId = if (autoSplitScreen) nextSession else 0L,
                    developerOptionsGuideVisible = false,
                )
            }
            stopDiscovery()
            startDualMdns(app)
            refreshInteractivePhase(app)
            return
        }

        // 已配对设备：先留在说明页静默重连，严格限制在 5 秒总预算内，成功则免进配对页
        val deadlineElapsed = SystemClock.elapsedRealtime() + SILENT_RECONNECT_TIMEOUT_MS
        mutable.update { cur ->
            cur.copy(
                phase = WirelessAdbPhase.CHECKING,
                message = "正在连接无线调试…",
                uidSummary = "",
                dashrootAuthorized = false,
                pairingHost = "",
                pairingPort = -1,
                connectHost = "",
                connectPort = -1,
                hasPairedBefore = true,
                hasWriteSecureSettings = canWriteSecure,
                pairingScreenOpen = false,
                splitCoverDetected = false,
                awaitingFreeformAutoOpen = false,
                notificationPairingActive = false,
                sessionId = nextSession,
                pendingSettingsLaunchSessionId = 0L,
                developerOptionsGuideVisible = false,
            )
        }
        stopDiscovery()
        startDualMdns(app)

        activeJob = scope.launch {
            var observer: ContentObserver? = null
            try {
                if (canWriteSecure) {
                    val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                        override fun onChange(selfChange: Boolean) {}
                    }
                    observer = obs
                    val uri = Settings.Global.getUriFor("adb_wifi_enabled")
                    runCatching { app.contentResolver.registerContentObserver(uri, false, obs) }
                    runCatching { Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 1) }
                }

                var triedCachedOnce = false
                while (true) {
                    if (mutable.value.sessionId != nextSession || mutable.value.ready) return@launch
                    val remaining = silentRemainingMs(deadlineElapsed, SystemClock.elapsedRealtime())
                    if (remaining <= 0L) break

                    val cur = mutable.value
                    val candidatePort = when {
                        cur.connectPort > 0 -> cur.connectPort
                        !triedCachedOnce && cachedPort > 0 -> {
                            triedCachedOnce = true
                            cachedPort
                        }
                        else -> -1
                    }
                    val candidateHost = when {
                        cur.connectPort > 0 -> cur.connectHost
                        else -> cachedHost
                    }

                    if (candidatePort > 0) {
                        val connected = trySilentConnectWithinBudget(
                            app = app,
                            mdnsHost = candidateHost,
                            port = candidatePort,
                            sessionId = nextSession,
                            deadlineElapsedMs = deadlineElapsed,
                        )
                        if (connected) return@launch
                    }

                    val afterRemaining = silentRemainingMs(deadlineElapsed, SystemClock.elapsedRealtime())
                    if (afterRemaining <= 0L) break
                    delay(minOf(150L, afterRemaining))
                }
            } finally {
                runCatching { activeProbeClient?.close() }
                activeProbeClient = null
                observer?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
            }

            // 5 秒预算耗尽仍未连上：原子确认仍属当前会话后再正常跳转独立配对页
            var switched = false
            mutable.update { cur ->
                if (cur.sessionId == nextSession && !cur.ready && !cur.pairingScreenOpen) {
                    switched = true
                    cur.copy(
                        pairingScreenOpen = true,
                        pendingSettingsLaunchSessionId = if (autoSplitScreen) nextSession else 0L,
                    )
                } else {
                    cur
                }
            }
            if (switched) {
                refreshInteractivePhase(app)
            }
        }
    }

    /** 主动退出独立键盘配对页（返回步骤说明页），清理 mDNS 监听、探测套接字与后台通知，不退出主构建流程。 */
    fun exitPairingScreen(context: Context? = null) {
        activeJob?.cancel()
        runCatching { activeProbeClient?.close() }
        activeProbeClient = null
        pairingInFlight.set(false)
        stopDiscovery()
        WirelessWindowTracker.clearLaunchObservation()
        context?.let { WirelessPairingNotifier.cancel(it) }
        mutable.update { cur ->
            val nextCancel = if (cur.pairingScreenOpen || cur.phase != WirelessAdbPhase.IDLE) cur.cancelSeq + 1L else cur.cancelSeq
            if (cur.ready) {
                cur.copy(
                    pairingScreenOpen = false,
                    pendingSettingsLaunchSessionId = 0L,
                    splitCoverDetected = false,
                    awaitingFreeformAutoOpen = false,
                    notificationPairingActive = false,
                    developerOptionsGuideVisible = false,
                )
            } else {
                cur.copy(
                    phase = WirelessAdbPhase.IDLE,
                    message = "",
                    pairingHost = "",
                    pairingPort = -1,
                    pairingScreenOpen = false,
                    pendingSettingsLaunchSessionId = 0L,
                    splitCoverDetected = false,
                    awaitingFreeformAutoOpen = false,
                    notificationPairingActive = false,
                    developerOptionsGuideVisible = false,
                    cancelSeq = nextCancel,
                )
            }
        }
    }

    /**
     * 打开系统「无线调试」页：
     * - 未检测到分屏覆盖且未指定强制普通跳转时，附带 `FLAG_ACTIVITY_LAUNCH_ADJACENT` 并启动窗口覆盖观察；
     * - 若已确认系统设置不支持分屏（`splitCoverDetected`）或已处于自由小窗（`inMultiWindow`），
     *   改为普通打开系统「无线调试」，避免反复触发 HyperOS「该应用不支持分屏」报错提示。
     */
    fun openWirelessSettingsSplit(context: Context, preferAdjacent: Boolean = true) {
        if (!isDeveloperOptionsEnabled(context)) {
            exitPairingScreen(context)
            showDeveloperOptionsGuide()
            return
        }
        val cur = mutable.value
        val useAdjacent = preferAdjacent && !cur.splitCoverDetected && !cur.inMultiWindow
        val hostActivity = context as? android.app.Activity
        if (useAdjacent) {
            WirelessWindowTracker.markAdjacentWirelessLaunch(hostActivity, cur.sessionId)
        }
        launchWirelessDebugging(context, adjacent = useAdjacent)
    }

    /** 配对已成功但建连暂未完成时，允许用户免重输 6 位码直接重试连接与授权。 */
    fun retryConnectOnly(context: Context) {
        val app = context.applicationContext
        val cur = mutable.value
        if (!cur.hasPairedBefore || cur.connectPort <= 0) return
        if (!pairingInFlight.compareAndSet(false, true)) return
        activeJob = scope.launch {
            try {
                mutable.update {
                    it.copy(
                        phase = WirelessAdbPhase.CONNECTING,
                        message = "正在重新建立本机无线调试连接…",
                    )
                }
                val (ok, errReason) = tryConnectAndBootstrap(
                    app = app,
                    mdnsHost = cur.connectHost.ifBlank { "127.0.0.1" },
                    port = cur.connectPort,
                    fromInteractivePairing = true,
                )
                if (!ok) {
                    mutable.update {
                        it.copy(
                            phase = WirelessAdbPhase.ERROR,
                            message = "连接通道仍未就绪：$errReason。请确认「启用无线调试」保持开启后重试。",
                        )
                    }
                }
            } finally {
                pairingInFlight.set(false)
            }
        }
    }

    /** 提交 6 位数字配对码（独立键盘页敲满 6 位或通知栏 RemoteInput 提交调用，并发安全）。 */
    fun submitPairingCode(context: Context, code: String, fromNotification: Boolean = false) {
        val clean = code.filter { it in '0'..'9' }
        if (clean.length != 6) return
        val app = context.applicationContext
        val snapshot = mutable.value
        if (snapshot.ready || snapshot.busySubmitting) return

        val host = snapshot.pairingHost.ifBlank { "127.0.0.1" }
        val port = snapshot.pairingPort
        if (port <= 0) {
            mutable.update {
                it.copy(
                    phase = WirelessAdbPhase.NEED_TAP_PAIR,
                    message = "暂未发现配对端口，请先在设置的「无线调试」中点「使用配对码配对设备」。",
                    notificationPairingActive = it.notificationPairingActive || fromNotification,
                )
            }
            WirelessPairingNotifier.sync(app, mutable.value)
            return
        }
        if (!pairingInFlight.compareAndSet(false, true)) return

        activeJob = scope.launch {
            try {
                mutable.update {
                    it.copy(
                        phase = WirelessAdbPhase.PAIRING,
                        message = "正在通过 TLS + SPAKE2 与本机配对…",
                        notificationPairingActive = it.notificationPairingActive || fromNotification,
                    )
                }
                WirelessPairingNotifier.sync(app, mutable.value)
                if (!AdbPairingClient.ensureLoaded()) {
                    throw IOException("内置 libadb.so 加载失败(${AdbPairingClient.loadError() ?: "unknown"})")
                }
                val ok = DashAdbPairingClient(host, port, clean, adbKey(app)).use { it.pair() }
                if (!ok) {
                    mutable.update {
                        it.copy(
                            phase = WirelessAdbPhase.ERROR,
                            message = "配对未完成，请核对当前显示的 6 位数字后重新输入。",
                        )
                    }
                    WirelessPairingNotifier.sync(app, mutable.value)
                    return@launch
                }
                Log.i(TAG, "Wireless ADB pairing succeeded on $host:$port")
                markPairedOnly(app)
                mutable.update {
                    it.copy(
                        phase = WirelessAdbPhase.CONNECTING,
                        message = "正在建立连接…",
                        hasPairedBefore = true,
                    )
                }
                WirelessPairingNotifier.sync(app, mutable.value)
                // 等待本机 _adb-tls-connect._tcp 就绪（<= 12 秒）
                val deadline = System.currentTimeMillis() + 12_000L
                while (System.currentTimeMillis() < deadline && mutable.value.connectPort <= 0) {
                    delay(150L)
                }
                val connectPort = mutable.value.connectPort
                val connectHost = mutable.value.connectHost.ifBlank { "127.0.0.1" }
                if (connectPort <= 0) {
                    mutable.update {
                        it.copy(
                            phase = WirelessAdbPhase.ERROR,
                            message = "配对已成功，但 12 秒内未发现无线调试端口，请保持「启用无线调试」开启后重试连接。",
                        )
                    }
                    WirelessPairingNotifier.sync(app, mutable.value)
                    return@launch
                }
                val (connected, errReason) = tryConnectAndBootstrap(
                    app = app,
                    mdnsHost = connectHost,
                    port = connectPort,
                    fromInteractivePairing = true,
                )
                if (!connected) {
                    Log.w(TAG, "Post-pairing connect/bootstrap failed: $errReason")
                    mutable.update {
                        it.copy(
                            phase = WirelessAdbPhase.ERROR,
                            message = "配对已通过，但建立通道失败：$errReason。可点重试连接，无需重新配对。",
                        )
                    }
                    WirelessPairingNotifier.sync(app, mutable.value)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidPairingCodeException) {
                Log.w(TAG, "Invalid pairing code", e)
                mutable.update {
                    it.copy(
                        phase = WirelessAdbPhase.ERROR,
                        message = e.message ?: "配对码不正确，请核对当前显示的 6 位数字后重新输入。",
                    )
                }
                WirelessPairingNotifier.sync(app, mutable.value)
            } catch (e: Throwable) {
                Log.w(TAG, "Pairing failed", e)
                mutable.update {
                    it.copy(
                        phase = WirelessAdbPhase.ERROR,
                        message = "配对失败：${e.message ?: e.javaClass.simpleName}，请核对 6 位数字后重试。",
                    )
                }
                WirelessPairingNotifier.sync(app, mutable.value)
            } finally {
                pairingInFlight.set(false)
            }
        }
    }

    /** 停止双路 mDNS 监听（离开步骤或已激活时可调用以省电，但保留已发现的连接端口）。 */
    fun stopDiscovery() {
        connectMdns?.stop()
        pairingMdns?.stop()
        connectMdns = null
        pairingMdns = null
    }

    /** 取消正在进行的无线 ADB 命令（例如用户在临时 Root 页点击停止）。 */
    fun cancelRunningCommand() {
        runCatching { activeExecClient?.close() }
        activeExecClient = null
    }

    /**
     * 通过已激活的本机无线 ADB（UID 2000 / `u:r:shell:s0`）流式执行单条 Shell 命令，
     * 供 `TempSessionWorker` 运行需要 `shell` 权限域的扩展原生后端（如 `98260` / `libtb322root.so`）。
     */
    data class WirelessExecResult(val exitCode: Int, val timedOut: Boolean)

    fun execStreamingCommand(
        context: Context,
        shellCommand: String,
        deadlineMs: Long,
        stopRequested: () -> Boolean,
        settled: () -> Boolean,
        onLine: (String) -> Unit,
    ): WirelessExecResult {
        val app = context.applicationContext
        val current = mutable.value
        val host = current.connectHost.ifBlank { "127.0.0.1" }
        val port = current.connectPort
        check(port > 0) { "无线调试通道未就绪，请返回上一步完成激活。" }

        val marker = "__DASHROOT_EXIT_CODE__="
        val wrapped = "( $shellCommand ) 2>&1; printf '\\n$marker%d\\n' \$?"

        val client = DashAdbClient(host, port, adbKey(app))
        activeExecClient = client
        var exitCode = -1
        var timedOut = false
        var settledEarly = false
        val lineBuf = StringBuilder()

        val worker = Thread {
            runCatching {
                client.connect(5000)
                client.shell(wrapped, readTimeoutMs = (deadlineMs + 5000L).toInt()) { chunk ->
                    val text = String(chunk, Charsets.UTF_8)
                    for (ch in text) {
                        if (ch == '\n') {
                            val line = lineBuf.toString().trimEnd('\r')
                            lineBuf.setLength(0)
                            if (line.startsWith(marker)) {
                                exitCode = line.removePrefix(marker).trim().toIntOrNull() ?: exitCode
                            } else if (line.isNotEmpty()) {
                                onLine(line)
                            }
                        } else {
                            lineBuf.append(ch)
                        }
                    }
                }
                if (lineBuf.isNotEmpty()) {
                    val last = lineBuf.toString().trimEnd('\r')
                    if (last.startsWith(marker)) {
                        exitCode = last.removePrefix(marker).trim().toIntOrNull() ?: exitCode
                    } else if (last.isNotEmpty()) {
                        onLine(last)
                    }
                }
            }.onFailure { err ->
                if (!stopRequested() && !timedOut && !settledEarly) {
                    onLine("[wireless-adb] 执行中断: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }.apply { isDaemon = true; start() }

        val deadline = System.currentTimeMillis() + deadlineMs
        while (worker.isAlive) {
            if (settled()) {
                settledEarly = true
                onLine("[worker] 会话脚本已给出终态，结束等待")
                break
            }
            if (stopRequested()) {
                runCatching { client.close() }
                worker.join(1500)
                activeExecClient = null
                return WirelessExecResult(TempSessionEvaluator.STOPPED_EXIT, timedOut = false)
            }
            if (System.currentTimeMillis() >= deadline) {
                timedOut = true
                break
            }
            Thread.sleep(200)
        }
        if (worker.isAlive) {
            if (settledEarly) {
                worker.join(2500)
            }
            runCatching { client.close() }
            worker.join(1500)
        }
        runCatching { client.close() }
        activeExecClient = null

        val normalized = sessionExitCode(
            stopRequested = stopRequested(),
            settledEarly = settledEarly,
            timedOut = timedOut,
            rawExit = exitCode,
        )
        return WirelessExecResult(normalized, timedOut = timedOut)
    }

    /** 通过当前无线 ADB 通道读取单条短命令输出（如读取 `/data/local/tmp/dashroot-sess.log`）。 */
    fun readSmallCommand(context: Context, command: String): String {
        val app = context.applicationContext
        val current = mutable.value
        val port = current.connectPort
        if (port <= 0) return ""
        return runCatching {
            DashAdbClient(current.connectHost.ifBlank { "127.0.0.1" }, port, adbKey(app)).use { client ->
                client.connect(3000)
                client.shell(command, readTimeoutMs = 5000)
            }
        }.getOrDefault("")
    }

    private fun startDualMdns(app: Context) {
        if (connectMdns == null) {
            connectMdns = LocalAdbMdns(app, LocalAdbMdns.TLS_CONNECT) { host, port ->
                mutable.update { it.copy(connectHost = host, connectPort = port) }
                val cur = mutable.value
                if (port > 0 && cur.hasPairedBefore && autoDirectTriedForPort != port &&
                    cur.pairingScreenOpen &&
                    (cur.phase == WirelessAdbPhase.NEED_ENABLE_WIFI_ADB || cur.phase == WirelessAdbPhase.NEED_TAP_PAIR) &&
                    pairingInFlight.compareAndSet(false, true)
                ) {
                    val expectedSession = cur.sessionId
                    autoDirectTriedForPort = port
                    scope.launch {
                        try {
                            if (mutable.value.sessionId == expectedSession && !mutable.value.ready) {
                                tryConnectAndBootstrap(app, host, port, fromInteractivePairing = true)
                            }
                        } finally {
                            pairingInFlight.set(false)
                        }
                    }
                } else if (cur.pairingScreenOpen && !cur.busySubmitting && !cur.ready) {
                    refreshInteractivePhase(app)
                }
            }.also { it.start() }
        }
        if (pairingMdns == null) {
            pairingMdns = LocalAdbMdns(app, LocalAdbMdns.TLS_PAIRING) { host, port ->
                mutable.update { cur ->
                    cur.copy(pairingHost = host, pairingPort = port)
                }
                val cur = mutable.value
                if (cur.pairingScreenOpen && !cur.busySubmitting && !cur.ready) {
                    refreshInteractivePhase(app)
                }
            }.also { it.start() }
        }
    }

    private fun refreshInteractivePhase(app: Context) {
        val s = mutable.value
        if (s.ready || s.busySubmitting) return
        when {
            s.pairingPort > 0 -> mutable.update {
                it.copy(
                    phase = WirelessAdbPhase.READY_FOR_CODE,
                    message = "已捕获配对窗口（端口 ${s.pairingPort}），输入 6 位数字即可自动配对。",
                )
            }
            s.connectPort > 0 -> mutable.update {
                it.copy(
                    phase = WirelessAdbPhase.NEED_TAP_PAIR,
                    message = "已检测到无线调试开启，请在设置中点击「使用配对码配对设备」。",
                )
            }
            else -> mutable.update {
                it.copy(
                    phase = WirelessAdbPhase.NEED_ENABLE_WIFI_ADB,
                    message = "请在设置中打开「无线调试」开关（若弹出网络信任框请勾选始终允许）。",
                )
            }
        }
        WirelessPairingNotifier.sync(app, mutable.value)
    }

    /** 在 5 秒静默总预算内执行单轮有界探测连接，校验 UID 2000 通过即就绪且绝不打开配对页。 */
    private suspend fun trySilentConnectWithinBudget(
        app: Context,
        mdnsHost: String,
        port: Int,
        sessionId: Long,
        deadlineElapsedMs: Long,
    ): Boolean {
        val hosts = buildList {
            add("127.0.0.1")
            if (mdnsHost.isNotBlank() && mdnsHost != "127.0.0.1") add(mdnsHost)
        }
        val key = adbKey(app)
        for (host in hosts) {
            if (mutable.value.sessionId != sessionId || mutable.value.ready) return false
            val remaining = silentRemainingMs(deadlineElapsedMs, SystemClock.elapsedRealtime())
            val probeTimeout = silentProbeTimeoutMs(remaining)
            if (probeTimeout < 200) return false
            val client = DashAdbClient(host, port, key)
            activeProbeClient = client
            try {
                client.use { c ->
                    c.connect(timeoutMs = probeTimeout, ioTimeoutMs = probeTimeout)
                    val idRemain = silentRemainingMs(deadlineElapsedMs, SystemClock.elapsedRealtime())
                    val idTimeout = silentProbeTimeoutMs(idRemain, capMs = 2000)
                    if (idTimeout < 150) return false
                    val idOut = c.shell("id", readTimeoutMs = idTimeout).trim()
                    val identity = formatUidSummary(idOut)
                    if (!isVerifiedShellIdentity(idOut)) return@use
                    if (mutable.value.sessionId != sessionId || mutable.value.pairingScreenOpen) return false
                    runCatching {
                        val grantRemain = silentRemainingMs(deadlineElapsedMs, SystemClock.elapsedRealtime())
                        val grantTimeout = silentProbeTimeoutMs(grantRemain.coerceAtLeast(1200L), capMs = 2200)
                        c.shell(
                            "pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS",
                            readTimeoutMs = grantTimeout,
                        )
                    }
                    delay(120L)
                    if (mutable.value.sessionId != sessionId || mutable.value.pairingScreenOpen) return false
                    markPairedAndGranted(app)
                    markReadyAfterBootstrap(app, host, port, identity)
                    stopDiscovery()
                    return true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.d(TAG, "Silent probe to $host:$port skipped: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                if (activeProbeClient === client) activeProbeClient = null
            }
        }
        return false
    }

    /**
     * 建立本机 TLS ADB 连接（最多 5 次递增重试，优先 127.0.0.1 兜底 mDNS host），
     * 校验 `uid=2000` 后自动为 DashRoot 本体授予权限并撤掉独立键盘配对页。
     */
    private suspend fun tryConnectAndBootstrap(
        app: Context,
        mdnsHost: String,
        port: Int,
        fromInteractivePairing: Boolean,
    ): Pair<Boolean, String> {
        val hosts = buildList {
            add("127.0.0.1")
            if (mdnsHost.isNotBlank() && mdnsHost != "127.0.0.1") add(mdnsHost)
        }
        val backoffs = longArrayOf(0L, 350L, 700L, 1100L, 1600L)
        var lastErr = "连接超时"

        for (attempt in backoffs.indices) {
            if (backoffs[attempt] > 0L) delay(backoffs[attempt])
            for (host in hosts) {
                try {
                    val key = adbKey(app)
                    DashAdbClient(host, port, key).use { client ->
                        client.connect(4500)
                        val idOut = client.shell("id", readTimeoutMs = 4500).trim()
                        val identity = formatUidSummary(idOut)
                        if (!isVerifiedShellIdentity(idOut)) {
                            val detail = identity.ifEmpty { "无法识别 UID" }
                            lastErr = "身份校验未通过（$detail）"
                            return@use
                        }
                        // 确确实实连上并验过 UID 2000：立刻为 DashRoot 本体自动授权
                        mutable.update {
                            it.copy(
                                phase = WirelessAdbPhase.AUTHORIZING,
                                message = "已验证 $identity，正在为 DashRoot 授权…",
                            )
                        }
                        WirelessPairingNotifier.sync(app, mutable.value)
                        runCatching {
                            client.shell(
                                "pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS",
                                readTimeoutMs = 4500,
                            )
                        }
                        delay(250L)
                        markPairedAndGranted(app)
                        markReadyAfterBootstrap(app, host, port, identity)
                        stopDiscovery()
                        // 不再依据 inMultiWindow 强杀整个系统设置应用（小窗模式下会误杀背景设置页）。
                        return true to ""
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    lastErr = t.message ?: t.javaClass.simpleName
                    Log.w(TAG, "Connect attempt ${attempt + 1} to $host:$port failed: $lastErr")
                }
            }
        }
        return false to lastErr
    }

    private fun markReadyAfterBootstrap(app: Context, host: String, port: Int, identity: String) {
        val granted = hasWriteSecureSettings(app)
        WirelessWindowTracker.clearLaunchObservation()
        mutable.update {
            it.copy(
                phase = WirelessAdbPhase.READY,
                connectHost = host,
                connectPort = port,
                hasPairedBefore = true,
                hasWriteSecureSettings = granted,
                dashrootAuthorized = true,
                pairingScreenOpen = false, // 确认配对与授权全部成功，立刻撤掉键盘页还原原步骤页
                pendingSettingsLaunchSessionId = 0L,
                splitCoverDetected = false,
                awaitingFreeformAutoOpen = false,
                developerOptionsGuideVisible = false,
                uidSummary = identity,
                message = if (granted) {
                    "内置 Shizuku 通道已激活（$identity），已自动为 DashRoot 本体授予执行与静默恢复权限，可点击「下一步」获取临时 Root。"
                } else {
                    "内置 Shizuku 通道已激活（$identity），已自动为 DashRoot 本体授予通道权限，可点击「下一步」获取临时 Root。"
                },
            )
        }
        WirelessPairingNotifier.sync(app, mutable.value)
        JournalQueue.enqueue(app) {
            it.append("内置 Shizuku 已激活并自动授权 DashRoot 本体 ($host:$port, writeSecure=$granted)", "SHIZUKU_OK")
        }
    }
}
