package app.yosei.pad.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM cryptographic helpers for Mac Yosei's native `unlock/1` (`yosei.unlock.v1`) protocol.
 *
 * Kept free of Android framework dependencies so JVM unit tests can verify byte-for-byte
 * transcript layout, X9.63 public-key serialization, and ECDSA DER signatures.
 */
object MacUnlockCrypto {
    private val DOMAIN_BYTES = "yosei.unlock.v1".toByteArray(Charsets.US_ASCII)
    private val PURPOSE_BYTES = "unlock".toByteArray(Charsets.US_ASCII)

    /**
     * Builds the exact signing transcript verified by Mac Yosei v0.9.29 (`FaceUnlockHost`):
     *   "yosei.unlock.v1" (15 bytes, raw)
     *   || uint32_BE(6) || "unlock"
     *   || uint32_BE(macKey.size) || macKey
     *   || uint32_BE(viewerKey.size) || viewerKey
     *   || uint32_BE(handshakeHash.size) || handshakeHash
     *   || uint32_BE(nonce.size) || nonce
     *   || uint32_BE(version.coerceAtLeast(0))
     */
    fun buildUnlockTranscript(
        macKey: ByteArray,
        viewerKey: ByteArray,
        handshakeHash: ByteArray,
        nonce: ByteArray,
        version: Int
    ): ByteArray {
        val out = ByteArrayOutputStream(15 + 5 * 4 + 6 + macKey.size + viewerKey.size + handshakeHash.size + nonce.size + 4)
        out.write(DOMAIN_BYTES)
        writeLengthPrefixed(out, PURPOSE_BYTES)
        writeLengthPrefixed(out, macKey)
        writeLengthPrefixed(out, viewerKey)
        writeLengthPrefixed(out, handshakeHash)
        writeLengthPrefixed(out, nonce)
        writeUint32BE(out, version.coerceAtLeast(0))
        return out.toByteArray()
    }

    /**
     * Encodes a NIST P-256 [ECPublicKey] into Apple CryptoKit's 65-byte uncompressed
     * X9.63 representation: `0x04 || X (32B big-endian) || Y (32B big-endian)`.
     */
    fun encodeP256PublicKeyX963(publicKey: ECPublicKey): ByteArray {
        val x = bigIntToFixed32(publicKey.w.affineX)
        val y = bigIntToFixed32(publicKey.w.affineY)
        val out = ByteArray(65)
        out[0] = 0x04
        System.arraycopy(x, 0, out, 1, 32)
        System.arraycopy(y, 0, out, 33, 32)
        return out
    }

    /** Signs [transcript] with ECDSA-SHA256 producing ASN.1 DER bytes (CryptoKit `derRepresentation`). */
    fun signTranscriptDer(privateKey: PrivateKey, transcript: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(privateKey)
        sig.update(transcript)
        return sig.sign()
    }

    /** Stable short hex digest used to build safe Android Keystore aliases per Mac static key. */
    fun keyAliasSuffix(macKeyBase64: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(macKeyBase64.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    internal fun bigIntToFixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        when {
            raw.size == 32 -> System.arraycopy(raw, 0, out, 0, 32)
            raw.size > 32 -> {
                // BigInteger adds a leading 0x00 sign byte when MSB is set
                val offset = raw.size - 32
                System.arraycopy(raw, offset, out, 0, 32)
            }
            else -> {
                val offset = 32 - raw.size
                System.arraycopy(raw, 0, out, offset, raw.size)
            }
        }
        return out
    }

    private fun writeLengthPrefixed(out: ByteArrayOutputStream, bytes: ByteArray) {
        writeUint32BE(out, bytes.size)
        out.write(bytes)
    }

    private fun writeUint32BE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}

/**
 * Hardware-backed Android Keystore manager for Mac Yosei's `unlock/1` protocol.
 *
 * Security design:
 * - Never persists plaintext Mac passwords on Android (Mac seals the password into macOS Keychain).
 * - Each paired Mac gets an isolated ECDSA P-256 signing keypair inside `AndroidKeyStore`.
 * - Mac's rotating split-key `(key, version)` is encrypted with an `AndroidKeyStore` AES-256-GCM
 *   wrapping key before touching `SharedPreferences`.
 */
class MacUnlockStore(context: Context) {

    data class StoredUnlockToken(
        val keyBytes: ByteArray,
        val version: Int
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Ensures an Android Keystore P-256 signing keypair exists for [macKeyBase64] and returns
     * its 65-byte X9.63 uncompressed public key.
     * Call on `Dispatchers.IO`.
     */
    @Synchronized
    fun getOrCreateSigningPublicKeyX963(macKeyBase64: String, regenerate: Boolean = false): ByteArray {
        val alias = signingAlias(macKeyBase64)
        val ks = loadKeyStore()
        if (regenerate && ks.containsAlias(alias)) {
            try {
                ks.deleteEntry(alias)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to delete old signing alias $alias", e)
            }
        }
        if (!ks.containsAlias(alias)) {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
            kpg.initialize(spec)
            kpg.generateKeyPair()
        }
        val cert = ks.getCertificate(alias)
            ?: throw IllegalStateException("Missing AndroidKeyStore certificate for $alias")
        val pub = cert.publicKey as? ECPublicKey
            ?: throw IllegalStateException("Key $alias is not an ECPublicKey")
        return MacUnlockCrypto.encodeP256PublicKeyX963(pub)
    }

    /** Returns true if we have both a Keystore signing key and a sealed unlock token for this Mac. */
    @Synchronized
    fun hasUnlockCredential(macKeyBase64: String): Boolean {
        if (macKeyBase64.isBlank()) return false
        val suffix = MacUnlockCrypto.keyAliasSuffix(macKeyBase64)
        val hasToken = prefs.contains(tokenCtKey(suffix)) && prefs.contains(tokenIvKey(suffix))
        if (!hasToken) return false
        return try {
            loadKeyStore().containsAlias(signingAlias(macKeyBase64))
        } catch (_: Exception) {
            false
        }
    }

    /** Encrypts and persists Mac's rotating `(key, version)` split-key using Android Keystore AES-256-GCM. */
    @Synchronized
    fun saveUnlockToken(macKeyBase64: String, keyBytes: ByteArray, version: Int) {
        if (macKeyBase64.isBlank() || keyBytes.isEmpty()) return
        val suffix = MacUnlockCrypto.keyAliasSuffix(macKeyBase64)
        val wrapKey = getOrCreateWrapKey()
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey)
        val ct = cipher.doFinal(keyBytes)
        val iv = cipher.iv
        prefs.edit()
            .putString(tokenCtKey(suffix), Base64.encodeToString(ct, Base64.NO_WRAP))
            .putString(tokenIvKey(suffix), Base64.encodeToString(iv, Base64.NO_WRAP))
            .putInt(tokenVerKey(suffix), version)
            .apply()
    }

    /** Decrypts the stored `(key, version)` split-key for [macKeyBase64], or null if missing/corrupt. */
    @Synchronized
    fun loadUnlockToken(macKeyBase64: String): StoredUnlockToken? {
        if (macKeyBase64.isBlank()) return null
        val suffix = MacUnlockCrypto.keyAliasSuffix(macKeyBase64)
        val ctB64 = prefs.getString(tokenCtKey(suffix), null) ?: return null
        val ivB64 = prefs.getString(tokenIvKey(suffix), null) ?: return null
        val version = prefs.getInt(tokenVerKey(suffix), 0)
        if (version <= 0) return null
        return try {
            val wrapKey = getOrCreateWrapKey()
            val ct = Base64.decode(ctB64, Base64.DEFAULT)
            val iv = Base64.decode(ivB64, Base64.DEFAULT)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct)
            StoredUnlockToken(keyBytes = plain, version = version)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unseal unlock token for $suffix", e)
            null
        }
    }

    /** Signs the exact `yosei.unlock.v1` transcript using the Mac's AndroidKeyStore P-256 private key. */
    @Synchronized
    fun signUnlockChallenge(
        macKeyBase64: String,
        macKey: ByteArray,
        viewerKey: ByteArray,
        handshakeHash: ByteArray,
        nonce: ByteArray,
        version: Int
    ): ByteArray? {
        return try {
            val ks = loadKeyStore()
            val entry = ks.getEntry(signingAlias(macKeyBase64), null) as? KeyStore.PrivateKeyEntry
                ?: return null
            val transcript = MacUnlockCrypto.buildUnlockTranscript(
                macKey = macKey,
                viewerKey = viewerKey,
                handshakeHash = handshakeHash,
                nonce = nonce,
                version = version
            )
            MacUnlockCrypto.signTranscriptDer(entry.privateKey, transcript)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to sign unlock challenge", e)
            null
        }
    }

    /** Deletes both the Keystore signing key and wrapped split-key token for [macKeyBase64]. */
    @Synchronized
    fun clearUnlockCredential(macKeyBase64: String) {
        if (macKeyBase64.isBlank()) return
        val suffix = MacUnlockCrypto.keyAliasSuffix(macKeyBase64)
        prefs.edit()
            .remove(tokenCtKey(suffix))
            .remove(tokenIvKey(suffix))
            .remove(tokenVerKey(suffix))
            .apply()
        try {
            val ks = loadKeyStore()
            val alias = signingAlias(macKeyBase64)
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to delete keystore alias for $suffix", e)
        }
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getOrCreateWrapKey(): SecretKey {
        val ks = loadKeyStore()
        (ks.getKey(WRAP_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            WRAP_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    private fun signingAlias(macKeyBase64: String): String =
        "yosei_unlock_sign_${MacUnlockCrypto.keyAliasSuffix(macKeyBase64)}"

    private fun tokenCtKey(suffix: String): String = "tok_ct_$suffix"
    private fun tokenIvKey(suffix: String): String = "tok_iv_$suffix"
    private fun tokenVerKey(suffix: String): String = "tok_ver_$suffix"

    companion object {
        private const val TAG = "MacUnlockStore"
        private const val PREFS_NAME = "yosei_pad_unlock"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val WRAP_KEY_ALIAS = "yosei_unlock_wrap_v1"
        private const val AES_GCM = "AES/GCM/NoPadding"
    }
}
