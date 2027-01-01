package su.xash.steam;

/**
 * Exponential reconnect delays: 1s, 2s, 4s, ... capped at 60s.
 */
final class SteamReconnectBackoff {
	static final long BASE_DELAY_MS = 1_000L;
	static final long MAX_DELAY_MS = 60_000L;

	private SteamReconnectBackoff() {
	}

	static long delayMs(int attempt) {
		if (attempt <= 1) {
			return BASE_DELAY_MS;
		}
		int shift = Math.min(attempt - 1, 20);
		long delay = BASE_DELAY_MS * (1L << shift);
		return Math.min(delay, MAX_DELAY_MS);
	}
}
