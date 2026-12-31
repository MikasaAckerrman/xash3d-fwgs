package su.xash.steam;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Public Java-only DTOs returned by {@link SteamAuthHttp}; no JavaSteam/protobuf types leak out.
 */
public final class SteamAuthModels {
	private SteamAuthModels() {
	}

	public static final class AllowedConfirmation {
		private final int type;
		private final String associatedMessage;

		public AllowedConfirmation(int type, String associatedMessage) {
			this.type = type;
			this.associatedMessage = associatedMessage != null ? associatedMessage : "";
		}

		public int getType() {
			return type;
		}

		public String getAssociatedMessage() {
			return associatedMessage;
		}

		@Override
		public String toString() {
			return "AllowedConfirmation{type=" + type + ", associatedMessage='" + associatedMessage + "'}";
		}
	}

	public static final class AuthSessionStart {
		private final long clientId;
		private final byte[] requestId;
		private final String challengeUrl;
		private final float interval;
		private final List<AllowedConfirmation> allowedConfirmations;
		private final int version;
		private final long steamId;

		public AuthSessionStart(long clientId, byte[] requestId, String challengeUrl, float interval,
			List<AllowedConfirmation> allowedConfirmations, int version, long steamId) {
			this.clientId = clientId;
			this.requestId = requestId != null ? requestId.clone() : new byte[0];
			this.challengeUrl = challengeUrl != null ? challengeUrl : "";
			this.interval = interval;
			this.allowedConfirmations = allowedConfirmations != null
				? Collections.unmodifiableList(new ArrayList<>(allowedConfirmations))
				: Collections.emptyList();
			this.version = version;
			this.steamId = steamId;
		}

		public long getClientId() {
			return clientId;
		}

		public byte[] getRequestId() {
			return requestId.clone();
		}

		public String getChallengeUrl() {
			return challengeUrl;
		}

		public float getInterval() {
			return interval;
		}

		public List<AllowedConfirmation> getAllowedConfirmations() {
			return allowedConfirmations;
		}

		public int getVersion() {
			return version;
		}

		public long getSteamId() {
			return steamId;
		}

		@Override
		public String toString() {
			return "AuthSessionStart{clientId=" + clientId
				+ ", hasRequestId=" + (requestId.length > 0)
				+ ", interval=" + interval
				+ ", allowedConfirmations=" + allowedConfirmations.size()
				+ ", version=" + version
				+ ", steamId=" + steamId
				+ ", challengeUrl=<redacted>}";
		}
	}

	public static final class AuthPollResult {
		private final long newClientId;
		private final String newChallengeUrl;
		private final String refreshToken;
		private final String accessToken;
		private final String accountName;
		private final String newGuardData;
		private final boolean hadRemoteInteraction;

		public AuthPollResult(long newClientId, String newChallengeUrl, String refreshToken,
			String accessToken, String accountName, String newGuardData, boolean hadRemoteInteraction) {
			this.newClientId = newClientId;
			this.newChallengeUrl = newChallengeUrl != null ? newChallengeUrl : "";
			this.refreshToken = refreshToken != null ? refreshToken : "";
			this.accessToken = accessToken != null ? accessToken : "";
			this.accountName = accountName != null ? accountName : "";
			this.newGuardData = newGuardData != null ? newGuardData : "";
			this.hadRemoteInteraction = hadRemoteInteraction;
		}

		public long getNewClientId() {
			return newClientId;
		}

		public String getNewChallengeUrl() {
			return newChallengeUrl;
		}

		public String getRefreshToken() {
			return refreshToken;
		}

		public boolean hasRefreshToken() {
			return !refreshToken.isEmpty();
		}

		public String getAccessToken() {
			return accessToken;
		}

		public String getAccountName() {
			return accountName;
		}

		public String getNewGuardData() {
			return newGuardData;
		}

		public boolean isHadRemoteInteraction() {
			return hadRemoteInteraction;
		}

		@Override
		public String toString() {
			return "AuthPollResult{newClientId=" + newClientId
				+ ", hasNewChallengeUrl=" + !newChallengeUrl.isEmpty()
				+ ", hasRefreshToken=" + !refreshToken.isEmpty()
				+ ", hasAccessToken=" + !accessToken.isEmpty()
				+ ", hasAccountName=" + !accountName.isEmpty()
				+ ", hasNewGuardData=" + !newGuardData.isEmpty()
				+ ", hadRemoteInteraction=" + hadRemoteInteraction
				+ ", newChallengeUrl=<redacted>, tokens=<redacted>, accountName=<redacted>, guardData=<redacted>}";
		}
	}

	public static final class AuthError {
		private final int httpStatus;
		private final Integer eresult;
		private final String message;

		public AuthError(int httpStatus, Integer eresult, String message) {
			this.httpStatus = httpStatus;
			this.eresult = eresult;
			this.message = message != null ? message : "";
		}

		public int getHttpStatus() {
			return httpStatus;
		}

		public Integer getEresult() {
			return eresult;
		}

		public String getMessage() {
			return message;
		}

		@Override
		public String toString() {
			return "AuthError{httpStatus=" + httpStatus + ", eresult=" + eresult + ", message='" + message + "'}";
		}
	}

	public static final class RsaKey {
		private final BigInteger modulus;
		private final BigInteger exponent;
		private final long timestamp;

		public RsaKey(BigInteger modulus, BigInteger exponent, long timestamp) {
			if (modulus == null || modulus.signum() <= 0) {
				throw new IllegalArgumentException("modulus must be positive");
			}
			if (exponent == null || exponent.signum() <= 0) {
				throw new IllegalArgumentException("exponent must be positive");
			}
			this.modulus = modulus;
			this.exponent = exponent;
			this.timestamp = timestamp;
		}

		public BigInteger getModulus() {
			return modulus;
		}

		public BigInteger getExponent() {
			return exponent;
		}

		public long getTimestamp() {
			return timestamp;
		}

		@Override
		public String toString() {
			return "RsaKey{modulusBits=" + modulus.bitLength() + ", exponentBits=" + exponent.bitLength()
				+ ", timestamp=" + timestamp + "}";
		}
	}
}
