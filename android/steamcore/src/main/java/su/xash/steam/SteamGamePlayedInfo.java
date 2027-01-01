package su.xash.steam;

import in.dragonbra.javasteam.steam.handlers.steamapps.GamePlayedInfo;
import in.dragonbra.javasteam.util.NetHelpers;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;

/**
 * Builds JavaSteam {@link GamePlayedInfo} with all required fields explicitly set.
 * Package-private: JavaSteam types must not leak out of :steamcore's public API.
 */
final class SteamGamePlayedInfo {
	private SteamGamePlayedInfo() {
	}

	static GamePlayedInfo forInGame(int appId, int processId, String gameExtraInfo) {
		requireAppId(appId);
		requireProcessId(processId);
		return build(0L, appId, 0, 0, false, gameExtraInfo, null, processId);
	}

	static GamePlayedInfo forInGameServer(int appId, int processId, long serverSteamId,
		String ipv4, int port, boolean secure, String gameExtraInfo) {
		requireAppId(appId);
		requireProcessId(processId);
		if (serverSteamId == 0L) {
			throw new IllegalArgumentException("serverSteamId must not be zero");
		}
		if (port <= 0 || port > 65535) {
			throw new IllegalArgumentException("invalid gamePort");
		}
		InetAddress address = parseIpv4(ipv4);
		int deprecatedIp = NetHelpers.getIPAddress(address);
		return build(serverSteamId, appId, deprecatedIp, port, secure, gameExtraInfo, address,
			processId);
	}

	static InetAddress parseIpv4(String ipv4) {
		if (ipv4 == null) {
			throw new IllegalArgumentException("ipv4 is null");
		}
		String[] parts = ipv4.split("\\.", -1);
		if (parts.length != 4) {
			throw new IllegalArgumentException("invalid IPv4 address");
		}
		byte[] bytes = new byte[4];
		for (int i = 0; i < 4; i++) {
			if (parts[i].isEmpty() || parts[i].length() > 3) {
				throw new IllegalArgumentException("invalid IPv4 address");
			}
			int value;
			try {
				value = Integer.parseInt(parts[i]);
			} catch (NumberFormatException e) {
				throw new IllegalArgumentException("invalid IPv4 address");
			}
			if (value < 0 || value > 255) {
				throw new IllegalArgumentException("invalid IPv4 address");
			}
			bytes[i] = (byte) value;
		}
		try {
			return InetAddress.getByAddress(bytes);
		} catch (UnknownHostException e) {
			throw new IllegalArgumentException("invalid IPv4 address", e);
		}
	}

	private static GamePlayedInfo build(long steamIdGs, long gameId, int deprecatedGameIpAddress,
		int gamePort, boolean isSecure, String gameExtraInfo, InetAddress gameIpAddress,
		int processId) {
		return new GamePlayedInfo(
			steamIdGs,
			gameId,
			deprecatedGameIpAddress,
			gamePort,
			isSecure,
			new byte[0],
			gameExtraInfo != null ? gameExtraInfo : "",
			null,
			processId,
			0,
			0,
			0,
			"",
			"",
			0,
			0,
			"",
			0,
			0,
			0L,
			0,
			0,
			gameIpAddress,
			0,
			0,
			0,
			0,
			"",
			0,
			"",
			0,
			Collections.emptyList()
		);
	}

	private static void requireAppId(int appId) {
		if (appId <= 0) {
			throw new IllegalArgumentException("appId must be positive");
		}
	}

	private static void requireProcessId(int processId) {
		if (processId <= 0) {
			throw new IllegalArgumentException("processId must be positive");
		}
	}
}
