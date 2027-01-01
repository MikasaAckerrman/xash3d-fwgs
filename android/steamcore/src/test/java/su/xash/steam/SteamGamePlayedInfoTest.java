package su.xash.steam;

import in.dragonbra.javasteam.steam.handlers.steamapps.GamePlayedInfo;
import in.dragonbra.javasteam.util.NetHelpers;
import org.junit.Test;

import java.net.InetAddress;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SteamGamePlayedInfoTest {
	@Test
	public void inGameSetsRequiredFieldsAndNoServerFields() throws Exception {
		GamePlayedInfo info = SteamGamePlayedInfo.forInGame(10, 4242, "");
		assertEquals(10L, info.getGameId());
		assertEquals(4242, info.getProcessId());
		assertEquals(0, info.getOwnerId());
		assertEquals(0, info.getGameBuildId());
		assertEquals(0L, info.getSteamIdGs());
		assertNull(info.getGameIpAddress());
		assertEquals(0, info.getDeprecatedGameIpAddress());
		assertEquals(0, info.getGamePort());
		assertFalse(info.isSecure());
		assertEquals("", info.getGameExtraInfo());
		assertEquals(0, info.getToken().length);
		assertNull(info.getGameDataBlob());
		assertTrue(info.getProcessIdList().isEmpty());
		assertEquals(0, info.getStreamingProviderId());
		assertEquals(0, info.getGameFlags());
		assertEquals("", info.getVrHmdVendor());
		assertEquals("", info.getVrHmdModel());
		assertEquals("", info.getPrimarySteamControllerSerial());
		assertEquals("", info.getCompatToolCmd());
		assertEquals("", info.getBetaName());
	}

	@Test
	public void inGameKeepsExtraInfo() {
		GamePlayedInfo info = SteamGamePlayedInfo.forInGame(10, 7, "Counter-Strike");
		assertEquals("Counter-Strike", info.getGameExtraInfo());
		assertEquals(10L, info.getGameId());
	}

	@Test
	public void serverGameSetsServerFields() throws Exception {
		String ip = "203.0.113.7";
		InetAddress address = InetAddress.getByName(ip);
		GamePlayedInfo info = SteamGamePlayedInfo.forInGameServer(
			10, 1234, 9007199254740993L, ip, 27015, true, "Counter-Strike");
		assertEquals(9007199254740993L, info.getSteamIdGs());
		assertEquals(10L, info.getGameId());
		assertEquals(address, info.getGameIpAddress());
		assertEquals(NetHelpers.getIPAddress(address), info.getDeprecatedGameIpAddress());
		assertEquals(27015, info.getGamePort());
		assertTrue(info.isSecure());
		assertEquals("Counter-Strike", info.getGameExtraInfo());
		assertEquals(1234, info.getProcessId());
		assertEquals(0, info.getOwnerId());
		assertEquals(0, info.getGameBuildId());
	}

	@Test
	public void rejectsInvalidInputs() {
		String[] badIps = {"", "1.2.3", "1.2.3.4.5", "256.1.1.1", "a.b.c.d", "1.2.3.-1"};
		for (String ip : badIps) {
			try {
				SteamGamePlayedInfo.parseIpv4(ip);
				fail("expected invalid IPv4: " + ip);
			} catch (IllegalArgumentException expected) {
				// expected
			}
		}
		assertNotNull(SteamGamePlayedInfo.parseIpv4("127.0.0.1"));
		try {
			SteamGamePlayedInfo.forInGame(0, 1, "");
			fail("expected invalid appId");
		} catch (IllegalArgumentException expected) {
			// expected
		}
		try {
			SteamGamePlayedInfo.forInGame(10, 0, "");
			fail("expected invalid processId");
		} catch (IllegalArgumentException expected) {
			// expected
		}
		try {
			SteamGamePlayedInfo.forInGameServer(10, 1, 0L, "127.0.0.1", 27015, false, "");
			fail("expected invalid serverSteamId");
		} catch (IllegalArgumentException expected) {
			// expected
		}
		try {
			SteamGamePlayedInfo.forInGameServer(10, 1, 10L, "127.0.0.1", 0, false, "");
			fail("expected invalid port");
		} catch (IllegalArgumentException expected) {
			// expected
		}
	}
}
