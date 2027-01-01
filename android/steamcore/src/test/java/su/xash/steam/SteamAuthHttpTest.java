package su.xash.steam;

import com.google.protobuf.ByteString;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import in.dragonbra.javasteam.protobufs.steamclient.Enums;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaQR_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaQR_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthTokenPlatformType;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import su.xash.steam.SteamAuthModels.AuthPollResult;
import su.xash.steam.SteamAuthModels.AuthSessionStart;
import su.xash.steam.SteamAuthModels.RsaKey;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SteamAuthHttpTest {
	private HttpServer server;
	private ExecutorService executor;
	private String baseUrl;
	private BlockingQueue<ResponseSpec> responses;
	private List<RecordedRequest> requests;

	@Before
	public void setUp() throws Exception {
		responses = new LinkedBlockingQueue<>();
		requests = new CopyOnWriteArrayList<>();
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		executor = Executors.newCachedThreadPool();
		server.setExecutor(executor);
		server.createContext("/", this::handle);
		server.start();
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@After
	public void tearDown() {
		server.stop(0);
		executor.shutdownNow();
	}

	private SteamAuthHttp http(long timeoutMs) {
		return new SteamAuthHttp(baseUrl, timeoutMs);
	}

	private void handle(HttpExchange exchange) throws IOException {
		RecordedRequest recorded = new RecordedRequest();
		recorded.method = exchange.getRequestMethod();
		recorded.path = exchange.getRequestURI().getPath();
		recorded.rawQuery = exchange.getRequestURI().getRawQuery();
		recorded.headers = new LinkedHashMap<>();
		exchange.getRequestHeaders().forEach((name, values) ->
			recorded.headers.put(name.toLowerCase(java.util.Locale.ROOT), values));
		recorded.body = exchange.getRequestBody().readAllBytes();
		requests.add(recorded);
		ResponseSpec spec = responses.poll();
		if (spec == null) {
			spec = new ResponseSpec(500, new LinkedHashMap<>(), new byte[0], 0);
		}
		if (spec.delayMs > 0) {
			try {
				Thread.sleep(spec.delayMs);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		for (Map.Entry<String, String> header : spec.headers.entrySet()) {
			exchange.getResponseHeaders().add(header.getKey(), header.getValue());
		}
		if (spec.body.length == 0) {
			exchange.sendResponseHeaders(spec.status, -1);
		} else {
			exchange.sendResponseHeaders(spec.status, spec.body.length);
		}
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(spec.body);
		}
	}

	private void enqueue(int status, String eresult, byte[] body) {
		Map<String, String> headers = new LinkedHashMap<>();
		if (eresult != null) {
			headers.put("X-eresult", eresult);
		}
		responses.add(new ResponseSpec(status, headers, body, 0));
	}

	private void enqueueOk(byte[] body) {
		enqueue(200, "1", body);
	}

	private RecordedRequest singleRequest() {
		assertEquals("expected exactly one request", 1, requests.size());
		return requests.get(0);
	}

	private static void assertOnlyProtobufFormField(RecordedRequest request) {
		String body = new String(request.body, StandardCharsets.UTF_8);
		String[] pairs = body.isEmpty() ? new String[0] : body.split("&");
		assertEquals("form must contain exactly one field", 1, pairs.length);
		assertTrue(pairs[0].startsWith("input_protobuf_encoded="));
		assertNull(request.formValue("account_name"));
		assertNull(request.formValue("encrypted_password"));
		assertNull(request.formValue("device_details"));
	}

	private static byte[] protobufFormValue(RecordedRequest request) {
		String value = request.formValue("input_protobuf_encoded");
		assertTrue(value != null && !value.isEmpty());
		return Base64.getDecoder().decode(value);
	}

	private static RsaKey testRsaKey() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair pair = generator.generateKeyPair();
		RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
		return new RsaKey(publicKey.getModulus(), publicKey.getPublicExponent(), 1700000000123L);
	}

	@Test
	public void beginQrSendsSingleProtobufFormFieldAndParsesResponse() throws Exception {
		CAuthentication_BeginAuthSessionViaQR_Response response =
			CAuthentication_BeginAuthSessionViaQR_Response.newBuilder()
				.setClientId(123456789L)
				.setChallengeUrl("https://s.team/q/1/challenge-secret")
				.setRequestId(ByteString.copyFrom(new byte[]{1, 2, 3, 4}))
				.setInterval(5.0f)
				.addAllowedConfirmations(CAuthentication_AllowedConfirmation.newBuilder()
					.setConfirmationType(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation)
					.setAssociatedMessage("confirm in mobile"))
				.setVersion(1)
				.build();
		enqueueOk(response.toByteArray());

		AuthSessionStart start = http(2000).beginQr();

		assertEquals(123456789L, start.getClientId());
		assertEquals("https://s.team/q/1/challenge-secret", start.getChallengeUrl());
		assertEquals(5.0f, start.getInterval(), 0.001f);
		assertEquals(1, start.getVersion());
		assertEquals(0L, start.getSteamId());
		assertTrue(java.util.Arrays.equals(new byte[]{1, 2, 3, 4}, start.getRequestId()));
		assertEquals(1, start.getAllowedConfirmations().size());
		assertEquals(4, start.getAllowedConfirmations().get(0).getType());
		assertFalse(start.toString().contains("challenge-secret"));

		RecordedRequest request = singleRequest();
		assertEquals("POST", request.method);
		assertEquals("/IAuthenticationService/BeginAuthSessionViaQR/v1/", request.path);
		assertOnlyProtobufFormField(request);
		CAuthentication_BeginAuthSessionViaQR_Request parsed =
			CAuthentication_BeginAuthSessionViaQR_Request.parseFrom(protobufFormValue(request));
		assertEquals("Android", parsed.getDeviceFriendlyName());
		assertEquals(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient,
			parsed.getPlatformType());
		assertEquals(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient,
			parsed.getDeviceDetails().getPlatformType());
		assertEquals(-500, parsed.getDeviceDetails().getOsType());
		assertEquals("Client", parsed.getWebsiteId());
	}

	@Test
	public void pollParsesPendingAndSuccessAndUsesUpdatedClientId() throws Exception {
		SteamAuthHttp http = http(2000);
		CAuthentication_PollAuthSessionStatus_Response pending =
			CAuthentication_PollAuthSessionStatus_Response.newBuilder()
				.setHadRemoteInteraction(false)
				.build();
		enqueueOk(pending.toByteArray());

		AuthPollResult pendingResult = http.pollAuthSessionStatus(10L, new byte[]{9, 8});
		assertFalse(pendingResult.hasRefreshToken());
		assertEquals("", pendingResult.getNewChallengeUrl());
		assertFalse(pendingResult.isHadRemoteInteraction());
		RecordedRequest pollRequest = singleRequest();
		assertEquals("POST", pollRequest.method);
		assertEquals("/IAuthenticationService/PollAuthSessionStatus/v1/", pollRequest.path);
		assertOnlyProtobufFormField(pollRequest);
		CAuthentication_PollAuthSessionStatus_Request request =
			CAuthentication_PollAuthSessionStatus_Request.parseFrom(
				protobufFormValue(pollRequest));
		assertEquals(10L, request.getClientId());
		assertTrue(java.util.Arrays.equals(new byte[]{9, 8}, request.getRequestId().toByteArray()));

		requests.clear();
		CAuthentication_PollAuthSessionStatus_Response success =
			CAuthentication_PollAuthSessionStatus_Response.newBuilder()
				.setNewClientId(777L)
				.setNewChallengeUrl("https://s.team/q/2/new-challenge")
				.setRefreshToken("refresh-secret-value")
				.setAccessToken("access-secret-value")
				.setAccountName("account-secret")
				.setNewGuardData("guard-secret-value")
				.setHadRemoteInteraction(true)
				.build();
		enqueueOk(success.toByteArray());

		AuthPollResult result = http.pollAuthSessionStatus(10L, new byte[]{9, 8});
		assertEquals(777L, result.getNewClientId());
		assertEquals("https://s.team/q/2/new-challenge", result.getNewChallengeUrl());
		assertEquals("refresh-secret-value", result.getRefreshToken());
		assertEquals("access-secret-value", result.getAccessToken());
		assertEquals("account-secret", result.getAccountName());
		assertEquals("guard-secret-value", result.getNewGuardData());
		assertTrue(result.isHadRemoteInteraction());
		assertTrue(result.hasRefreshToken());
		String text = result.toString();
		for (String secret : new String[]{"refresh-secret-value", "access-secret-value",
			"guard-secret-value", "new-challenge", "account-secret"}) {
			assertFalse("toString leaked " + secret, text.contains(secret));
		}

		requests.clear();
		enqueueOk(pending.toByteArray());
		http.pollAuthSessionStatus(result.getNewClientId(), new byte[]{7});
		CAuthentication_PollAuthSessionStatus_Request updated =
			CAuthentication_PollAuthSessionStatus_Request.parseFrom(
				protobufFormValue(singleRequest()));
		assertEquals(777L, updated.getClientId());
	}

	@Test
	public void pollEresult9IsReportedAsSteamAuthException() {
		enqueue(200, "9", new byte[0]);
		try {
			http(2000).pollAuthSessionStatus(1L, new byte[]{1});
			fail("expected SteamAuthException");
		} catch (SteamAuthException e) {
			assertEquals(200, e.getHttpStatus());
			assertEquals(Integer.valueOf(9), e.getEresult());
			assertTrue(e.getMessage().contains("X-eresult=9"));
		}
	}

	@Test
	public void rsaGetUsesQueryAndParsesJson() throws Exception {
		String modulusHex = "c1a2b3d4e5f60718293a4b5c6d7e8f90";
		enqueue(200, "1", ("{\"response\":{\"publickey_mod\":\"" + modulusHex
			+ "\",\"publickey_exp\":\"010001\",\"timestamp\":1364232800000}}")
			.getBytes(StandardCharsets.UTF_8));

		RsaKey key = http(2000).getPasswordRsaPublicKey("acct name+@example.com");
		assertEquals(new BigInteger(modulusHex, 16), key.getModulus());
		assertEquals(BigInteger.valueOf(65537), key.getExponent());
		assertEquals(1364232800000L, key.getTimestamp());

		RecordedRequest request = singleRequest();
		assertEquals("GET", request.method);
		assertEquals("/IAuthenticationService/GetPasswordRSAPublicKey/v1/", request.path);
		assertEquals("acct name+@example.com", request.queryValue("account_name"));
	}

	@Test
	public void credentialsRequestUsesExactProtobufAndDropLastBase64() throws Exception {
		RsaKey key = testRsaKey();
		String encryptedPassword = SteamAuthHttp.encryptPassword("sample-password", key);
		assertEquals(343, encryptedPassword.length());
		assertTrue(encryptedPassword.endsWith("="));
		assertFalse(encryptedPassword.endsWith("=="));

		CAuthentication_BeginAuthSessionViaCredentials_Response response =
			CAuthentication_BeginAuthSessionViaCredentials_Response.newBuilder()
				.setClientId(555L)
				.setRequestId(ByteString.copyFrom(new byte[]{5, 6}))
				.setInterval(5.0f)
				.addAllowedConfirmations(CAuthentication_AllowedConfirmation.newBuilder()
					.setConfirmationType(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode))
				.setSteamid(76561198000000000L)
				.build();
		enqueueOk(response.toByteArray());

		AuthSessionStart start = http(2000).beginCredentials(
			"account_name", encryptedPassword, 1700000000123L, "guard-data-value",
			"AndroidDevice");
		assertEquals(555L, start.getClientId());
		assertEquals(76561198000000000L, start.getSteamId());
		assertEquals(1, start.getAllowedConfirmations().size());
		assertEquals("", start.getChallengeUrl());

		RecordedRequest request = singleRequest();
		assertEquals("POST", request.method);
		assertEquals("/IAuthenticationService/BeginAuthSessionViaCredentials/v1/", request.path);
		assertOnlyProtobufFormField(request);
		CAuthentication_BeginAuthSessionViaCredentials_Request parsed =
			CAuthentication_BeginAuthSessionViaCredentials_Request.parseFrom(
				protobufFormValue(request));
		assertEquals("AndroidDevice", parsed.getDeviceFriendlyName());
		assertEquals("account_name", parsed.getAccountName());
		assertEquals(encryptedPassword, parsed.getEncryptedPassword());
		assertTrue(parsed.getRememberLogin());
		assertEquals(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient,
			parsed.getPlatformType());
		assertEquals(Enums.ESessionPersistence.k_ESessionPersistence_Persistent,
			parsed.getPersistence());
		assertEquals("Client", parsed.getWebsiteId());
		assertEquals(-500, parsed.getDeviceDetails().getOsType());
		assertEquals(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient,
			parsed.getDeviceDetails().getPlatformType());
		assertEquals("guard-data-value", parsed.getGuardData());
		assertEquals(2, parsed.getQosLevel());

		requests.clear();
		enqueueOk(response.toByteArray());
		http(2000).beginCredentials("account_name", encryptedPassword, 1700000000123L, null);
		CAuthentication_BeginAuthSessionViaCredentials_Request noGuard =
			CAuthentication_BeginAuthSessionViaCredentials_Request.parseFrom(
				protobufFormValue(singleRequest()));
		assertFalse(noGuard.hasGuardData());
	}

	@Test
	public void guardUpdateSendsProtobufAndAcceptsDuplicateRequest() throws Exception {
		SteamAuthHttp http = http(2000);
		enqueueOk(new byte[0]);
		http.updateSteamGuardCode(42L, 76561198000000000L, "ABCDE", 2);
		RecordedRequest request = singleRequest();
		assertEquals("POST", request.method);
		assertEquals("/IAuthenticationService/UpdateAuthSessionWithSteamGuardCode/v1/",
			request.path);
		assertOnlyProtobufFormField(request);
		CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request parsed =
			CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request.parseFrom(
				protobufFormValue(request));
		assertEquals(42L, parsed.getClientId());
		assertEquals(76561198000000000L, parsed.getSteamid());
		assertEquals("ABCDE", parsed.getCode());
		assertEquals(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode,
			parsed.getCodeType());

		requests.clear();
		enqueue(200, "29", new byte[0]);
		http.updateSteamGuardCode(42L, 76561198000000000L, "XYZ", 3);
		CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request duplicate =
			CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request.parseFrom(
				protobufFormValue(singleRequest()));
		assertEquals(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode,
			duplicate.getCodeType());
		assertEquals("XYZ", duplicate.getCode());

		requests.clear();
		enqueue(200, "5", new byte[0]);
		try {
			http.updateSteamGuardCode(42L, 76561198000000000L, "ABCDE", 2);
			fail("expected SteamAuthException");
		} catch (SteamAuthException e) {
			assertEquals(Integer.valueOf(5), e.getEresult());
			assertFalse(e.getMessage().contains("ABCDE"));
		}

		requests.clear();
		for (int unsupported : new int[] {0, 1, 4, 5, 6, 7, 99}) {
			try {
				http.updateSteamGuardCode(42L, 76561198000000000L, "ABCDE", unsupported);
				fail("expected IllegalArgumentException for guardType " + unsupported);
			} catch (IllegalArgumentException e) {
				assertFalse(e.getMessage() == null);
			}
		}
		assertTrue(requests.isEmpty());
	}

	@Test
	public void xEresultIsMandatoryAndValidated() throws Exception {
		byte[] successBody = CAuthentication_BeginAuthSessionViaQR_Response.newBuilder()
			.setClientId(1L).setChallengeUrl("https://s.team/q/1/x").build().toByteArray();

		enqueue(200, null, successBody);
		try {
			http(2000).beginQr();
			fail("expected missing X-eresult to fail");
		} catch (SteamAuthException e) {
			assertEquals(200, e.getHttpStatus());
			assertNull(e.getEresult());
			assertTrue(e.getMessage().contains("missing X-eresult"));
		}

		requests.clear();
		enqueue(200, "abc", successBody);
		try {
			http(2000).beginQr();
			fail("expected invalid X-eresult to fail");
		} catch (SteamAuthException e) {
			assertEquals(200, e.getHttpStatus());
			assertNull(e.getEresult());
			assertTrue(e.getMessage().contains("invalid X-eresult"));
		}

		requests.clear();
		enqueue(200, "2", "TOP_SECRET_BODY".getBytes(StandardCharsets.UTF_8));
		try {
			http(2000).beginQr();
			fail("expected non-1 X-eresult to fail");
		} catch (SteamAuthException e) {
			assertEquals(Integer.valueOf(2), e.getEresult());
			assertFalse(e.getMessage().contains("TOP_SECRET_BODY"));
		}

		requests.clear();
		enqueue(500, "2", "TOKEN_SHOULD_NOT_LEAK".getBytes(StandardCharsets.UTF_8));
		try {
			http(2000).beginQr();
			fail("expected HTTP 500 to fail");
		} catch (SteamAuthException e) {
			assertEquals(500, e.getHttpStatus());
			assertEquals(Integer.valueOf(2), e.getEresult());
			assertFalse(e.getMessage().contains("TOKEN_SHOULD_NOT_LEAK"));
		}
	}

	@Test
	public void redirectsAreNotFollowed() throws Exception {
		Map<String, String> headers = new LinkedHashMap<>();
		headers.put("Location", baseUrl + "/IAuthenticationService/Another/v1/");
		responses.add(new ResponseSpec(302, headers, new byte[0], 0));
		try {
			http(2000).beginQr();
			fail("expected redirect to fail");
		} catch (SteamAuthException e) {
			assertEquals(302, e.getHttpStatus());
			assertEquals(1, requests.size());
		}
	}

	@Test
	public void timeoutProducesSafeError() throws Exception {
		Map<String, String> headers = new LinkedHashMap<>();
		headers.put("X-eresult", "1");
		responses.add(new ResponseSpec(200, headers, new byte[0], 600));
		long started = System.nanoTime();
		try {
			http(150).beginQr();
			fail("expected timeout");
		} catch (SteamAuthException e) {
			assertEquals(-1, e.getHttpStatus());
			assertNull(e.getEresult());
			assertTrue(e.getMessage().contains("network error"));
			assertFalse(e.getMessage().contains("TOP_SECRET"));
		}
		long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
		assertTrue("timeout took too long: " + elapsedMs, elapsedMs < 550);
	}

	@Test
	public void credentialsFailureDoesNotLeakSecrets() throws Exception {
		RsaKey key = testRsaKey();
		String encrypted = SteamAuthHttp.encryptPassword("sample-password-secret", key);
		enqueue(200, "5", "BODY_SECRET_TOKEN".getBytes(StandardCharsets.UTF_8));
		try {
			http(2000).beginCredentials("account_secret", encrypted, 1L, "guard-secret-value");
			fail("expected SteamAuthException");
		} catch (SteamAuthException e) {
			assertEquals(Integer.valueOf(5), e.getEresult());
			String text = e.getMessage() + " " + e.toString();
			assertFalse(text.contains(encrypted));
			assertFalse(text.contains("sample-password-secret"));
			assertFalse(text.contains("guard-secret-value"));
			assertFalse(text.contains("account_secret"));
			assertFalse(text.contains("BODY_SECRET_TOKEN"));
		}
	}

	@Test
	public void invalidRsaJsonIsRejectedWithoutLeakingBody() {
		enqueue(200, "1", "TOP_SECRET_BODY".getBytes(StandardCharsets.UTF_8));
		try {
			http(2000).getPasswordRsaPublicKey("acct");
			fail("expected invalid JSON to fail");
		} catch (SteamAuthException e) {
			assertEquals(200, e.getHttpStatus());
			assertTrue(e.getMessage().contains("invalid RSA JSON"));
			assertFalse(e.getMessage().contains("TOP_SECRET_BODY"));
		}
	}

	private static final class ResponseSpec {
		final int status;
		final Map<String, String> headers;
		final byte[] body;
		final long delayMs;

		ResponseSpec(int status, Map<String, String> headers, byte[] body, long delayMs) {
			this.status = status;
			this.headers = headers;
			this.body = body;
			this.delayMs = delayMs;
		}
	}

	private static final class RecordedRequest {
		String method;
		String path;
		String rawQuery;
		Map<String, List<String>> headers;
		byte[] body;

		String header(String name) {
			List<String> values = headers.get(name.toLowerCase(java.util.Locale.ROOT));
			return values != null && !values.isEmpty() ? values.get(0) : null;
		}

		String rawQueryValue(String name) {
			if (rawQuery == null || rawQuery.isEmpty()) {
				return null;
			}
			for (String pair : rawQuery.split("&")) {
				int index = pair.indexOf('=');
				String key = index >= 0 ? pair.substring(0, index) : pair;
				if (name.equals(URLDecoder.decode(key, StandardCharsets.UTF_8))) {
					return index >= 0
						? URLDecoder.decode(pair.substring(index + 1), StandardCharsets.UTF_8)
						: "";
				}
			}
			return null;
		}

		String queryValue(String name) {
			return rawQueryValue(name);
		}

		String formValue(String name) {
			String text = new String(body, StandardCharsets.UTF_8);
			for (String pair : text.split("&")) {
				int index = pair.indexOf('=');
				String key = index >= 0 ? pair.substring(0, index) : pair;
				if (name.equals(URLDecoder.decode(key, StandardCharsets.UTF_8))) {
					return index >= 0
						? URLDecoder.decode(pair.substring(index + 1), StandardCharsets.UTF_8)
						: "";
				}
			}
			return null;
		}
	}
}
