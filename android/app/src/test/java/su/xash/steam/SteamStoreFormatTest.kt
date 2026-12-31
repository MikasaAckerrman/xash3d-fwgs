package su.xash.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamStoreFormatTest {
	private val sample = SteamStoreFormat.Payload(
		refreshToken = "refresh-token-sample",
		accountName = "account_sample",
		steamId = 76561198000000000L,
		guardData = "guard-sample"
	)

	@Test
	fun payloadRoundTrip() {
		val encoded = SteamStoreFormat.encodePayload(sample)
		assertEquals(sample, SteamStoreFormat.decodePayload(encoded))
	}

	@Test
	fun payloadAllowsEmptyGuardData() {
		val payload = sample.copy(guardData = "")
		val decoded = SteamStoreFormat.decodePayload(SteamStoreFormat.encodePayload(payload))
		assertEquals(payload, decoded)
	}

	@Test
	fun payloadRejectsInvalidFields() {
		assertThrowsIllegalArgument {
			SteamStoreFormat.encodePayload(sample.copy(refreshToken = ""))
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.encodePayload(sample.copy(accountName = ""))
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.encodePayload(sample.copy(steamId = 0))
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.encodePayload(
				sample.copy(refreshToken = "a".repeat(SteamStoreFormat.MAX_TOKEN_BYTES + 1))
			)
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.encodePayload(
				sample.copy(accountName = "a".repeat(SteamStoreFormat.MAX_ACCOUNT_NAME_BYTES + 1))
			)
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.encodePayload(
				sample.copy(guardData = "a".repeat(SteamStoreFormat.MAX_GUARD_DATA_BYTES + 1))
			)
		}
	}

	@Test
	fun decodePayloadRejectsTruncatedAndCorruptData() {
		val encoded = SteamStoreFormat.encodePayload(sample)
		assertThrowsIllegalArgument {
			SteamStoreFormat.decodePayload(encoded.copyOfRange(0, encoded.size - 2))
		}
		val badMagic = encoded.copyOf()
		badMagic[0] = (badMagic[0].toInt() xor 0xFF).toByte()
		assertThrowsIllegalArgument { SteamStoreFormat.decodePayload(badMagic) }
		val trailing = encoded + byteArrayOf(1)
		assertThrowsIllegalArgument { SteamStoreFormat.decodePayload(trailing) }
		assertThrowsIllegalArgument { SteamStoreFormat.decodePayload(ByteArray(0)) }
	}

	@Test
	fun blobValidationAcceptsValidWrapTags() {
		SteamStoreFormat.validateBlob(
			SteamStoreFormat.Blob(
				SteamStoreFormat.VERSION,
				SteamStoreFormat.WRAP_KEYSTORE,
				ByteArray(12) { 1 },
				ByteArray(0),
				ByteArray(32) { 2 }
			)
		)
		SteamStoreFormat.validateBlob(
			SteamStoreFormat.Blob(
				SteamStoreFormat.VERSION,
				SteamStoreFormat.WRAP_OAEP_SHA256,
				ByteArray(12) { 1 },
				ByteArray(256) { 3 },
				ByteArray(32) { 2 }
			)
		)
		SteamStoreFormat.validateBlob(
			SteamStoreFormat.Blob(
				SteamStoreFormat.VERSION,
				SteamStoreFormat.WRAP_PKCS1,
				ByteArray(12) { 1 },
				ByteArray(256) { 3 },
				ByteArray(32) { 2 }
			)
		)
	}

	@Test
	fun blobValidationRejectsInvalidMetadata() {
		fun blob(
			version: Int = SteamStoreFormat.VERSION,
			wrap: Int = SteamStoreFormat.WRAP_PKCS1,
			iv: ByteArray = ByteArray(12) { 1 },
			wrapped: ByteArray = ByteArray(256) { 3 },
			cipher: ByteArray = ByteArray(32) { 2 }
		) = SteamStoreFormat.Blob(version, wrap, iv, wrapped, cipher)

		assertThrowsIllegalArgument { SteamStoreFormat.validateBlob(blob(version = 2)) }
		assertThrowsIllegalArgument { SteamStoreFormat.validateBlob(blob(wrap = 99)) }
		assertThrowsIllegalArgument { SteamStoreFormat.validateBlob(blob(iv = ByteArray(11))) }
		assertThrowsIllegalArgument { SteamStoreFormat.validateBlob(blob(cipher = ByteArray(0))) }
		assertThrowsIllegalArgument {
			SteamStoreFormat.validateBlob(blob(wrap = SteamStoreFormat.WRAP_KEYSTORE))
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.validateBlob(blob(wrap = SteamStoreFormat.WRAP_OAEP_SHA256, wrapped = ByteArray(0)))
		}
		assertThrowsIllegalArgument {
			SteamStoreFormat.validateBlob(
				blob(wrapped = ByteArray(SteamStoreFormat.MAX_WRAPPED_KEY_BYTES + 1))
			)
		}
	}

	@Test
	fun blobRoundTripPreservesVersionAndWrapTag() {
		val blob = SteamStoreFormat.Blob(
			SteamStoreFormat.VERSION,
			SteamStoreFormat.WRAP_OAEP_SHA256,
			ByteArray(12) { 7 },
			ByteArray(256) { 8 },
			ByteArray(48) { 9 }
		)
		val decoded = SteamStoreFormat.decodeBlob(SteamStoreFormat.encodeBlob(blob))
		assertEquals(blob, decoded)
		assertEquals(SteamStoreFormat.WRAP_OAEP_SHA256, decoded.wrapAlgorithm)
	}

	@Test
	fun decodeBlobRejectsCorruptData() {
		val encoded = SteamStoreFormat.encodeBlob(
			SteamStoreFormat.Blob(
				SteamStoreFormat.VERSION,
				SteamStoreFormat.WRAP_PKCS1,
				ByteArray(12) { 1 },
				ByteArray(256) { 3 },
				ByteArray(32) { 2 }
			)
		)
		assertThrowsIllegalArgument {
			SteamStoreFormat.decodeBlob(encoded.copyOfRange(0, encoded.size - 1))
		}
		val badWrap = encoded.copyOf()
		badWrap[11] = 99
		assertThrowsIllegalArgument { SteamStoreFormat.decodeBlob(badWrap) }
		assertThrowsIllegalArgument { SteamStoreFormat.decodeBlob(ByteArray(0)) }
	}

	@Test
	fun toStringDoesNotLeakSecrets() {
		val text = sample.toString()
		assertFalse(text.contains("refresh-token-sample"))
		assertFalse(text.contains("guard-sample"))
		assertFalse(text.contains("account_sample"))
		assertTrue(text.contains("steamId"))
	}

	private fun assertThrowsIllegalArgument(block: () -> Unit) {
		try {
			block()
			throw AssertionError("expected IllegalArgumentException")
		} catch (e: IllegalArgumentException) {
			// expected
		}
	}
}
