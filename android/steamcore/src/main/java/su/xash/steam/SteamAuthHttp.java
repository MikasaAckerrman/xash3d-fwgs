package su.xash.steam;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import in.dragonbra.javasteam.enums.EOSType;
import in.dragonbra.javasteam.protobufs.steamclient.Enums;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaQR_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaQR_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_DeviceDetails;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthTokenPlatformType;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import su.xash.steam.SteamAuthModels.AllowedConfirmation;
import su.xash.steam.SteamAuthModels.AuthError;
import su.xash.steam.SteamAuthModels.AuthPollResult;
import su.xash.steam.SteamAuthModels.AuthSessionStart;
import su.xash.steam.SteamAuthModels.RsaKey;

import javax.crypto.Cipher;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.math.BigInteger;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Minimal accountless HTTP client for Steam's IAuthenticationService Web API.
 *
 * <p>All protobuf endpoints are POST requests with the single form field
 * {@code input_protobuf_encoded=<Base64(protobuf)>}. HTTPS is the only production base URL;
 * package-private constructor exists for loopback mock tests.</p>
 */
public final class SteamAuthHttp {
	private static final String DEFAULT_BASE_URL = "https://api.steampowered.com";
	private static final long DEFAULT_TIMEOUT_MS = 10_000L;
	private static final String DEFAULT_DEVICE_NAME = "Android";
	private static final String WEBSITE_ID = "Client";
	private static final int QOS_LEVEL = 2;
	private static final int MAX_DEVICE_NAME_LENGTH = 128;

	private final String baseUrl;
	private final OkHttpClient client;

	public SteamAuthHttp() {
		this(DEFAULT_BASE_URL, DEFAULT_TIMEOUT_MS);
	}

	SteamAuthHttp(String baseUrl, long timeoutMs) {
		if (baseUrl == null || baseUrl.isEmpty()) {
			throw new IllegalArgumentException("baseUrl is empty");
		}
		if (timeoutMs <= 0) {
			throw new IllegalArgumentException("timeoutMs must be positive");
		}
		this.baseUrl = baseUrl.endsWith("/")
			? baseUrl.substring(0, baseUrl.length() - 1)
			: baseUrl;
		this.client = new OkHttpClient.Builder()
			.followRedirects(false)
			.followSslRedirects(false)
			.connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
			.readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
			.writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
			.callTimeout(timeoutMs * 2, TimeUnit.MILLISECONDS)
			.build();
	}

	public AuthSessionStart beginQr() throws SteamAuthException {
		return beginQr(DEFAULT_DEVICE_NAME);
	}

	public AuthSessionStart beginQr(String deviceFriendlyName) throws SteamAuthException {
		String name = requireDeviceName(deviceFriendlyName);
		CAuthentication_BeginAuthSessionViaQR_Request request =
			CAuthentication_BeginAuthSessionViaQR_Request.newBuilder()
				.setDeviceFriendlyName(name)
				.setPlatformType(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient)
				.setDeviceDetails(buildDeviceDetails(name))
				.setWebsiteId(WEBSITE_ID)
				.build();
		byte[] body = postProtobuf("BeginAuthSessionViaQR", request, 1);
		final CAuthentication_BeginAuthSessionViaQR_Response response;
		try {
			response = CAuthentication_BeginAuthSessionViaQR_Response.parseFrom(body);
		} catch (InvalidProtocolBufferException e) {
			throw invalidProtobuf(e);
		}
		return new AuthSessionStart(
			response.getClientId(),
			response.getRequestId().toByteArray(),
			response.getChallengeUrl(),
			response.getInterval(),
			convertConfirmations(response.getAllowedConfirmationsList()),
			response.getVersion(),
			0L
		);
	}

	public AuthSessionStart beginCredentials(String accountName, String encryptedPassword,
		long encryptionTimestamp, String guardData) throws SteamAuthException {
		return beginCredentials(accountName, encryptedPassword, encryptionTimestamp, guardData,
			DEFAULT_DEVICE_NAME);
	}

	public AuthSessionStart beginCredentials(String accountName, String encryptedPassword,
		long encryptionTimestamp, String guardData, String deviceFriendlyName)
		throws SteamAuthException {
		if (accountName == null || accountName.isEmpty()) {
			throw new IllegalArgumentException("accountName is empty");
		}
		if (encryptedPassword == null || encryptedPassword.isEmpty()) {
			throw new IllegalArgumentException("encryptedPassword is empty");
		}
		String name = requireDeviceName(deviceFriendlyName);
		CAuthentication_BeginAuthSessionViaCredentials_Request.Builder builder =
			CAuthentication_BeginAuthSessionViaCredentials_Request.newBuilder()
				.setDeviceFriendlyName(name)
				.setAccountName(accountName)
				.setEncryptedPassword(encryptedPassword)
				.setEncryptionTimestamp(encryptionTimestamp)
				.setRememberLogin(true)
				.setPlatformType(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient)
				.setPersistence(Enums.ESessionPersistence.k_ESessionPersistence_Persistent)
				.setWebsiteId(WEBSITE_ID)
				.setDeviceDetails(buildDeviceDetails(name))
				.setQosLevel(QOS_LEVEL);
		if (guardData != null && !guardData.isEmpty()) {
			builder.setGuardData(guardData);
		}
		byte[] body = postProtobuf("BeginAuthSessionViaCredentials", builder.build(), 1);
		final CAuthentication_BeginAuthSessionViaCredentials_Response response;
		try {
			response = CAuthentication_BeginAuthSessionViaCredentials_Response.parseFrom(body);
		} catch (InvalidProtocolBufferException e) {
			throw invalidProtobuf(e);
		}
		return new AuthSessionStart(
			response.getClientId(),
			response.getRequestId().toByteArray(),
			"",
			response.getInterval(),
			convertConfirmations(response.getAllowedConfirmationsList()),
			0,
			response.getSteamid()
		);
	}

	public AuthPollResult pollAuthSessionStatus(long clientId, byte[] requestId)
		throws SteamAuthException {
		if (requestId == null) {
			throw new IllegalArgumentException("requestId is null");
		}
		CAuthentication_PollAuthSessionStatus_Request request =
			CAuthentication_PollAuthSessionStatus_Request.newBuilder()
				.setClientId(clientId)
				.setRequestId(ByteString.copyFrom(requestId))
				.build();
		byte[] body = postProtobuf("PollAuthSessionStatus", request, 1);
		final CAuthentication_PollAuthSessionStatus_Response response;
		try {
			response = CAuthentication_PollAuthSessionStatus_Response.parseFrom(body);
		} catch (InvalidProtocolBufferException e) {
			throw invalidProtobuf(e);
		}
		return new AuthPollResult(
			response.getNewClientId(),
			response.getNewChallengeUrl(),
			response.getRefreshToken(),
			response.getAccessToken(),
			response.getAccountName(),
			response.getNewGuardData(),
			response.getHadRemoteInteraction()
		);
	}

	public void updateSteamGuardCode(long clientId, long steamId, String code, int guardType)
		throws SteamAuthException {
		if (code == null || code.isEmpty()) {
			throw new IllegalArgumentException("code is empty");
		}
		EAuthSessionGuardType type = EAuthSessionGuardType.forNumber(guardType);
		if (type != EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode
			&& type != EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode) {
			throw new IllegalArgumentException("unsupported guardType: " + guardType);
		}
		CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request request =
			CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request.newBuilder()
				.setClientId(clientId)
				.setSteamid(steamId)
				.setCode(code)
				.setCodeType(type)
				.build();
		// DuplicateRequest (29) is non-fatal: the caller should simply continue polling.
		postProtobuf("UpdateAuthSessionWithSteamGuardCode", request, 1, 29);
	}

	public RsaKey getPasswordRsaPublicKey(String accountName) throws SteamAuthException {
		if (accountName == null || accountName.isEmpty()) {
			throw new IllegalArgumentException("accountName is empty");
		}
		final String encodedName;
		try {
			encodedName = URLEncoder.encode(accountName, "UTF-8");
		} catch (UnsupportedEncodingException e) {
			throw new AssertionError("UTF-8 is not supported", e);
		}
		Request request = new Request.Builder()
			.url(baseUrl + "/IAuthenticationService/GetPasswordRSAPublicKey/v1/?account_name="
				+ encodedName)
			.get()
			.build();
		byte[] body = execute(request, 1);
		try {
			JsonObject root = JsonParser.parseString(new String(body, StandardCharsets.UTF_8))
				.getAsJsonObject();
			JsonObject response = root.getAsJsonObject("response");
			if (response == null
				|| !response.has("publickey_mod")
				|| !response.has("publickey_exp")
				|| !response.has("timestamp")) {
				throw new IllegalStateException("missing RSA fields");
			}
			String modulusHex = response.get("publickey_mod").getAsString();
			String exponentHex = response.get("publickey_exp").getAsString();
			long timestamp = response.get("timestamp").getAsLong();
			if (modulusHex.isEmpty() || exponentHex.isEmpty()) {
				throw new IllegalStateException("empty RSA fields");
			}
			return new RsaKey(new BigInteger(modulusHex, 16), new BigInteger(exponentHex, 16),
				timestamp);
		} catch (RuntimeException e) {
			throw new SteamAuthException(new AuthError(200, 1, "invalid RSA JSON"), e);
		}
	}

	/**
	 * Encrypts the UTF-8 password with RSA/PKCS1 and returns standard padded Base64, matching
	 * SteamKit2 and the documented protocol (for a 2048-bit key: 256 bytes -> 344 chars ending
	 * with {@code ==}). The JavaSteam snapshot's {@code dropLast(1)} leaves a malformed 343-char
	 * value with one trailing {@code =} and was rejected by Steam with EResult 5 on G2.
	 */
	public static String encryptPassword(String password, RsaKey key) {
		if (password == null) {
			throw new IllegalArgumentException("password is null");
		}
		if (key == null) {
			throw new IllegalArgumentException("key is null");
		}
		try {
			PublicKey publicKey = KeyFactory.getInstance("RSA")
				.generatePublic(new RSAPublicKeySpec(key.getModulus(), key.getExponent()));
			Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
			cipher.init(Cipher.ENCRYPT_MODE, publicKey);
			byte[] encrypted = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
			String base64 = Base64.getEncoder().encodeToString(encrypted);
			if (base64.isEmpty()) {
				throw new IllegalStateException("empty encrypted password");
			}
			return base64;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("RSA encryption failed", e);
		}
	}

	private byte[] postProtobuf(String method, MessageLite message, int... acceptedEresults)
		throws SteamAuthException {
		String encoded = Base64.getEncoder().encodeToString(message.toByteArray());
		RequestBody body = new FormBody.Builder()
			.add("input_protobuf_encoded", encoded)
			.build();
		Request request = new Request.Builder()
			.url(baseUrl + "/IAuthenticationService/" + method + "/v1/")
			.post(body)
			.build();
		return execute(request, acceptedEresults);
	}

	private byte[] execute(Request request, int... acceptedEresults) throws SteamAuthException {
		try (Response response = client.newCall(request).execute()) {
			int status = response.code();
			String eresultHeader = response.header("X-eresult");
			if (status != 200) {
				Integer eresult = parseEresult(eresultHeader);
				String message = "HTTP " + status
					+ (eresult != null ? " (X-eresult=" + eresult + ")" : "");
				throw new SteamAuthException(new AuthError(status, eresult, message));
			}
			if (eresultHeader == null) {
				throw new SteamAuthException(new AuthError(status, null, "missing X-eresult"));
			}
			Integer eresult = parseEresult(eresultHeader);
			if (eresult == null) {
				throw new SteamAuthException(new AuthError(status, null, "invalid X-eresult"));
			}
			if (!isAccepted(eresult, acceptedEresults)) {
				throw new SteamAuthException(new AuthError(status, eresult, "X-eresult=" + eresult));
			}
			ResponseBody responseBody = response.body();
			return responseBody != null ? responseBody.bytes() : new byte[0];
		} catch (IOException e) {
			throw new SteamAuthException(
				new AuthError(-1, null, "network error: " + e.getClass().getSimpleName()), e);
		}
	}

	private static CAuthentication_DeviceDetails buildDeviceDetails(String deviceFriendlyName) {
		return CAuthentication_DeviceDetails.newBuilder()
			.setDeviceFriendlyName(deviceFriendlyName)
			.setPlatformType(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient)
			.setOsType(EOSType.AndroidUnknown.code())
			.build();
	}

	private static String requireDeviceName(String deviceFriendlyName) {
		if (deviceFriendlyName == null || deviceFriendlyName.trim().isEmpty()) {
			throw new IllegalArgumentException("deviceFriendlyName is empty");
		}
		if (deviceFriendlyName.length() > MAX_DEVICE_NAME_LENGTH) {
			throw new IllegalArgumentException("deviceFriendlyName is too long");
		}
		return deviceFriendlyName;
	}

	private static List<AllowedConfirmation> convertConfirmations(
		List<CAuthentication_AllowedConfirmation> confirmations) {
		List<AllowedConfirmation> result = new ArrayList<>(confirmations.size());
		for (CAuthentication_AllowedConfirmation confirmation : confirmations) {
			result.add(new AllowedConfirmation(
				confirmation.getConfirmationType().getNumber(),
				confirmation.getAssociatedMessage()
			));
		}
		return result;
	}

	private static Integer parseEresult(String header) {
		if (header == null) {
			return null;
		}
		String trimmed = header.trim();
		if (trimmed.isEmpty()) {
			return null;
		}
		for (int i = 0; i < trimmed.length(); i++) {
			char c = trimmed.charAt(i);
			if (c < '0' || c > '9') {
				return null;
			}
		}
		try {
			return Integer.valueOf(Integer.parseInt(trimmed));
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static boolean isAccepted(int eresult, int... acceptedEresults) {
		if (acceptedEresults == null || acceptedEresults.length == 0) {
			return eresult == 1;
		}
		for (int accepted : acceptedEresults) {
			if (eresult == accepted) {
				return true;
			}
		}
		return false;
	}

	private static SteamAuthException invalidProtobuf(Exception cause) {
		return new SteamAuthException(new AuthError(200, 1, "invalid protobuf response"), cause);
	}
}
