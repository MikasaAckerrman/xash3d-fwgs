package su.xash.steam;

import su.xash.steam.SteamAuthModels.AuthError;

/**
 * Protocol or transport failure from {@link SteamAuthHttp}. Messages never include response bodies,
 * tokens, passwords, guard data or challenge URLs.
 */
public final class SteamAuthException extends Exception {
	private final AuthError error;

	public SteamAuthException(AuthError error) {
		super(error.getMessage());
		this.error = error;
	}

	public SteamAuthException(AuthError error, Throwable cause) {
		super(error.getMessage(), cause);
		this.error = error;
	}

	public AuthError getError() {
		return error;
	}

	public int getHttpStatus() {
		return error.getHttpStatus();
	}

	public Integer getEresult() {
		return error.getEresult();
	}
}
