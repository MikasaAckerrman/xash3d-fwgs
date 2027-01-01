package su.xash.steam

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import su.xash.steam.SteamAuthModels.AllowedConfirmation
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Application-level Steam session: HTTP authentication, encrypted persistence, CM logon and
 * presence. Network and JavaSteam work happens on background threads; listeners are notified on
 * the main thread with immutable snapshots that never contain tokens or passwords.
 */
class SteamSession private constructor(context: Context) {
	enum class AuthStage {
		IDLE,
		QR_LOADING,
		QR_WAITING,
		CREDENTIALS_LOADING,
		GUARD_REQUIRED,
		POLLING
	}

	data class State(
		val authStage: AuthStage = AuthStage.IDLE,
		val authMethod: Int = AUTH_METHOD_NONE,
		val authBusy: Boolean = false,
		val accountName: String = "",
		val steamId64: Long = 0L,
		val qrUrl: String = "",
		val guardRequired: Boolean = false,
		val guardCodeType: Int = 0,
		val deviceConfirmation: Boolean = false,
		val authError: String = "",
		val statusText: String = "",
		val cmState: SteamCmClient.State = SteamCmClient.State.DISCONNECTED,
		val loggedOn: Boolean = false,
		val inGame: Boolean = false,
		val presenceText: String = "",
		val canRetry: Boolean = false,
		val storedSession: Boolean = false,
		val ready: Boolean = true
	) {
		override fun toString(): String =
			"State{authStage=$authStage, authMethod=$authMethod, cmState=$cmState, loggedOn=$loggedOn, steamId64=$steamId64, inGame=$inGame, hasQrUrl=${qrUrl.isNotEmpty()}, storedSession=$storedSession}"
	}

	interface Listener {
		fun onStateChanged(state: State)
	}

	private val appContext = context.applicationContext
	private val store = SteamStore(appContext)
	private val http = SteamAuthHttp()
	private val authExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
		Thread(runnable, "steam-auth").apply { isDaemon = true }
	}
	private val mainHandler = Handler(Looper.getMainLooper())
	private val listeners = CopyOnWriteArrayList<Listener>()
	private val stateLock = Any()

	@Volatile
	private var currentState = State(ready = false, statusText = "Loading Steam session...")

	// Auth flow state: touched only on authExecutor.
	private var authGeneration = 0L
	private var pollFuture: ScheduledFuture<*>? = null
	private var authIsQr = false
	private var authClientId = 0L
	private var authRequestId: ByteArray = ByteArray(0)
	private var authInterval = 5f
	private var authSteamId = 0L
	private var authAccount = ""
	private var authGuardType = 0
	private var authDeviceConfirmation = false

	// Pending session data until CM logon confirms the SteamID: authExecutor only.
	private var pendingAccountName = ""
	private var pendingRefreshToken = ""
	private var pendingGuardData = ""
	private var pendingAuthSteamId = 0L
	private var cmClient: SteamCmClient? = null
	private var presence: SteamPresence? = null

	init {
		authExecutor.execute { loadStoredSession() }
	}

	fun addListener(listener: Listener) {
		listeners.addIfAbsent(listener)
		mainHandler.post { listener.onStateChanged(currentState) }
	}

	fun removeListener(listener: Listener) {
		listeners.remove(listener)
	}

	fun getState(): State = currentState

	private fun updateState(transform: (State) -> State) {
		val snapshot: State
		synchronized(stateLock) {
			val next = transform(currentState)
			if (next == currentState) {
				return
			}
			currentState = next
			snapshot = next
		}
		Log.i(TAG, "state $snapshot")
		mainHandler.post {
			for (listener in listeners) {
				try {
					listener.onStateChanged(snapshot)
				} catch (_: Exception) {
				}
			}
		}
	}

	private fun loadStoredSession() {
		val payload = try {
			store.load()
		} catch (_: Exception) {
			null
		}
		if (payload == null) {
			updateState { it.copy(ready = true, storedSession = false, statusText = "") }
			return
		}
		pendingAccountName = payload.accountName
		pendingRefreshToken = payload.refreshToken
		pendingGuardData = payload.guardData
		pendingAuthSteamId = payload.steamId
		updateState {
			it.copy(
				ready = true,
				accountName = payload.accountName,
				steamId64 = payload.steamId,
				storedSession = true,
				statusText = "Connecting with saved Steam session...",
				authError = ""
			)
		}
		startCmConnection()
	}

	private fun startCmConnection() {
		val account = pendingAccountName
		val token = pendingRefreshToken
		if (account.isEmpty() || token.isEmpty()) {
			updateState {
				it.copy(authBusy = false, authError = "Missing Steam session data", statusText = "")
			}
			return
		}
		closeCmClientInternal()

		val listener = object : SteamCmClient.Listener {
			private var owner: SteamCmClient? = null

			fun bind(client: SteamCmClient) {
				owner = client
			}

			private fun isCurrent(): Boolean = cmClient === owner

			override fun onStateChanged(state: SteamCmClient.State) {
				authExecutor.execute {
					if (isCurrent()) {
						handleCmState(state)
					}
				}
			}

			override fun onLogonResult(result: SteamLogonResult) {
				authExecutor.execute {
					if (isCurrent()) {
						handleLogonResult(result)
					}
				}
			}

			override fun onLoggedOff(result: SteamLogonResult) {
				authExecutor.execute {
					if (isCurrent()) {
						handleLoggedOff(result)
					}
				}
			}

			override fun onDisconnected(userInitiated: Boolean) {
				authExecutor.execute {
					if (isCurrent()) {
						handleCmDisconnected()
					}
				}
			}

			override fun onReconnectScheduled(attempt: Int, delayMs: Long) {
				authExecutor.execute {
					if (isCurrent()) {
						handleReconnectScheduled(attempt, delayMs)
					}
				}
			}

			override fun onError(message: String) {
				authExecutor.execute {
					if (isCurrent()) {
						updateState { it.copy(authError = message, canRetry = true) }
					}
				}
			}
		}

		val client = SteamCmClient(listener)
		listener.bind(client)
		cmClient = client
		presence = SteamPresence(client)
		updateState {
			it.copy(
				authStage = AuthStage.IDLE,
				authMethod = AUTH_METHOD_NONE,
				authBusy = true,
				cmState = SteamCmClient.State.CONNECTING,
				loggedOn = false,
				inGame = false,
				presenceText = "",
				canRetry = false,
				authError = "",
				qrUrl = "",
				guardRequired = false,
				guardCodeType = 0,
				deviceConfirmation = false,
				statusText = "Connecting to Steam..."
			)
		}
		client.connect(account, token)
	}

	private fun handleCmState(state: SteamCmClient.State) {
		val loggedOn = state == SteamCmClient.State.LOGGED_ON
		updateState { old ->
			val status = when (state) {
				SteamCmClient.State.CONNECTING -> "Connecting to Steam..."
				SteamCmClient.State.CONNECTED -> "Connected; signing in..."
				SteamCmClient.State.LOGGING_ON -> "Signing in..."
				SteamCmClient.State.DISCONNECTED -> if (old.loggedOn) "Disconnected" else old.statusText
				else -> old.statusText
			}
			old.copy(
				cmState = state,
				loggedOn = loggedOn,
				inGame = if (loggedOn) old.inGame else false,
				presenceText = if (loggedOn) old.presenceText else "",
				statusText = status,
				authBusy = if (loggedOn) false else old.authBusy
			)
		}
	}

	private fun handleReconnectScheduled(attempt: Int, delayMs: Long) {
		val seconds = (delayMs / 1000L).coerceAtLeast(1L)
		updateState {
			it.copy(
				statusText = "Reconnecting to Steam in ${seconds}s (attempt $attempt)...",
				canRetry = false
			)
		}
	}

	private fun handleCmDisconnected() {
		updateState {
			it.copy(
				loggedOn = false,
				inGame = false,
				presenceText = ""
			)
		}
	}

	private fun handleLogonResult(result: SteamLogonResult) {
		if (result.isOk) {
			val steamId = result.steamId64
			val account = pendingAccountName
			val token = pendingRefreshToken
			val guardData = pendingGuardData
			val saved = if (steamId > 0L && account.isNotEmpty() && token.isNotEmpty()) {
				try {
					store.save(SteamStoreFormat.Payload(token, account, steamId, guardData))
				} catch (_: Exception) {
					false
				}
			} else {
				false
			}
			pendingAuthSteamId = steamId
			val online = try {
				presence?.setOnline() ?: false
			} catch (_: Exception) {
				false
			}
			Log.i(TAG, "cm logon ok steamId64=$steamId saved=$saved online=$online")
			updateState { old ->
				old.copy(
					authStage = AuthStage.IDLE,
					authMethod = AUTH_METHOD_NONE,
					authBusy = false,
					accountName = account,
					steamId64 = steamId,
					loggedOn = true,
					inGame = false,
					storedSession = saved || old.storedSession,
					statusText = if (saved) "Online" else "Online (session not saved)",
					authError = if (saved) "" else "Could not save Steam session",
					presenceText = if (online) "Online" else "Presence update failed",
					qrUrl = "",
					guardRequired = false,
					guardCodeType = 0,
					deviceConfirmation = false,
					canRetry = false
				)
			}
		} else {
			when (result.kind) {
				SteamLogonResult.Kind.TERMINAL -> {
					Log.w(TAG, "cm logon terminal eresult=${result.eresult}")
					clearStoredSessionInternal()
					closeCmClientInternal()
					updateState {
						it.copy(
							authStage = AuthStage.IDLE,
							authMethod = AUTH_METHOD_NONE,
							authBusy = false,
							cmState = SteamCmClient.State.DISCONNECTED,
							accountName = "",
							steamId64 = 0L,
							loggedOn = false,
							inGame = false,
							storedSession = false,
							presenceText = "",
							statusText = "Signed out",
							authError = "Steam login failed (EResult ${result.eresult}); sign in again",
							canRetry = false
						)
					}
				}
				SteamLogonResult.Kind.TRANSIENT -> {
					Log.w(TAG, "cm logon transient eresult=${result.eresult}")
					updateState {
						it.copy(
							loggedOn = false,
							inGame = false,
							presenceText = "",
							statusText = "Connection issue; reconnecting...",
							authError = "Steam connection failed (EResult ${result.eresult}); reconnecting",
							canRetry = false
						)
					}
				}
				else -> {
					Log.w(TAG, "cm logon failed eresult=${result.eresult}")
					updateState {
						it.copy(
							loggedOn = false,
							inGame = false,
							presenceText = "",
							statusText = "Sign-in failed",
							authError = "Steam login failed (EResult ${result.eresult})",
							canRetry = true
						)
					}
				}
			}
		}
	}

	private fun handleLoggedOff(result: SteamLogonResult) {
		Log.i(TAG, "cm logged off eresult=${result.eresult}")
		when (result.kind) {
			SteamLogonResult.Kind.TERMINAL -> {
				clearStoredSessionInternal()
				closeCmClientInternal()
				updateState {
					it.copy(
						authStage = AuthStage.IDLE,
						authMethod = AUTH_METHOD_NONE,
						authBusy = false,
						cmState = SteamCmClient.State.DISCONNECTED,
						accountName = "",
						steamId64 = 0L,
						loggedOn = false,
						inGame = false,
						storedSession = false,
						presenceText = "",
						statusText = "Signed out",
						authError = "Steam session ended (EResult ${result.eresult}); sign in again",
						canRetry = false
					)
				}
			}
			SteamLogonResult.Kind.TRANSIENT,
			SteamLogonResult.Kind.OK -> {
				updateState {
					it.copy(
						loggedOn = false,
						inGame = false,
						presenceText = "",
						statusText = "Connection issue; reconnecting...",
						authError = "Steam session ended (EResult ${result.eresult}); reconnecting",
						canRetry = false
					)
				}
			}
			else -> {
				updateState {
					it.copy(
						loggedOn = false,
						inGame = false,
						presenceText = "",
						statusText = "Signed out",
						authError = "Steam session ended (EResult ${result.eresult})",
						canRetry = true
					)
				}
			}
		}
	}

	private fun clearStoredSessionInternal() {
		try {
			store.clear()
		} catch (_: Exception) {
		}
		pendingAccountName = ""
		pendingRefreshToken = ""
		pendingGuardData = ""
		pendingAuthSteamId = 0L
	}

	private fun closeCmClientInternal() {
		val client = cmClient
		cmClient = null
		presence = null
		if (client != null) {
			try {
				client.close()
			} catch (_: Exception) {
			}
		}
	}

	// ---- HTTP authentication ----

	fun beginQr() {
		authExecutor.execute { beginQrInternal() }
	}

	private fun beginQrInternal() {
		if (!currentState.ready) {
			return
		}
		authGeneration++
		resetAuthContext()
		val generation = authGeneration
		authIsQr = true
		updateState {
			it.copy(
				authStage = AuthStage.QR_LOADING,
				authMethod = AUTH_METHOD_QR,
				authBusy = true,
				qrUrl = "",
				guardRequired = false,
				guardCodeType = 0,
				deviceConfirmation = false,
				authError = "",
				statusText = "Requesting QR code..."
			)
		}
		try {
			val start = http.beginQr(DEVICE_NAME)
			if (generation != authGeneration) {
				return
			}
			authClientId = start.clientId
			authRequestId = start.requestId
			authInterval = start.interval
			authSteamId = 0L
			updateState {
				it.copy(
					authStage = AuthStage.QR_WAITING,
					authBusy = true,
					qrUrl = start.challengeUrl,
					statusText = "Scan the QR code with Steam Mobile"
				)
			}
			schedulePoll(generation, start.interval)
		} catch (e: Exception) {
			handleAuthError(generation, e)
		}
	}

	fun beginCredentials(account: String, password: String) {
		val trimmedAccount = account.trim()
		if (trimmedAccount.isEmpty() || password.isEmpty()) {
			updateState { it.copy(authError = "Enter account name and password") }
			return
		}
		authExecutor.execute { beginCredentialsInternal(trimmedAccount, password) }
	}

	private fun beginCredentialsInternal(account: String, password: String) {
		if (!currentState.ready) {
			return
		}
		authGeneration++
		resetAuthContext()
		val generation = authGeneration
		authIsQr = false
		authAccount = account
		updateState {
			it.copy(
				authStage = AuthStage.CREDENTIALS_LOADING,
				authMethod = AUTH_METHOD_CREDENTIALS,
				authBusy = true,
				qrUrl = "",
				guardRequired = false,
				guardCodeType = 0,
				deviceConfirmation = false,
				authError = "",
				statusText = "Signing in to Steam..."
			)
		}
		try {
			val key = http.getPasswordRsaPublicKey(account)
			if (generation != authGeneration) {
				return
			}
			val encryptedPassword = SteamAuthHttp.encryptPassword(password, key)
			if (generation != authGeneration) {
				return
			}
			val start = http.beginCredentials(account, encryptedPassword, key.timestamp, "", DEVICE_NAME)
			if (generation != authGeneration) {
				return
			}
			authClientId = start.clientId
			authRequestId = start.requestId
			authInterval = start.interval
			authSteamId = start.steamId
			authGuardType = chooseGuardType(start.allowedConfirmations)
			authDeviceConfirmation = start.allowedConfirmations.any { it.type == CONFIRMATION_DEVICE }
			if (authGuardType != 0) {
				updateState {
					it.copy(
						authStage = AuthStage.GUARD_REQUIRED,
						authBusy = false,
						guardRequired = true,
						guardCodeType = authGuardType,
						deviceConfirmation = authDeviceConfirmation,
						statusText = "Enter Steam Guard code"
					)
				}
			} else {
				updateState {
					it.copy(
						authStage = AuthStage.POLLING,
						authBusy = true,
						guardRequired = false,
						guardCodeType = 0,
						deviceConfirmation = authDeviceConfirmation,
						statusText = if (authDeviceConfirmation) {
							"Confirm sign-in in Steam Mobile"
						} else {
							"Waiting for Steam confirmation"
						}
					)
				}
				schedulePoll(generation, start.interval)
			}
		} catch (e: Exception) {
			handleAuthError(generation, e)
		}
	}

	fun submitGuardCode(code: String) {
		val trimmed = code.trim()
		if (trimmed.isEmpty()) {
			updateState { it.copy(authError = "Enter Steam Guard code") }
			return
		}
		authExecutor.execute { submitGuardCodeInternal(trimmed) }
	}

	private fun submitGuardCodeInternal(code: String) {
		if (currentState.authStage != AuthStage.GUARD_REQUIRED
			|| authGuardType == 0 || authClientId == 0L) {
			return
		}
		val generation = authGeneration
		updateState {
			it.copy(
				authBusy = true,
				authError = "",
				statusText = "Checking Steam Guard code..."
			)
		}
		try {
			http.updateSteamGuardCode(authClientId, authSteamId, code, authGuardType)
			if (generation != authGeneration) {
				return
			}
			updateState {
				it.copy(
					authStage = AuthStage.POLLING,
					authBusy = true,
					guardRequired = false,
					guardCodeType = 0,
					statusText = if (authDeviceConfirmation) {
						"Confirm sign-in in Steam Mobile"
					} else {
						"Waiting for Steam confirmation"
					}
				)
			}
			schedulePoll(generation, authInterval)
		} catch (e: SteamAuthException) {
			if (generation != authGeneration) {
				return
			}
			if (e.eresult == 9) {
				handleAuthError(generation, e)
			} else {
				val message = safeAuthMessage(e)
				Log.w(TAG, "guard code error: $message")
				updateState {
					it.copy(
						authStage = AuthStage.GUARD_REQUIRED,
						authBusy = false,
						guardRequired = true,
						guardCodeType = authGuardType,
						authError = message,
						statusText = "Enter Steam Guard code"
					)
				}
			}
		} catch (e: Exception) {
			if (generation == authGeneration) {
				handleAuthError(generation, e)
			}
		}
	}

	private fun schedulePoll(generation: Long, intervalSeconds: Float) {
		cancelPoll()
		val delayMs = maxOf(1000L, (intervalSeconds * 1000f).toLong())
		pollFuture = authExecutor.schedule(
			{ runPoll(generation) },
			delayMs,
			TimeUnit.MILLISECONDS
		)
	}

	private fun runPoll(generation: Long) {
		if (generation != authGeneration) {
			return
		}
		val clientId = authClientId
		val requestId = authRequestId
		if (clientId == 0L || requestId.isEmpty()) {
			return
		}
		try {
			val result = http.pollAuthSessionStatus(clientId, requestId)
			if (generation != authGeneration) {
				return
			}
			if (result.newClientId != 0L) {
				authClientId = result.newClientId
			}
			if (result.newChallengeUrl.isNotEmpty()) {
				updateState {
					if (authIsQr) it.copy(qrUrl = result.newChallengeUrl) else it
				}
			}
			if (result.newGuardData.isNotEmpty()) {
				pendingGuardData = result.newGuardData
			}
			if (result.hasRefreshToken()) {
				finishAuth(generation, result)
				return
			}
			schedulePoll(generation, authInterval)
		} catch (e: SteamAuthException) {
			if (generation != authGeneration) {
				return
			}
			if (authIsQr && e.eresult == 9) {
				updateState {
					it.copy(
						authStage = AuthStage.QR_LOADING,
						authBusy = true,
						qrUrl = "",
						authError = "",
						statusText = "QR code expired; refreshing..."
					)
				}
				pollFuture = authExecutor.schedule(
					{
						if (generation == authGeneration) {
							beginQrInternal()
						}
					},
					1500L,
					TimeUnit.MILLISECONDS
				)
			} else {
				handleAuthError(generation, e)
			}
		} catch (e: Exception) {
			if (generation == authGeneration) {
				handleAuthError(generation, e)
			}
		}
	}

	private fun finishAuth(generation: Long, result: SteamAuthModels.AuthPollResult) {
		if (generation != authGeneration) {
			return
		}
		val account = result.accountName.trim().ifEmpty { authAccount }
		if (result.refreshToken.isEmpty() || account.isEmpty()) {
			handleAuthError(generation, IllegalStateException("incomplete auth response"))
			return
		}
		cancelPoll()
		authGeneration++
		pendingAccountName = account
		pendingRefreshToken = result.refreshToken
		pendingAuthSteamId = authSteamId
		if (result.newGuardData.isNotEmpty()) {
			pendingGuardData = result.newGuardData
		}
		var saved = false
		if (pendingAuthSteamId > 0L) {
			saved = try {
				store.save(
					SteamStoreFormat.Payload(
						pendingRefreshToken,
						pendingAccountName,
						pendingAuthSteamId,
						pendingGuardData
					)
				)
			} catch (_: Exception) {
				false
			}
		}
		Log.i(TAG, "http auth ok steamId64=$pendingAuthSteamId saved=$saved")
		updateState { old ->
			old.copy(
				authStage = AuthStage.IDLE,
				authMethod = AUTH_METHOD_NONE,
				authBusy = true,
				accountName = account,
				steamId64 = if (pendingAuthSteamId > 0L) pendingAuthSteamId else old.steamId64,
				storedSession = saved || old.storedSession,
				qrUrl = "",
				guardRequired = false,
				guardCodeType = 0,
				deviceConfirmation = false,
				authError = "",
				statusText = "Signing in to Steam...",
				canRetry = false
			)
		}
		startCmConnection()
	}

	private fun handleAuthError(generation: Long, error: Exception) {
		if (generation != authGeneration) {
			return
		}
		cancelPoll()
		val message = safeAuthMessage(error)
		Log.w(TAG, "auth error: $message")
		updateState {
			it.copy(
				authStage = AuthStage.IDLE,
				authBusy = false,
				qrUrl = "",
				guardRequired = false,
				guardCodeType = 0,
				deviceConfirmation = false,
				authError = message
			)
		}
	}

	private fun safeAuthMessage(error: Exception): String {
		return when (error) {
			is SteamAuthException -> when (error.eresult) {
				5 -> "Steam rejected the account name or password (EResult 5)"
				9 -> "Steam auth session expired (EResult 9)"
				18 -> "Steam account not found (EResult 18)"
				27 -> "Steam login expired (EResult 27)"
				29 -> "Steam request already processed (EResult 29)"
				84 -> "Too many Steam login attempts; try again later (EResult 84)"
				else -> error.message ?: "Steam auth error (HTTP ${error.httpStatus})"
			}
			is IllegalArgumentException -> error.message ?: "Invalid input"
			else -> "Steam auth failed: ${error.javaClass.simpleName}"
		}
	}

	private fun chooseGuardType(confirmations: List<AllowedConfirmation>): Int {
		if (confirmations.any { it.type == GUARD_TYPE_DEVICE }) {
			return GUARD_TYPE_DEVICE
		}
		if (confirmations.any { it.type == GUARD_TYPE_EMAIL }) {
			return GUARD_TYPE_EMAIL
		}
		return 0
	}

	private fun cancelPoll() {
		pollFuture?.cancel(false)
		pollFuture = null
	}

	private fun resetAuthContext() {
		cancelPoll()
		authIsQr = false
		authClientId = 0L
		authRequestId = ByteArray(0)
		authInterval = 5f
		authSteamId = 0L
		authAccount = ""
		authGuardType = 0
		authDeviceConfirmation = false
	}

	fun cancelAuthFlow() {
		authExecutor.execute {
			if (currentState.loggedOn || currentState.authStage == AuthStage.IDLE) {
				return@execute
			}
			authGeneration++
			resetAuthContext()
			updateState {
				it.copy(
					authStage = AuthStage.IDLE,
					authMethod = AUTH_METHOD_NONE,
					authBusy = false,
					qrUrl = "",
					guardRequired = false,
					guardCodeType = 0,
					deviceConfirmation = false,
					authError = ""
				)
			}
		}
	}

	// ---- CM retry, presence, logout ----

	fun retryConnection() {
		authExecutor.execute {
			val client = cmClient
			if (client != null) {
				client.retry()
				updateState {
					it.copy(
						authError = "",
						statusText = "Connecting to Steam...",
						canRetry = false
					)
				}
			} else if (pendingRefreshToken.isNotEmpty() && pendingAccountName.isNotEmpty()) {
				startCmConnection()
			}
		}
	}

	fun setInGame() {
		authExecutor.execute {
			if (!currentState.loggedOn) {
				return@execute
			}
			val ok = try {
				presence?.setInGame(APP_ID_CS16, android.os.Process.myPid()) ?: false
			} catch (_: Exception) {
				false
			}
			Log.i(TAG, "presence setInGame ok=$ok")
			updateState {
				it.copy(
					inGame = ok,
					presenceText = if (ok) "In game: Counter-Strike (appid 10)" else "Presence update failed",
					authError = if (ok) it.authError else "Presence update failed"
				)
			}
		}
	}

	fun clearGame() {
		authExecutor.execute {
			if (!currentState.loggedOn) {
				return@execute
			}
			val ok = try {
				presence?.clearGame() ?: false
			} catch (_: Exception) {
				false
			}
			Log.i(TAG, "presence clearGame ok=$ok")
			updateState {
				it.copy(
					inGame = false,
					presenceText = if (ok) "Online" else "Presence update failed",
					authError = if (ok) it.authError else "Presence update failed"
				)
			}
		}
	}

	fun logout() {
		authExecutor.execute {
			authGeneration++
			resetAuthContext()
			closeCmClientInternal()
			clearStoredSessionInternal()
			pendingAccountName = ""
			Log.i(TAG, "logged out")
			updateState { State(ready = true) }
		}
	}

	companion object {
		private const val TAG = "SteamSession"
		private const val DEVICE_NAME = "Android"
		const val AUTH_METHOD_NONE = 0
		const val AUTH_METHOD_QR = 1
		const val AUTH_METHOD_CREDENTIALS = 2
		const val GUARD_TYPE_EMAIL = 2
		const val GUARD_TYPE_DEVICE = 3
		const val CONFIRMATION_DEVICE = 4
		const val APP_ID_CS16 = 10

		@Volatile
		private var instance: SteamSession? = null

		fun getInstance(context: Context): SteamSession {
			synchronized(this) {
				return instance ?: SteamSession(context.applicationContext).also { instance = it }
			}
		}
	}
}
