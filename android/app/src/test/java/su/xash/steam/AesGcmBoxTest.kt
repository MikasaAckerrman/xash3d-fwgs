package su.xash.steam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class AesGcmBoxTest {
	private fun newKey(): SecretKey =
		KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

	@Test
	fun roundTripUsesRandom12ByteIv() {
		val key = newKey()
		val plaintext = "sample secret payload".toByteArray(Charsets.UTF_8)
		val encrypted = AesGcmBox.encrypt(key, plaintext)
		assertEquals(12, encrypted.iv.size)
		assertFalse(encrypted.ciphertext.contentEquals(plaintext))
		assertArrayEquals(plaintext, AesGcmBox.decrypt(key, encrypted.iv, encrypted.ciphertext))
	}

	@Test
	fun everyEncryptionUsesFreshIvAndCiphertext() {
		val key = newKey()
		val plaintext = "same plaintext".toByteArray(Charsets.UTF_8)
		val first = AesGcmBox.encrypt(key, plaintext)
		val second = AesGcmBox.encrypt(key, plaintext)
		assertFalse(first.iv.contentEquals(second.iv))
		assertFalse(first.ciphertext.contentEquals(second.ciphertext))
		assertArrayEquals(plaintext, AesGcmBox.decrypt(key, first.iv, first.ciphertext))
		assertArrayEquals(plaintext, AesGcmBox.decrypt(key, second.iv, second.ciphertext))
	}

	@Test
	fun wrongKeyFails() {
		val plaintext = "sample secret payload".toByteArray(Charsets.UTF_8)
		val encrypted = AesGcmBox.encrypt(newKey(), plaintext)
		try {
			AesGcmBox.decrypt(newKey(), encrypted.iv, encrypted.ciphertext)
			throw AssertionError("expected decryption failure")
		} catch (e: GeneralSecurityException) {
			// expected AEADBadTagException/BadPaddingException
		}
	}

	@Test
	fun tamperedCiphertextOrTagFails() {
		val key = newKey()
		val plaintext = "sample secret payload".toByteArray(Charsets.UTF_8)
		val encrypted = AesGcmBox.encrypt(key, plaintext)
		val tampered = encrypted.ciphertext.copyOf()
		tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()
		try {
			AesGcmBox.decrypt(key, encrypted.iv, tampered)
			throw AssertionError("expected tag failure")
		} catch (e: AEADBadTagException) {
			// expected
		}
	}

	@Test
	fun invalidIvLengthIsRejected() {
		val key = newKey()
		try {
			AesGcmBox.decrypt(key, ByteArray(11), ByteArray(16))
			throw AssertionError("expected IllegalArgumentException")
		} catch (e: IllegalArgumentException) {
			// expected
		}
	}
}
