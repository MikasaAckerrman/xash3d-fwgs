package su.xash.steam;

import org.junit.Test;
import su.xash.steam.SteamAuthModels.RsaKey;

import javax.crypto.Cipher;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SteamAuthHttpRsaTest {
	@Test
	public void encryptPasswordUsesStandardPaddedBase64() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair pair = generator.generateKeyPair();
		RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
		RsaKey key = new RsaKey(publicKey.getModulus(), publicKey.getPublicExponent(), 123L);

		String password = "correct horse battery staple";
		String encryptedPassword = SteamAuthHttp.encryptPassword(password, key);

		// 256-byte ciphertext => 344 standard Base64 chars ending in "==".
		assertEquals(344, encryptedPassword.length());
		assertTrue(encryptedPassword.endsWith("=="));

		byte[] ciphertext = Base64.getDecoder().decode(encryptedPassword);
		assertEquals(256, ciphertext.length);
		Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
		cipher.init(Cipher.DECRYPT_MODE, pair.getPrivate());
		byte[] plaintext = cipher.doFinal(ciphertext);
		assertArrayEquals(password.getBytes(StandardCharsets.UTF_8), plaintext);

		String expected = Base64.getEncoder().encodeToString(ciphertext);
		assertEquals(expected, encryptedPassword);
	}

	@Test
	public void encryptPasswordRejectsInvalidRsaKey() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair pair = generator.generateKeyPair();
		RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
		RsaKey key = new RsaKey(publicKey.getModulus(), publicKey.getPublicExponent(), 0L);
		String encrypted = SteamAuthHttp.encryptPassword("x", key);
		assertEquals(344, encrypted.length());
		assertEquals('=', encrypted.charAt(encrypted.length() - 1));
		assertTrue(new BigInteger(1, Base64.getDecoder().decode(encrypted)).signum() > 0);
	}
}
