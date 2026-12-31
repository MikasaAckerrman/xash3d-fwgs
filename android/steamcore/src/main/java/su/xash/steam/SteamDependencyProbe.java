package su.xash.steam;

import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackMsg;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.util.log.LogListener;
import in.dragonbra.javasteam.util.log.LogManager;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/**
 * Debug-only probe that verifies the JavaSteam transport can load and connect to a CM.
 * Logs only event types and the CM endpoint; no credentials or tokens are involved.
 */
public final class SteamDependencyProbe {
	private static final long CONNECT_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(30);
	private static final long CONNECTION_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(10);

	public interface Sink {
		void log(String message);
	}

	private SteamDependencyProbe() {
	}

	public static void run(Sink sink) {
		LogListener listener = new LogListener() {
			@Override
			public void onLog(Class<?> clazz, String message, Throwable throwable) {
				sink.log("jm.log " + clazz.getSimpleName() + ": " + message + describe(throwable));
			}

			@Override
			public void onError(Class<?> clazz, String message, Throwable throwable) {
				sink.log("jm.error " + clazz.getSimpleName() + ": " + message + describe(throwable));
			}

			private String describe(Throwable throwable) {
				if (throwable == null) {
					return "";
				}
				StringBuilder text = new StringBuilder(" (").append(throwable);
				StackTraceElement[] frames = throwable.getStackTrace();
				for (int i = 0; i < Math.min(frames.length, 8); i++) {
					text.append(" | ").append(frames[i]);
				}
				return text.append(')').toString();
			}
		};
		SteamConfiguration configuration = SteamConfiguration.create(builder ->
			builder.withProtocolTypes(ProtocolTypes.WEB_SOCKET)
				.withConnectionTimeout(CONNECTION_TIMEOUT_MS));
		SteamClient client = new SteamClient(configuration);
		String result = "no ConnectedCallback within " + CONNECT_TIMEOUT_MS + " ms";

		LogManager.addListener(listener);
		try {
			sink.log("probe: connecting (WEB_SOCKET)");
			client.connect();

			long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CONNECT_TIMEOUT_MS);
			while (true) {
				long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
				if (remainingMs <= 0) {
					break;
				}

				CallbackMsg callback = client.waitForCallback(remainingMs);
				if (callback == null) {
					break;
				}

				if (callback instanceof ConnectedCallback) {
					InetSocketAddress endpoint = client.getCurrentEndpoint();
					String endpointText = endpoint != null
						? endpoint.getHostString() + ":" + endpoint.getPort()
						: "unknown";
					result = "ConnectedCallback endpoint=" + endpointText;
					break;
				}

				if (callback instanceof DisconnectedCallback) {
					boolean userInitiated = ((DisconnectedCallback) callback).isUserInitiated();
					result = "DisconnectedCallback userInitiated=" + userInitiated;
					break;
				}

				sink.log("probe: callback " + callback.getClass().getSimpleName());
			}
		} catch (Throwable t) {
			result = "error " + t.getClass().getSimpleName() + ": " + t.getMessage();
		} finally {
			LogManager.removeListener(listener);
			try {
				client.disconnect();
			} catch (Throwable t) {
				sink.log("probe: disconnect error " + t.getClass().getSimpleName() + ": " + t.getMessage());
			}
		}

		sink.log("probe: " + result);
	}
}
