package su.xash.steam;

import org.junit.Test;

import static org.junit.Assert.assertFalse;

public class SteamPresenceTest {
	private static final class NoopListener implements SteamCmClient.Listener {
		@Override
		public void onStateChanged(SteamCmClient.State state) {
		}

		@Override
		public void onLogonResult(SteamLogonResult result) {
		}

		@Override
		public void onLoggedOff(SteamLogonResult result) {
		}

		@Override
		public void onDisconnected(boolean userInitiated) {
		}

		@Override
		public void onReconnectScheduled(int attempt, long delayMs) {
		}

		@Override
		public void onError(String message) {
		}
	}

	@Test
	public void presenceWithoutLoggedOnSessionIsRejected() {
		SteamCmClient client = new SteamCmClient(new NoopListener());
		SteamPresence presence = new SteamPresence(client);
		try {
			assertFalse(presence.setOnline());
			assertFalse(presence.setInGame(10, 1234));
			assertFalse(presence.setInGameServer(10, 1234, 9007199254740993L,
				"203.0.113.7", 27015, true, "Counter-Strike"));
			assertFalse(presence.clearGame());
		} finally {
			client.close();
		}
	}
}
