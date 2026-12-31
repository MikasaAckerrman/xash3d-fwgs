package su.xash.steam

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure JCA AES-GCM helper for the API 21-22 store path. The API 23+ Keystore path must NOT use
 * this class: it must call cipher.init(ENCRYPT_MODE, key) without an explicit IV so Keystore
 * generates the randomized IV itself.
 */
object AesGcmBox {
	data class Encrypted(val iv: ByteArray, val ciphertext: ByteArray) {
		override fun equals(other: Any?): Boolean {
			if (this === other) return true
			if (other !is Encrypted) return false
			return iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
		}

		override fun hashCode(): Int {
			var result = iv.contentHashCode()
			result = 31 * result + ciphertext.contentHashCode()
			return result
		}

		override fun toString(): String =
			"Encrypted{ivLength=${iv.size}, ciphertextLength=${ciphertext.size}}"
	}

	fun encrypt(key: SecretKey, plaintext: ByteArray, random: SecureRandom = SecureRandom()): Encrypted {
		val iv = ByteArray(SteamStoreFormat.IV_LENGTH)
		random.nextBytes(iv)
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		cipher.init(
			Cipher.ENCRYPT_MODE,
			key,
			GCMParameterSpec(SteamStoreFormat.TAG_LENGTH_BITS, iv)
		)
		return Encrypted(iv, cipher.doFinal(plaintext))
	}

	fun decrypt(key: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray {
		require(iv.size == SteamStoreFormat.IV_LENGTH) { "invalid IV length" }
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		cipher.init(
			Cipher.DECRYPT_MODE,
			key,
			GCMParameterSpec(SteamStoreFormat.TAG_LENGTH_BITS, iv)
		)
		return cipher.doFinal(ciphertext)
	}
}
