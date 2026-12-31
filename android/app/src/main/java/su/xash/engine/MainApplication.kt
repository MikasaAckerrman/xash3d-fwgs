package su.xash.engine

import android.app.Application
import android.os.StrictMode
import android.util.Log
import su.xash.steam.SteamDependencyProbe

class MainApplication : Application() {
	override fun onCreate() {
		super.onCreate()

		if (BuildConfig.DEBUG) {
			// enable strict mode to detect memory leaks etc.
			StrictMode.enableDefaults()
		}

		if (BuildConfig.STEAM_PROBE_ENABLED) {
			Thread({
				SteamDependencyProbe.run { message -> Log.i("SteamProbe", message) }
			}, "steam-probe").start()
		}
	}
}
