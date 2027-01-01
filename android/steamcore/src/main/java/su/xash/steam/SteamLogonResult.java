package su.xash.steam;

/**
 * Java-only result of a CM logon attempt. EResult codes are classified according to the
 * terminal/transient rules from the plan; no tokens are stored here.
 */
public final class SteamLogonResult {
	public enum Kind {
		OK,
		TERMINAL,
		TRANSIENT,
		UNKNOWN
	}

	private final int eresult;
	private final Kind kind;
	private final long steamId64;
	private final int cellId;
	private final int extendedEresult;

	public SteamLogonResult(int eresult, long steamId64, int cellId, int extendedEresult) {
		this.eresult = eresult;
		this.kind = classify(eresult);
		this.steamId64 = steamId64;
		this.cellId = cellId;
		this.extendedEresult = extendedEresult;
	}

	public int getEresult() {
		return eresult;
	}

	public Kind getKind() {
		return kind;
	}

	public boolean isOk() {
		return kind == Kind.OK;
	}

	public long getSteamId64() {
		return steamId64;
	}

	public int getCellId() {
		return cellId;
	}

	public int getExtendedEresult() {
		return extendedEresult;
	}

	public static Kind classify(int eresult) {
		switch (eresult) {
			case 1: // OK
				return Kind.OK;
			// terminal: refresh token must be cleared and the user must sign in again
			case 5: // InvalidPassword
			case 15: // AccessDenied
			case 17: // Banned
			case 18: // AccountNotFound
			case 26: // Revoked
			case 27: // Expired
			case 43: // AccountDisabled
			case 65: // InvalidLoginAuthCode
			case 80: // Disabled
				return Kind.TERMINAL;
			// transient: keep the token and retry with exponential backoff
			case 3: // NoConnection
			case 10: // Busy
			case 16: // Timeout
			case 20: // ServiceUnavailable
			case 22: // Pending
			case 35: // ConnectFailed
			case 36: // HandshakeFailed
			case 37: // IOFailure
			case 38: // RemoteDisconnect
			case 44: // ServiceReadOnly
			case 48: // TryAnotherCM
			case 55: // RemoteCallFailed
			case 84: // RateLimitExceeded
			case 87: // AccountLoginDeniedThrottle
			case 108: // TooManyPending
				return Kind.TRANSIENT;
			default:
				return Kind.UNKNOWN;
		}
	}

	@Override
	public String toString() {
		return "SteamLogonResult{eresult=" + eresult
			+ ", kind=" + kind
			+ ", steamId64=" + steamId64
			+ ", cellId=" + cellId
			+ ", extendedEresult=" + extendedEresult + "}";
	}
}
