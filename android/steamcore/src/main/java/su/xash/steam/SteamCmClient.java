package su.xash.steam;

import in.dragonbra.javasteam.enums.EOSType;
import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackMsg;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.types.SteamID;

import java.io.Closeable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owns the JavaSteam {@link SteamClient}, its callback pump, and reconnect policy.
 *
 * <p>Public API exposes only Java types. Credentials are passed only through
 * {@link #connect(String, String)} and are never logged or included in errors.</p>
 */
public final class SteamCmClient implements Closeable {
	public enum State {
		DISCONNECTED,
		CONNECTING,
		CONNECTED,
		LOGGING_ON,
		LOGGED_ON,
		RECONNECT_WAIT,
		FAILED,
		CLOSED
	}

	public interface Listener {
		void onStateChanged(State state);

		void onLogonResult(SteamLogonResult result);

		void onLoggedOff(SteamLogonResult result);

		void onDisconnected(boolean userInitiated);

		void onReconnectScheduled(int attempt, long delayMs);

		void onError(String message);
	}

	private static final long CALLBACK_WAIT_MS = 250L;
	private static final long CONNECTION_TIMEOUT_MS = 10_000L;

	private final Listener listener;
	private final LinkedBlockingQueue<Runnable> commands = new LinkedBlockingQueue<>();
	private final Object workerLock = new Object();

	private volatile Thread worker;
	private volatile State state = State.DISCONNECTED;
	private volatile SteamClient client;
	private volatile boolean loggedOn;
	private volatile long steamId64;
	private volatile SteamLogonResult lastResult;
	private volatile boolean closed;
	private volatile boolean stopRequested;
	private volatile boolean userStopped;
	private volatile boolean terminalFailure;
	private volatile boolean manualFailure;
	private volatile boolean autoReconnect;
	private volatile boolean logonInFlight;
	private volatile int logonAttempt;
	private volatile String accountName;
	private volatile String refreshToken;

	// Written and read only by the worker thread.
	private long reconnectAtMs;

	public SteamCmClient(Listener listener) {
		if (listener == null) {
			throw new IllegalArgumentException("listener is null");
		}
		this.listener = listener;
	}

	public void connect(String accountName, String refreshToken) {
		if (accountName == null || accountName.isEmpty()) {
			throw new IllegalArgumentException("accountName is empty");
		}
		if (refreshToken == null || refreshToken.isEmpty()) {
			throw new IllegalArgumentException("refreshToken is empty");
		}
		if (closed) {
			return;
		}
		final String account = accountName;
		final String token = refreshToken;
		synchronized (workerLock) {
			if (closed) {
				return;
			}
			if (worker == null) {
				Thread thread = new Thread(this::runLoop, "steam-cm");
				thread.setDaemon(true);
				worker = thread;
				thread.start();
			}
		}
		commands.offer(() -> doConnect(account, token));
	}

	public void retry() {
		if (closed) {
			return;
		}
		commands.offer(this::doRetry);
	}

	public void disconnect() {
		if (closed) {
			return;
		}
		commands.offer(this::doDisconnect);
	}

	@Override
	public void close() {
		Thread thread;
		synchronized (workerLock) {
			if (closed) {
				return;
			}
			closed = true;
			stopRequested = true;
			autoReconnect = false;
			userStopped = true;
			thread = worker;
		}
		if (thread != null && Thread.currentThread() != thread) {
			try {
				thread.join(2_000L);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		} else if (thread == null) {
			cleanupClient();
			clearCredentials();
			setState(State.CLOSED);
		}
	}

	public State getState() {
		return state;
	}

	public boolean isLoggedOn() {
		return loggedOn;
	}

	public long getSteamId64() {
		return steamId64;
	}

	public SteamLogonResult getLastResult() {
		return lastResult;
	}

	SteamClient getLoggedOnClient() {
		return loggedOn ? client : null;
	}

	private void runLoop() {
		try {
			while (!stopRequested) {
				Runnable command;
				while (!stopRequested && (command = commands.poll()) != null) {
					runCommand(command);
				}
				if (stopRequested) {
					break;
				}
				if (reconnectAtMs != 0L && System.currentTimeMillis() >= reconnectAtMs) {
					reconnectAtMs = 0L;
					if (canReconnect()) {
						doConnectAttempt();
					}
				}
				SteamClient current = client;
				if (current == null) {
					try {
						Runnable wait = commands.poll(CALLBACK_WAIT_MS, TimeUnit.MILLISECONDS);
						if (wait != null && !stopRequested) {
							runCommand(wait);
						}
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
						break;
					}
				} else {
					CallbackMsg callback;
					try {
						callback = current.waitForCallback(CALLBACK_WAIT_MS);
					} catch (RuntimeException e) {
						reportError("callback pump failed: " + e.getClass().getSimpleName());
						break;
					}
					if (callback != null) {
						handleCallback(current, callback);
					}
				}
			}
		} finally {
			cleanupClient();
			clearCredentials();
			setState(State.CLOSED);
		}
	}

	private void runCommand(Runnable command) {
		try {
			command.run();
		} catch (RuntimeException e) {
			reportError("internal error: " + e.getClass().getSimpleName());
		}
	}

	private void doConnect(String account, String token) {
		if (closed) {
			return;
		}
		accountName = account;
		refreshToken = token;
		userStopped = false;
		terminalFailure = false;
		manualFailure = false;
		autoReconnect = true;
		resetLogonState();
		ensureClient();
		doConnectAttempt();
	}

	private void resetLogonState() {
		logonAttempt = 0;
		reconnectAtMs = 0L;
		loggedOn = false;
		logonInFlight = false;
		steamId64 = 0L;
	}

	private void doConnectAttempt() {
		if (closed || refreshToken == null || refreshToken.isEmpty()) {
			return;
		}
		SteamClient current = ensureClient();
		setState(State.CONNECTING);
		try {
			current.setExpectDisconnection(false);
			current.connect();
		} catch (RuntimeException e) {
			reportError("connect failed: " + e.getClass().getSimpleName());
			scheduleReconnect();
		}
	}

	private void doRetry() {
		if (closed || refreshToken == null || refreshToken.isEmpty()) {
			return;
		}
		userStopped = false;
		terminalFailure = false;
		manualFailure = false;
		autoReconnect = true;
		logonAttempt = 0;
		reconnectAtMs = 0L;
		loggedOn = false;
		logonInFlight = false;
		steamId64 = 0L;
		doConnectAttempt();
	}

	private void doDisconnect() {
		userStopped = true;
		autoReconnect = false;
		reconnectAtMs = 0L;
		loggedOn = false;
		logonInFlight = false;
		steamId64 = 0L;
		disconnectExpecting();
		clearCredentials();
		setState(State.DISCONNECTED);
	}

	private SteamClient ensureClient() {
		SteamClient current = client;
		if (current != null) {
			return current;
		}
		SteamConfiguration configuration = SteamConfiguration.create(builder -> builder
			.withProtocolTypes(ProtocolTypes.WEB_SOCKET)
			.withCellID(0)
			.withConnectionTimeout(CONNECTION_TIMEOUT_MS));
		current = new SteamClient(configuration);
		client = current;
		return current;
	}

	private void handleCallback(SteamClient current, CallbackMsg callback) {
		if (callback instanceof ConnectedCallback) {
			handleConnected(current);
		} else if (callback instanceof LoggedOnCallback) {
			handleLoggedOn((LoggedOnCallback) callback);
		} else if (callback instanceof LoggedOffCallback) {
			handleLoggedOff((LoggedOffCallback) callback);
		} else if (callback instanceof DisconnectedCallback) {
			handleDisconnected((DisconnectedCallback) callback);
		}
	}

	private void handleConnected(SteamClient current) {
		if (stopRequested || userStopped || terminalFailure || manualFailure) {
			return;
		}
		setState(State.CONNECTED);
		if (loggedOn || logonInFlight || refreshToken == null || accountName == null) {
			return;
		}
		logonInFlight = true;
		setState(State.LOGGING_ON);
		try {
			SteamUser user = current.getHandler(SteamUser.class);
			if (user == null) {
				throw new IllegalStateException("SteamUser handler is missing");
			}
			LogOnDetails details = new LogOnDetails();
			details.setUsername(accountName);
			details.setAccessToken(refreshToken);
			details.setShouldRememberPassword(true);
			details.setClientOSType(EOSType.AndroidUnknown);
			details.setClientLanguage("russian");
			details.setMachineName("Android");
			user.logOn(details);
		} catch (RuntimeException e) {
			logonInFlight = false;
			reportError("logon request failed: " + e.getClass().getSimpleName());
			scheduleReconnect();
			disconnectExpecting();
		}
	}

	private void handleLoggedOn(LoggedOnCallback callback) {
		logonInFlight = false;
		int code = callback.getResult() != null ? callback.getResult().code() : 4;
		int extended = callback.getExtendedResult() != null
			? callback.getExtendedResult().code() : 0;
		SteamLogonResult result = new SteamLogonResult(code, 0L, callback.getCellID(), extended);
		if (code == 1) {
			SteamID steamId = callback.getClientSteamID();
			long id = steamId != null ? steamId.convertToUInt64() : 0L;
			if (id > 0L) {
				loggedOn = true;
				steamId64 = id;
				logonAttempt = 0;
				reconnectAtMs = 0L;
				result = new SteamLogonResult(1, id, callback.getCellID(), extended);
				lastResult = result;
				setState(State.LOGGED_ON);
				notifyLogonResult(result);
				return;
			}
			result = new SteamLogonResult(4, 0L, callback.getCellID(), extended);
		}
		lastResult = result;
		notifyLogonResult(result);
		switch (result.getKind()) {
			case TERMINAL:
				autoReconnect = false;
				terminalFailure = true;
				manualFailure = false;
				loggedOn = false;
				steamId64 = 0L;
				setState(State.FAILED);
				disconnectExpecting();
				break;
			case TRANSIENT:
				scheduleReconnect();
				disconnectExpecting();
				break;
			default:
				autoReconnect = false;
				manualFailure = true;
				terminalFailure = false;
				loggedOn = false;
				steamId64 = 0L;
				setState(State.FAILED);
				disconnectExpecting();
				break;
		}
	}

	private void handleLoggedOff(LoggedOffCallback callback) {
		logonInFlight = false;
		boolean wasLoggedOn = loggedOn;
		loggedOn = false;
		steamId64 = 0L;
		int code = callback.getResult() != null ? callback.getResult().code() : 4;
		SteamLogonResult result = new SteamLogonResult(code, 0L, 0, 0);
		lastResult = result;
		if (wasLoggedOn || !stopRequested) {
			notifyLoggedOff(result);
		}
		if (stopRequested || userStopped || terminalFailure || manualFailure) {
			return;
		}
		switch (result.getKind()) {
			case TERMINAL:
				autoReconnect = false;
				terminalFailure = true;
				setState(State.FAILED);
				disconnectExpecting();
				break;
			case TRANSIENT:
			case OK:
				scheduleReconnect();
				disconnectExpecting();
				break;
			default:
				autoReconnect = false;
				manualFailure = true;
				setState(State.FAILED);
				disconnectExpecting();
				break;
		}
	}

	private void handleDisconnected(DisconnectedCallback callback) {
		logonInFlight = false;
		loggedOn = false;
		steamId64 = 0L;
		notifyDisconnected(callback.isUserInitiated());
		if (stopRequested || userStopped) {
			setState(State.DISCONNECTED);
			return;
		}
		if (terminalFailure || manualFailure) {
			return;
		}
		if (autoReconnect && refreshToken != null) {
			if (reconnectAtMs == 0L) {
				scheduleReconnect();
			}
		} else {
			setState(State.DISCONNECTED);
		}
	}

	private boolean canReconnect() {
		return !stopRequested && !userStopped && !terminalFailure && !manualFailure
			&& autoReconnect && refreshToken != null && !refreshToken.isEmpty();
	}

	private void scheduleReconnect() {
		if (!canReconnect() || reconnectAtMs != 0L) {
			return;
		}
		logonAttempt++;
		long delay = SteamReconnectBackoff.delayMs(logonAttempt);
		reconnectAtMs = System.currentTimeMillis() + delay;
		setState(State.RECONNECT_WAIT);
		notifyReconnectScheduled(logonAttempt, delay);
	}

	private void disconnectExpecting() {
		SteamClient current = client;
		if (current == null) {
			return;
		}
		try {
			current.setExpectDisconnection(true);
			current.disconnect();
		} catch (RuntimeException e) {
			// The next callback or reconnect attempt handles the failure.
		}
	}

	private void cleanupClient() {
		SteamClient current = client;
		client = null;
		loggedOn = false;
		steamId64 = 0L;
		if (current != null) {
			try {
				current.setExpectDisconnection(true);
				current.disconnect();
			} catch (RuntimeException e) {
				// Closing anyway.
			}
			try {
				current.close();
			} catch (RuntimeException e) {
				// Closing anyway.
			}
		}
	}

	private void clearCredentials() {
		accountName = null;
		refreshToken = null;
		reconnectAtMs = 0L;
	}

	private void setState(State newState) {
		if (state == newState) {
			return;
		}
		state = newState;
		try {
			listener.onStateChanged(newState);
		} catch (RuntimeException e) {
			// Listener failures must not kill the callback pump.
		}
	}

	private void notifyLogonResult(SteamLogonResult result) {
		try {
			listener.onLogonResult(result);
		} catch (RuntimeException e) {
			// Listener failures must not kill the callback pump.
		}
	}

	private void notifyLoggedOff(SteamLogonResult result) {
		try {
			listener.onLoggedOff(result);
		} catch (RuntimeException e) {
			// Listener failures must not kill the callback pump.
		}
	}

	private void notifyDisconnected(boolean userInitiated) {
		try {
			listener.onDisconnected(userInitiated);
		} catch (RuntimeException e) {
			// Listener failures must not kill the callback pump.
		}
	}

	private void notifyReconnectScheduled(int attempt, long delayMs) {
		try {
			listener.onReconnectScheduled(attempt, delayMs);
		} catch (RuntimeException e) {
			// Listener failures must not kill the callback pump.
		}
	}

	private void reportError(String message) {
		try {
			listener.onError(message);
		} catch (RuntimeException e) {
			// Listener failures must not kill the callback pump.
		}
	}
}
