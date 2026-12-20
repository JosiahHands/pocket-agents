package dev.pocketagents.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Starts the agent server and other helper scripts inside Termux through its RUN_COMMAND
 * service (https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent).
 *
 * The scripts live in Termux's home at ~/.pocket-agents/, put there by termux/install.sh.
 */
object Termux {
    const val PACKAGE = "com.termux"
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    private const val EXTRA_LABEL = "com.termux.RUN_COMMAND_COMMAND_LABEL"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

    const val HOME = "/data/data/com.termux/files/home"
    const val SCRIPTS = "$HOME/.pocket-agents"

    fun script(name: String) = "$SCRIPTS/$name"

    fun isInstalled(context: Context): Boolean =
        try {
            context.packageManager.getPackageInfo(PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun launchIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(PACKAGE)

    /** Fire-and-forget: used for the long-running server, which never returns a result. */
    fun run(context: Context, path: String, args: Array<String>, label: String) {
        context.startService(commandIntent(path, args, label))
    }

    data class Result(val exitCode: Int, val stdout: String, val stderr: String, val error: String?)

    private val nextRequest = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, (Result) -> Unit>()

    /** Runs a short script and returns its output, or null if Termux never answered. */
    suspend fun runForResult(
        context: Context,
        path: String,
        args: Array<String>,
        label: String,
        timeoutMs: Long,
    ): Result? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            val request = nextRequest.getAndIncrement()
            pending[request] = { result -> if (continuation.isActive) continuation.resume(result) }
            continuation.invokeOnCancellation { pending.remove(request) }

            val callback = Intent(context, TermuxResultReceiver::class.java)
                .putExtra(TermuxResultReceiver.EXTRA_REQUEST, request)
            val flags = PendingIntent.FLAG_ONE_SHOT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pendingIntent = PendingIntent.getBroadcast(context, request, callback, flags)

            try {
                context.startService(
                    commandIntent(path, args, label).putExtra(EXTRA_PENDING_INTENT, pendingIntent),
                )
            } catch (error: Exception) {
                pending.remove(request)
                continuation.resume(Result(-1, "", "", error.message ?: error.toString()))
            }
        }
    }

    internal fun deliver(request: Int, bundle: Bundle?) {
        val callback = pending.remove(request) ?: return
        callback(
            Result(
                exitCode = bundle?.getInt("exitCode", -1) ?: -1,
                stdout = bundle?.getString("stdout").orEmpty(),
                stderr = bundle?.getString("stderr").orEmpty(),
                error = bundle?.getString("errmsg")?.takeIf { it.isNotBlank() },
            ),
        )
    }

    private fun commandIntent(path: String, args: Array<String>, label: String) =
        Intent(ACTION_RUN_COMMAND)
            .setClassName(PACKAGE, SERVICE)
            .putExtra(EXTRA_PATH, path)
            .putExtra(EXTRA_ARGUMENTS, args)
            .putExtra(EXTRA_WORKDIR, HOME)
            .putExtra(EXTRA_BACKGROUND, true)
            .putExtra(EXTRA_SESSION_ACTION, "0")
            .putExtra(EXTRA_LABEL, label)
}

/** Receives the result bundle Termux sends back through the PendingIntent. */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val request = intent.getIntExtra(EXTRA_REQUEST, -1)
        if (request < 0) return
        Termux.deliver(request, intent.getBundleExtra("result"))
    }

    companion object {
        const val EXTRA_REQUEST = "dev.pocketagents.app.extra.REQUEST"
    }
}
