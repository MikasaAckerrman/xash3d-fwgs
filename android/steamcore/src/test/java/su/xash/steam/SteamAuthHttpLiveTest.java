package su.xash.steam;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import su.xash.steam.SteamAuthModels.AuthPollResult;
import su.xash.steam.SteamAuthModels.AuthSessionStart;
import su.xash.steam.SteamAuthModels.RsaKey;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Live accountless G1 gate. Runs only with -Dsteam.live=true (forwarded by steamcore/build.gradle.kts);
 * credentials and Steam Guard are never exercised here.
 */
public class SteamAuthHttpLiveTest {
	private SteamAuthHttp http;

	@Before
	public void requireLiveFlag() {
		Assume.assumeTrue("live tests require -Dsteam.live=true",
			Boolean.parseBoolean(System.getProperty("steam.live", "false")));
		http = new SteamAuthHttp();
	}

	@Test
	public void liveRsaGetAndPasswordEncrypt() throws Exception {
		RsaKey key = http.getPasswordRsaPublicKey("probe_account_" + System.nanoTime());
		assertEquals(2048, key.getModulus().bitLength());
		assertTrue(key.getExponent().signum() > 0);
		String encrypted = SteamAuthHttp.encryptPassword("not-a-real-password", key);
		assertEquals(343, encrypted.length());
		assertTrue(encrypted.endsWith("="));
		assertFalse(encrypted.endsWith("=="));
	}

	@Test
	public void liveQrBeginPendingPollAndInvalidPoll() throws Exception {
		AuthSessionStart start = http.beginQr();
		assertTrue(start.getChallengeUrl().startsWith("https://"));
		assertTrue(start.getClientId() != 0L);
		assertTrue(start.getRequestId().length > 0);
		assertTrue(start.getInterval() > 0f);
		assertFalse(start.getAllowedConfirmations().isEmpty());

		AuthPollResult pending = http.pollAuthSessionStatus(start.getClientId(), start.getRequestId());
		assertFalse(pending.hasRefreshToken());

		try {
			http.pollAuthSessionStatus(0L, new byte[]{1, 2, 3, 4});
			fail("expected X-eresult=9 for an invalid poll");
		} catch (SteamAuthException e) {
			assertEquals(Integer.valueOf(9), e.getEresult());
		}
	}
}
