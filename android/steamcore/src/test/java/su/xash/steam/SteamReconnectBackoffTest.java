package su.xash.steam;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SteamReconnectBackoffTest {
	@Test
	public void doublesAndCaps() {
		assertEquals(1_000L, SteamReconnectBackoff.delayMs(0));
		assertEquals(1_000L, SteamReconnectBackoff.delayMs(1));
		assertEquals(2_000L, SteamReconnectBackoff.delayMs(2));
		assertEquals(4_000L, SteamReconnectBackoff.delayMs(3));
		assertEquals(8_000L, SteamReconnectBackoff.delayMs(4));
		assertEquals(16_000L, SteamReconnectBackoff.delayMs(5));
		assertEquals(32_000L, SteamReconnectBackoff.delayMs(6));
		assertEquals(60_000L, SteamReconnectBackoff.delayMs(7));
		assertEquals(60_000L, SteamReconnectBackoff.delayMs(100));
	}
}
