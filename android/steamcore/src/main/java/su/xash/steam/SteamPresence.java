package su.xash.steam;

import in.dragonbra.javasteam.base.ClientMsgProtobuf;
import in.dragonbra.javasteam.steam.handlers.steamapps.GamePlayedInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamfriends.SteamFriends;
import in.dragonbra.javasteam.enums.EOSType;
import in.dragonbra.javasteam.enums.EPersonaState;
import in.dragonbra.javasteam.enums.EMsg;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver.CMsgClientGamesPlayed;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;

import java.util.Collections;
import java.util.List;

/**
 * Public Java-only presence API. JavaSteam types stay package-private.
 */
public final class SteamPresence {
	private final SteamCmClient cmClient;

	public SteamPresence(SteamCmClient cmClient) {
		if (cmClient == null) {
			throw new IllegalArgumentException("cmClient is null");
		}
		this.cmClient = cmClient;
	}

	public boolean setOnline() {
		SteamClient client = cmClient.getLoggedOnClient();
		if (client == null) {
			return false;
		}
		try {
			SteamFriends friends = client.getHandler(SteamFriends.class);
			if (friends == null) {
				return false;
			}
			friends.setPersonaState(EPersonaState.Online);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}

	public boolean setInGame(int appId, int processId) {
		return setInGame(appId, processId, "");
	}

	public boolean setInGame(int appId, int processId, String gameExtraInfo) {
		return notifyGamesPlayed(Collections.singletonList(
			SteamGamePlayedInfo.forInGame(appId, processId, gameExtraInfo)));
	}

	public boolean setInGameServer(int appId, int processId, long serverSteamId, String ipv4,
		int port, boolean secure, String gameExtraInfo) {
		return notifyGamesPlayed(Collections.singletonList(
			SteamGamePlayedInfo.forInGameServer(appId, processId, serverSteamId, ipv4, port,
				secure, gameExtraInfo)));
	}

	public boolean clearGame() {
		SteamClient client = cmClient.getLoggedOnClient();
		if (client == null) {
			return false;
		}
		try {
			// JavaSteam's notifyGamesPlayed(emptyList) did not clear Steam's In-Game presence;
			// send ClientGamesPlayedWithDataBlob directly without a source job id instead.
			ClientMsgProtobuf<CMsgClientGamesPlayed.Builder> message =
				new ClientMsgProtobuf<>(CMsgClientGamesPlayed.class,
					EMsg.ClientGamesPlayedWithDataBlob);
			message.getBody().setClientOsType(EOSType.AndroidUnknown.code());
			client.send(message);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}

	private boolean notifyGamesPlayed(List<GamePlayedInfo> infos) {
		SteamClient client = cmClient.getLoggedOnClient();
		if (client == null) {
			return false;
		}
		try {
			SteamApps apps = client.getHandler(SteamApps.class);
			if (apps == null) {
				return false;
			}
			apps.notifyGamesPlayed(infos, EOSType.AndroidUnknown);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}
}
