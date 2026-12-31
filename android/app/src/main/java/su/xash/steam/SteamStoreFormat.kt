package su.xash.steam

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Arrays

/**
 * Pure JVM serialization and validation for the encrypted Steam store.
 * No Android classes here, so host unit tests exercise this code directly.
 */
object SteamStoreFormat {
	const val VERSION = 1

	const val WRAP_KEYSTORE = 0
	const val WRAP_OAEP_SHA256 = 1
	const val WRAP_PKCS1 = 2

	const val IV_LENGTH = 12
	const val TAG_LENGTH_BITS = 128

	const val MAX_TOKEN_BYTES = 8192
	const val MAX_ACCOUNT_NAME_BYTES = 256
	const val MAX_GUARD_DATA_BYTES = 8192
	const val MAX_PAYLOAD_BYTES = 32768
	const val MAX_CIPHERTEXT_BYTES = 32768
	const val MAX_WRAPPED_KEY_BYTES = 1024
	const val MAX_BLOB_BYTES = 96 * 1024

	private const val PAYLOAD_MAGIC = 0x5353544D // "SSTM"
	private const val BLOB_MAGIC = 0x5353424C // "SSBL"

	data class Payload(
		val refreshToken: String,
		val accountName: String,
		val steamId: Long,
		val guardData: String
	) {
		override fun toString(): String =
			"Payload{hasRefreshToken=${refreshToken.isNotEmpty()}, accountName=<redacted>, steamId=$steamId, hasGuardData=${guardData.isNotEmpty()}}"
	}

	class Blob(
		val version: Int,
		val wrapAlgorithm: Int,
		val iv: ByteArray,
		val wrappedKey: ByteArray,
		val ciphertext: ByteArray
	) {
		override fun equals(other: Any?): Boolean {
			if (this === other) return true
			if (other !is Blob) return false
			return version == other.version &&
				wrapAlgorithm == other.wrapAlgorithm &&
				iv.contentEquals(other.iv) &&
				wrappedKey.contentEquals(other.wrappedKey) &&
				ciphertext.contentEquals(other.ciphertext)
		}

		override fun hashCode(): Int {
			var result = version
			result = 31 * result + wrapAlgorithm
			result = 31 * result + Arrays.hashCode(iv)
			result = 31 * result + Arrays.hashCode(wrappedKey)
			result = 31 * result + Arrays.hashCode(ciphertext)
			return result
		}

		override fun toString(): String =
			"Blob{version=$version, wrapAlgorithm=$wrapAlgorithm, ivLength=${iv.size}, wrappedKeyLength=${wrappedKey.size}, ciphertextLength=${ciphertext.size}}"
	}

	fun encodePayload(payload: Payload): ByteArray {
		val token = payload.refreshToken.toByteArray(StandardCharsets.UTF_8)
		val account = payload.accountName.toByteArray(StandardCharsets.UTF_8)
		val guard = payload.guardData.toByteArray(StandardCharsets.UTF_8)
		require(token.isNotEmpty()) { "refreshToken is empty" }
		require(token.size <= MAX_TOKEN_BYTES) { "refreshToken is too long" }
		require(account.isNotEmpty()) { "accountName is empty" }
		require(account.size <= MAX_ACCOUNT_NAME_BYTES) { "accountName is too long" }
		require(guard.size <= MAX_GUARD_DATA_BYTES) { "guardData is too long" }
		require(payload.steamId > 0) { "steamId must be positive" }

		val out = ByteArrayOutputStream()
		DataOutputStream(out).use { data ->
			data.writeInt(PAYLOAD_MAGIC)
			data.writeInt(VERSION)
			data.writeLong(payload.steamId)
			writeBytes(data, token)
			writeBytes(data, account)
			writeBytes(data, guard)
		}
		val bytes = out.toByteArray()
		require(bytes.size <= MAX_PAYLOAD_BYTES) { "payload is too large" }
		return bytes
	}

	fun decodePayload(bytes: ByteArray): Payload {
		require(bytes.isNotEmpty() && bytes.size <= MAX_PAYLOAD_BYTES) { "invalid payload size" }
		try {
			DataInputStream(ByteArrayInputStream(bytes)).use { data ->
				require(data.readInt() == PAYLOAD_MAGIC) { "invalid payload magic" }
				require(data.readInt() == VERSION) { "unsupported payload version" }
				val steamId = data.readLong()
				val token = String(readBytes(data, MAX_TOKEN_BYTES), StandardCharsets.UTF_8)
				val account = String(readBytes(data, MAX_ACCOUNT_NAME_BYTES), StandardCharsets.UTF_8)
				val guard = String(readBytes(data, MAX_GUARD_DATA_BYTES), StandardCharsets.UTF_8)
				require(data.available() == 0) { "trailing payload bytes" }
				require(token.isNotEmpty()) { "refreshToken is empty" }
				require(account.isNotEmpty()) { "accountName is empty" }
				require(steamId > 0) { "steamId must be positive" }
				return Payload(token, account, steamId, guard)
			}
		} catch (e: EOFException) {
			throw IllegalArgumentException("truncated payload", e)
		} catch (e: IOException) {
			throw IllegalArgumentException("corrupt payload", e)
		}
	}

	fun validateBlob(blob: Blob) {
		require(blob.version == VERSION) { "unsupported store version" }
		require(blob.iv.size == IV_LENGTH) { "invalid IV length" }
		require(blob.ciphertext.isNotEmpty()) { "empty ciphertext" }
		require(blob.ciphertext.size <= MAX_CIPHERTEXT_BYTES) { "ciphertext is too large" }
		when (blob.wrapAlgorithm) {
			WRAP_KEYSTORE -> require(blob.wrappedKey.isEmpty()) {
				"keystore blob must not carry wrappedKey"
			}
			WRAP_OAEP_SHA256, WRAP_PKCS1 -> {
				require(blob.wrappedKey.isNotEmpty()) { "empty wrappedKey" }
				require(blob.wrappedKey.size <= MAX_WRAPPED_KEY_BYTES) { "wrappedKey is too large" }
			}
			else -> throw IllegalArgumentException("unknown wrap algorithm")
		}
	}

	fun encodeBlob(blob: Blob): ByteArray {
		validateBlob(blob)
		val out = ByteArrayOutputStream()
		DataOutputStream(out).use { data ->
			data.writeInt(BLOB_MAGIC)
			data.writeInt(blob.version)
			data.writeInt(blob.wrapAlgorithm)
			writeBytes(data, blob.iv)
			writeBytes(data, blob.wrappedKey)
			writeBytes(data, blob.ciphertext)
		}
		val bytes = out.toByteArray()
		require(bytes.size <= MAX_BLOB_BYTES) { "blob is too large" }
		return bytes
	}

	fun decodeBlob(bytes: ByteArray): Blob {
		require(bytes.isNotEmpty() && bytes.size <= MAX_BLOB_BYTES) { "invalid blob size" }
		try {
			DataInputStream(ByteArrayInputStream(bytes)).use { data ->
				require(data.readInt() == BLOB_MAGIC) { "invalid blob magic" }
				val version = data.readInt()
				val wrap = data.readInt()
				val iv = readBytes(data, IV_LENGTH)
				val wrappedKey = readBytes(data, MAX_WRAPPED_KEY_BYTES)
				val ciphertext = readBytes(data, MAX_CIPHERTEXT_BYTES)
				require(data.available() == 0) { "trailing blob bytes" }
				val blob = Blob(version, wrap, iv, wrappedKey, ciphertext)
				validateBlob(blob)
				return blob
			}
		} catch (e: EOFException) {
			throw IllegalArgumentException("truncated blob", e)
		} catch (e: IOException) {
			throw IllegalArgumentException("corrupt blob", e)
		}
	}

	private fun writeBytes(data: DataOutputStream, bytes: ByteArray) {
		data.writeInt(bytes.size)
		data.write(bytes)
	}

	private fun readBytes(data: DataInputStream, maxLength: Int): ByteArray {
		val length = data.readInt()
		require(length in 0..maxLength) { "invalid field length" }
		val bytes = ByteArray(length)
		data.readFully(bytes)
		return bytes
	}
}
