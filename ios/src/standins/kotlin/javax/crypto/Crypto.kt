@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package javax.crypto

import app.absentmotion.ios.copied
import java.security.GeneralSecurityException
import javax.crypto.spec.SecretKeySpec
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.Foundation.dataWithBytes

@kotlin.native.ObjCName("JavaKey") interface Key {
    val algorithm: String
    val encoded: ByteArray
}

interface SecretKey : Key

open class AEADBadTagException(message: String? = null) : GeneralSecurityException(message)
open class BadPaddingException(message: String? = null) : GeneralSecurityException(message)

class Mac private constructor(val algorithm: String) {
    private var key: ByteArray? = null
    private val data = java.io.ByteArrayOutputStream()

    fun init(key: Key) {
        this.key = key.encoded.copyOf()
        data.reset()
    }

    fun update(input: ByteArray) {
        if (key == null) throw IllegalStateException("MAC not initialized")
        data.write(input)
    }

    fun update(input: ByteArray, offset: Int, len: Int) {
        if (key == null) throw IllegalStateException("MAC not initialized")
        data.write(input, offset, len)
    }

    fun doFinal(input: ByteArray): ByteArray {
        update(input)
        return doFinal()
    }

    fun doFinal(): ByteArray {
        val secret = key ?: throw IllegalStateException("MAC not initialized")
        val message = data.toByteArray()
        data.reset()
        val out = ByteArray(32)
        val k = if (secret.isEmpty()) ByteArray(1) else secret
        val m = if (message.isEmpty()) ByteArray(1) else message
        k.usePinned { kp -> m.usePinned { mp -> out.usePinned { op ->
            CCHmac(kCCHmacAlgSHA256, kp.addressOf(0), secret.size.convert(), mp.addressOf(0), message.size.convert(), op.addressOf(0))
        } } }
        return out
    }

    companion object {
        fun getInstance(algorithm: String): Mac = if (algorithm == "HmacSHA256") Mac(algorithm) else throw java.security.NoSuchAlgorithmException(algorithm)
    }
}

class Cipher private constructor(val algorithm: String) {
    private var mode = 0
    private var key: ByteArray? = null
    private var nonce = ByteArray(0)
    private val extra = java.io.ByteArrayOutputStream()

    fun init(mode: Int, key: Key, spec: Any?) {
        val gcm = spec as? javax.crypto.spec.GCMParameterSpec ?: throw GeneralSecurityException("$algorithm needs a nonce")
        if (gcm.tLen != 128 || gcm.iv.size != 12 || key.encoded.size !in setOf(16, 24, 32)) throw GeneralSecurityException("unsupported key or nonce size")
        this.mode = mode
        this.key = key.encoded
        nonce = gcm.iv.copyOf()
        extra.reset()
    }

    fun updateAAD(aad: ByteArray) = extra.write(aad)

    fun doFinal(input: ByteArray, offset: Int, length: Int): ByteArray {
        val secret = key ?: throw IllegalStateException("Cipher not initialized")
        key = null
        val native = app.absentmotion.ios.IosHost.native ?: throw GeneralSecurityException("no encryption available")
        val body = if (offset == 0 && length == input.size) input else input.copyOfRange(offset, offset + length)
        val made = kotlinx.cinterop.autoreleasepool { native.aesGcm(mode == ENCRYPT_MODE, secret.data(), nonce.data(), extra.toByteArray().data(), body.data())?.let { it.bytes?.copied(it.length.toInt()) ?: ByteArray(0) } }
        return made ?: throw AEADBadTagException("Tag mismatch")
    }

    fun doFinal(input: ByteArray): ByteArray = doFinal(input, 0, input.size)

    companion object {
        const val ENCRYPT_MODE = 1
        const val DECRYPT_MODE = 2
        fun getInstance(algorithm: String): Cipher = if (algorithm == "AES/GCM/NoPadding") Cipher(algorithm) else throw java.security.NoSuchAlgorithmException(algorithm)

        private fun ByteArray.data(): platform.Foundation.NSData =
            if (isEmpty()) platform.Foundation.NSData() else usePinned { platform.Foundation.NSData.dataWithBytes(it.addressOf(0), size.convert()) }
    }
}
