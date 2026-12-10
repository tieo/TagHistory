package io.github.tieo.taghistory

import android.app.Application
import android.os.Build
import android.util.Log
import io.github.tieo.taghistory.host.AndroidAppHost
import io.github.tieo.taghistory.server.ClientFailureReporter
import io.github.tieo.taghistory.sync.BeaconSyncWorker
import io.github.tieo.taghistory.sync.SyncLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.maplibre.android.MapLibre
import java.io.File

class TagHistoryApp : Application() {
    /**
     * Process-wide host, shared between the UI (MainActivity) and the
     * headless WorkManager process. Lazy so a normal launch doesn't pay
     * the DB-open cost until something asks for it.
     */
    val host by lazy { AndroidAppHost.create(this) }

    override fun onCreate() {
        super.onCreate()
        // Route ALL SyncLog output to logcat. println() -> System.out is
        // silently dropped on some Android builds (was on this device), so
        // network errors like HTTP 503 never showed up in `adb logcat`.
        // android.util.Log always lands. Set this FIRST so nothing logs to
        // the void before the sink is installed.
        SyncLog.sink = { line -> Log.i("TagHistory", line) }

        // Pre-init MapLibre native libs so the first MapView open doesn't pay
        // the cold native-load cost.
        MapLibre.getInstance(this)

        // Wire the worker's orchestrator here, not in MainActivity. When the
        // app is unopened for days WorkManager cold-starts only the process
        // (Application.onCreate), never the Activity. Wiring it there left the
        // provider null on every headless fire, so the worker no-opped and
        // data went stale until the next manual open.
        BeaconSyncWorker.orchestratorProvider = { host.createSyncOrchestrator() }

        val pkg = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        reportFailures(pkg?.versionName)
        Log.i(
            "TagHistory",
            "[SyncLog] env:" +
                " app_version=${pkg?.versionName ?: "?"}" +
                " app_version_code=${pkg?.longVersionCode?.toString() ?: "?"}" +
                " device=${Build.MANUFACTURER} ${Build.MODEL}" +
                " android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
                " abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}",
        )
    }

    /**
     * Failures go to the sync server's error tracking. A crash ends the
     * process before anything can be sent, so it is written to a file and
     * sent at the next start.
     */
    private fun reportFailures(appVersion: String?) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val reporter = ClientFailureReporter("android", appVersion, { host.serverSync.client() }, scope)
        reporter.install()
        val crashFile = File(filesDir, CRASH_FILE)
        runCatching { crashFile.readText() }.getOrNull()?.let { crash ->
            crashFile.delete()
            reporter.report(crash.substringBefore('\n'), mapOf("stack" to crash.substringAfter('\n')))
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { crashFile.writeText("App crashed: ${e::class.java.name}: ${e.message}\n${e.stackTraceToString().take(8_000)}") }
            previous?.uncaughtException(thread, e)
        }
    }

    private companion object {
        const val CRASH_FILE = "last-crash.txt"
    }
}
