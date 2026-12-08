package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
  val ciphertextBase64: String,
  val ivBase64: String,
  val checksumSha256: String,
)

/**
 * End-to-end encryption manager using hardware-backed Android Keystore AES-256-GCM
 * for local offline vault storage and PBKDF2-derived AES-256-GCM keys for
 * zero-knowledge cross-device cloud backup.
 */
class E2eeCryptoManager {

  private var syncSecretKey: SecretKey? = null

  fun configureSyncPassphrase(passphrase: String, saltBase64: String) {
    if (passphrase.isBlank()) {
      syncSecretKey = null
      return
    }
    val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
    val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
    val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
    val secret = factory.generateSecret(spec)
    syncSecretKey = SecretKeySpec(secret.encoded, "AES")
  }

  fun hasSyncPassphraseConfigured(): Boolean = syncSecretKey != null

  fun generateSaltBase64(): String {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.NO_WRAP)
  }

  fun encrypt(plaintext: String, forCloudBackup: Boolean = false): EncryptedPayload {
    val key = if (forCloudBackup && syncSecretKey != null) {
      syncSecretKey!!
    } else {
      getOrCreateKeystoreKey()
    }
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val cipherBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    return EncryptedPayload(
      ciphertextBase64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP),
      ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP),
      checksumSha256 = sha256Hex(plaintext),
    )
  }

  fun decrypt(
    ciphertextBase64: String,
    ivBase64: String,
    fromCloudBackup: Boolean = false,
  ): Result<String> {
    return runCatching {
      val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
      val cipherBytes = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
      val keysToTry = buildList {
        if (fromCloudBackup && syncSecretKey != null) {
          add(syncSecretKey!!)
          add(getOrCreateKeystoreKey())
        } else {
          add(getOrCreateKeystoreKey())
          syncSecretKey?.let { add(it) }
        }
      }
      var lastError: Exception? = null
      for (key in keysToTry) {
        try {
          val cipher = Cipher.getInstance(TRANSFORMATION)
          cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
          val plainBytes = cipher.doFinal(cipherBytes)
          return@runCatching String(plainBytes, Charsets.UTF_8)
        } catch (e: Exception) {
          lastError = e
        }
      }
      throw lastError ?: IllegalStateException("Decryption failed: matching E2EE key unavailable")
    }
  }

  fun getDeviceVaultFingerprint(): String {
    return try {
      val key = getOrCreateKeystoreKey()
      val digest = MessageDigest.getInstance("SHA-256")
        .digest((key.algorithm + ":" + KEY_ALIAS).toByteArray(Charsets.UTF_8))
      digest.take(8).joinToString(":") { "%02X".format(it) }
    } catch (_: Exception) {
      "AES-256-GCM"
    }
  }

  fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }

  private fun getOrCreateKeystoreKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  private companion object {
    const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "studyvault_e2ee_master_v1"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val GCM_TAG_BITS = 128
    const val PBKDF2_ITERATIONS = 100_000
  }
}
