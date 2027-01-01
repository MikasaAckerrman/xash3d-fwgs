package su.xash.steam;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SteamLogonResultTest {
	@Test
	public void classifyOk() {
		assertEquals(SteamLogonResult.Kind.OK, SteamLogonResult.classify(1));
		SteamLogonResult result = new SteamLogonResult(1, 76561198000000000L, 42, 0);
		assertTrue(result.isOk());
		assertEquals(76561198000000000L, result.getSteamId64());
		assertEquals(42, result.getCellId());
	}

	@Test
	public void classifyTerminalCodes() {
		int[] terminal = {
			5,   // InvalidPassword
			15,  // AccessDenied
			17,  // Banned
			18,  // AccountNotFound
			26,  // Revoked
			27,  // Expired
			43,  // AccountDisabled
			65,  // InvalidLoginAuthCode
			80   // Disabled
		};
		for (int code : terminal) {
			assertEquals("code " + code, SteamLogonResult.Kind.TERMINAL,
				SteamLogonResult.classify(code));
		}
	}

	@Test
	public void classifyTransientCodes() {
		int[] transientCodes = {
			3,   // NoConnection
			10,  // Busy
			16,  // Timeout
			20,  // ServiceUnavailable
			22,  // Pending
			35,  // ConnectFailed
			36,  // HandshakeFailed
			37,  // IOFailure
			38,  // RemoteDisconnect
			44,  // ServiceReadOnly
			48,  // TryAnotherCM
			55,  // RemoteCallFailed
			84,  // RateLimitExceeded
			87,  // AccountLoginDeniedThrottle
			108  // TooManyPending
		};
		for (int code : transientCodes) {
			assertEquals("code " + code, SteamLogonResult.Kind.TRANSIENT,
				SteamLogonResult.classify(code));
		}
	}

	@Test
	public void classifyUnknownAndOtherCodes() {
		int[] unknown = {0, 2, 4, 9, 29, 49, 999};
		for (int code : unknown) {
			assertEquals("code " + code, SteamLogonResult.Kind.UNKNOWN,
				SteamLogonResult.classify(code));
		}
		SteamLogonResult result = new SteamLogonResult(49, 0L, 0, 0);
		assertFalse(result.isOk());
		assertTrue(result.toString().contains("eresult=49"));
	}
}
