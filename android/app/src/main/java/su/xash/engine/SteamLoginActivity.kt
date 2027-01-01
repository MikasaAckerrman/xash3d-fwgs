package su.xash.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import su.xash.engine.databinding.ActivitySteamLoginBinding
import su.xash.steam.SteamCmClient
import su.xash.steam.SteamSession

class SteamLoginActivity : AppCompatActivity() {
	private lateinit var binding: ActivitySteamLoginBinding
	private lateinit var session: SteamSession
	private var showCredentials = false
	private var lastQrUrl = ""
	private var autoQrStarted = false

	private val listener = object : SteamSession.Listener {
		override fun onStateChanged(state: SteamSession.State) {
			render(state)
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
		binding = ActivitySteamLoginBinding.inflate(layoutInflater)
		setContentView(binding.root)
		session = SteamSession.getInstance(applicationContext)
		setupListeners()
	}

	override fun onStart() {
		super.onStart()
		session.addListener(listener)
		render(session.getState())
	}

	override fun onStop() {
		super.onStop()
		session.removeListener(listener)
		binding.steamPasswordInput.text.clear()
		binding.steamGuardInput.text.clear()
	}

	override fun onDestroy() {
		super.onDestroy()
		if (isFinishing) {
			session.cancelAuthFlow()
		}
	}

	private fun setupListeners() {
		binding.steamBackButton.setOnClickListener { finish() }
		binding.steamModeQrButton.setOnClickListener {
			showCredentials = false
			val state = session.getState()
			if (state.ready && !state.loggedOn && !state.storedSession) {
				if (state.authMethod == SteamSession.AUTH_METHOD_CREDENTIALS
					&& state.authStage != SteamSession.AuthStage.IDLE) {
					session.cancelAuthFlow()
					session.beginQr()
				} else if (state.authStage == SteamSession.AuthStage.IDLE
					&& !state.authBusy) {
					session.beginQr()
				} else {
					render(state)
				}
			}
		}
		binding.steamModeCredentialsButton.setOnClickListener {
			showCredentials = true
			val state = session.getState()
			if (!state.loggedOn && state.authMethod == SteamSession.AUTH_METHOD_QR
				&& state.authStage != SteamSession.AuthStage.IDLE) {
				session.cancelAuthFlow()
			} else {
				render(state)
			}
		}
		binding.steamQrRefreshButton.setOnClickListener {
			session.cancelAuthFlow()
			session.beginQr()
		}
		binding.steamCredentialButton.setOnClickListener {
			val account = binding.steamAccountInput.text.toString().trim()
			val password = binding.steamPasswordInput.text.toString()
			session.beginCredentials(account, password)
			if (account.isNotEmpty() && password.isNotEmpty()) {
				binding.steamPasswordInput.text.clear()
			}
		}
		binding.steamGuardButton.setOnClickListener {
			val code = binding.steamGuardInput.text.toString().trim()
			session.submitGuardCode(code)
			if (code.isNotEmpty()) {
				binding.steamGuardInput.text.clear()
			}
		}
		binding.steamInGameButton.setOnClickListener { session.setInGame() }
		binding.steamClearGameButton.setOnClickListener { session.clearGame() }
		binding.steamRetryButton.setOnClickListener { session.retryConnection() }
		binding.steamLogoutButton.setOnClickListener { session.logout() }
	}

	private fun render(state: SteamSession.State) {
		if (state.authMethod == SteamSession.AUTH_METHOD_QR
			&& (state.authStage == SteamSession.AuthStage.QR_LOADING
				|| state.authStage == SteamSession.AuthStage.QR_WAITING
				|| (state.authStage == SteamSession.AuthStage.POLLING && state.qrUrl.isNotEmpty()))) {
			showCredentials = false
		} else if (state.authMethod == SteamSession.AUTH_METHOD_CREDENTIALS
			&& (state.authStage == SteamSession.AuthStage.CREDENTIALS_LOADING
				|| state.authStage == SteamSession.AuthStage.GUARD_REQUIRED
				|| (state.authStage == SteamSession.AuthStage.POLLING
					&& state.qrUrl.isEmpty()))) {
			showCredentials = true
		}

		val inCmSession = state.cmState != SteamCmClient.State.DISCONNECTED
			&& state.cmState != SteamCmClient.State.CLOSED
			&& state.cmState != SteamCmClient.State.FAILED
		val identityVisible = state.loggedOn || state.storedSession || state.canRetry
			|| state.cmState == SteamCmClient.State.RECONNECT_WAIT || inCmSession
		val loginVisible = state.ready && !identityVisible
		binding.steamIdentitySection.visibility = if (identityVisible) View.VISIBLE else View.GONE
		binding.steamLoginSection.visibility = if (loginVisible) View.VISIBLE else View.GONE

		binding.steamStatusText.text = state.statusText
		binding.steamStatusText.visibility = if (state.statusText.isEmpty()) View.GONE else View.VISIBLE
		binding.steamErrorText.text = state.authError
		binding.steamErrorText.visibility = if (state.authError.isEmpty()) View.GONE else View.VISIBLE

		val authLoading = state.authStage == SteamSession.AuthStage.QR_LOADING
			|| state.authStage == SteamSession.AuthStage.CREDENTIALS_LOADING
			|| (state.authBusy && state.authStage != SteamSession.AuthStage.QR_WAITING
				&& state.authStage != SteamSession.AuthStage.POLLING)
		val busy = !state.ready || authLoading
			|| state.cmState == SteamCmClient.State.CONNECTING
			|| state.cmState == SteamCmClient.State.CONNECTED
			|| state.cmState == SteamCmClient.State.LOGGING_ON
			|| state.cmState == SteamCmClient.State.RECONNECT_WAIT
		binding.steamProgress.visibility = if (busy) View.VISIBLE else View.GONE

		renderIdentity(state, identityVisible)
		if (loginVisible) {
			renderLogin(state)
			if (!autoQrStarted && state.ready && !state.authBusy && state.authError.isEmpty()
				&& state.authStage == SteamSession.AuthStage.IDLE && !showCredentials) {
				autoQrStarted = true
				session.beginQr()
			}
		}
	}

	private fun renderIdentity(state: SteamSession.State, visible: Boolean) {
		if (!visible) {
			return
		}
		binding.steamIdentityText.text = when {
			state.steamId64 > 0L && state.accountName.isNotEmpty() ->
				getString(R.string.steam_identity_both, state.accountName, state.steamId64)
			state.steamId64 > 0L -> getString(R.string.steam_identity_id, state.steamId64)
			state.accountName.isNotEmpty() -> state.accountName
			else -> ""
		}
		binding.steamPresenceText.text = state.presenceText
		binding.steamPresenceText.visibility =
			if (state.presenceText.isEmpty()) View.GONE else View.VISIBLE
		binding.steamInGameButton.isEnabled = state.loggedOn
		binding.steamClearGameButton.isEnabled = state.loggedOn && state.inGame
		binding.steamRetryButton.visibility =
			if (state.canRetry && !state.loggedOn) View.VISIBLE else View.GONE
		binding.steamLogoutButton.visibility = View.VISIBLE
	}

	private fun renderLogin(state: SteamSession.State) {
		binding.steamModeQrButton.isEnabled = state.ready
		binding.steamModeCredentialsButton.isEnabled = state.ready
		binding.steamQrSection.visibility =
			if (showCredentials) View.GONE else View.VISIBLE
		binding.steamCredentialsSection.visibility =
			if (showCredentials) View.VISIBLE else View.GONE

		val qr = state.qrUrl
		if (qr.isEmpty()) {
			if (lastQrUrl.isNotEmpty()) {
				lastQrUrl = ""
				binding.steamQrImage.setImageBitmap(null)
			}
			binding.steamQrUrl.text = ""
		} else if (qr != lastQrUrl) {
			lastQrUrl = qr
			binding.steamQrImage.setImageBitmap(createQrBitmap(qr))
			binding.steamQrUrl.text = getString(R.string.steam_qr_url_label, qr)
		}
		binding.steamQrRefreshButton.isEnabled =
			state.ready && state.authStage != SteamSession.AuthStage.QR_LOADING

		val credentialsIdle = !state.authBusy && state.authStage == SteamSession.AuthStage.IDLE
		binding.steamAccountInput.isEnabled = credentialsIdle
		binding.steamPasswordInput.isEnabled = credentialsIdle
		binding.steamCredentialButton.isEnabled = credentialsIdle

		val guardVisible = state.guardRequired &&
			state.authStage == SteamSession.AuthStage.GUARD_REQUIRED
		binding.steamGuardSection.visibility = if (guardVisible) View.VISIBLE else View.GONE
		if (guardVisible) {
			binding.steamGuardLabel.text = when (state.guardCodeType) {
				SteamSession.GUARD_TYPE_DEVICE -> getString(R.string.steam_guard_device)
				else -> getString(R.string.steam_guard_email)
			}
			binding.steamGuardInput.isEnabled = !state.authBusy
			binding.steamGuardButton.isEnabled = !state.authBusy
		}
		val deviceConfirmVisible = state.deviceConfirmation && !state.guardRequired
			&& state.authStage == SteamSession.AuthStage.POLLING
		binding.steamDeviceConfirmText.visibility =
			if (deviceConfirmVisible) View.VISIBLE else View.GONE
	}

	private fun createQrBitmap(content: String): Bitmap? {
		return try {
			val size = 512
			val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
			val pixels = IntArray(size * size)
			for (y in 0 until size) {
				val offset = y * size
				for (x in 0 until size) {
					pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
				}
			}
			Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
		} catch (_: Exception) {
			null
		}
	}
}
