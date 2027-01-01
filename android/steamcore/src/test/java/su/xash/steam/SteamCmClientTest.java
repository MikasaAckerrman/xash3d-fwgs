package su.xash.steam;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

public class SteamCmClientTest {
	private static final class RecordingListener implements SteamCmClient.Listener {
		volatile SteamCmClient.State state;

		@Override
		public void onStateChanged(SteamCmClient.State state) {
			this.state = state;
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
	public void closeBeforeConnectMovesToClosedWithoutThread() {
		RecordingListener listener = new RecordingListener();
		SteamCmClient client = new SteamCmClient(listener);
		assertFalse(client.isLoggedOn());
		assertEquals(0L, client.getSteamId64());
		client.close();
		assertEquals(SteamCmClient.State.CLOSED, listener.state);
		client.close();
	}

	@Test
	public void connectValidatesArguments() {
		SteamCmClient client = new SteamCmClient(new RecordingListener());
		try {
			client.connect("", "token");
			fail("expected empty account to fail");
		} catch (IllegalArgumentException expected) {
			// expected
		}
		try {
			client.connect("account", "");
			fail("expected empty token to fail");
		} catch (IllegalArgumentException expected) {
			// expected
		}
		client.close();
	}
}
