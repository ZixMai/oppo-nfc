package dev.oppo.nfcswitch

import androidx.annotation.RequiresApi
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Context.lockedForSwitch() = !getSystemService(PowerManager::class.java).isInteractive ||
    getSystemService(KeyguardManager::class.java).isDeviceLocked

class UsageReader(private val context: Context) {
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val ops = context.getSystemService(AppOpsManager::class.java)

    @Suppress("DEPRECATION")
    fun allowed() = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

    suspend fun recent(): Foreground? = withContext(Dispatchers.IO) {
        if (!allowed()) return@withContext null
        val now = System.currentTimeMillis()
        val start = now - 5_000L
        val resumed = UsageEvents.Event.ACTIVITY_RESUMED
        val events = try {
            if (Build.VERSION.SDK_INT >= 35) {
                usage.queryEvents(UsageEventsQuery.Builder(start, now + 1).setEventTypes(resumed).build())
            } else usage.queryEvents(start, now + 1)
        } catch (_: SecurityException) { null } ?: return@withContext null
        val keyboard = Settings.Secure.getString(context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        val event = UsageEvents.Event()
        var latest: Foreground? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != resumed) continue
            val pkg = event.packageName ?: continue
            val cls = event.className.orEmpty()
            if (appWindow(pkg, cls, keyboard) && !swipingOverlay(pkg, cls)) {
                latest = Foreground(pkg, event.timeStamp)
            }
        }
        latest
    }
}

// API 36+ may provide field notifications. Delivery depends on the device and NFC stack.
class ReaderGuard(private val context: Context, private val changed: (Boolean) -> Unit) {
    private var registered = false
    @Volatile private var inField = false
    @Volatile private var quietUntil = 0L
    fun blocked() = inField || SystemClock.elapsedRealtime() < quietUntil

    fun signal(present: Boolean) {
        if (!present) quietUntil = SystemClock.elapsedRealtime() + 750
        inField = present
        changed(present)
    }

    fun adapterOff() {
        if (inField) signal(false)
    }

    fun register(): Boolean {
        if (registered) return true
        if (Build.VERSION.SDK_INT < 36) return false
        registered = runCatching { registerOn36() }.isSuccess
        return registered
    }

    @RequiresApi(36)
    private fun registerOn36() {
        val emulation = CardEmulation.getInstance(NfcAdapter.getDefaultAdapter(context))
        emulation.registerNfcEventCallback(context.mainExecutor, object : CardEmulation.NfcEventCallback {
            override fun onRemoteFieldChanged(isDetected: Boolean) = signal(isDetected)
        })
    }
}

fun Context.confirmSwitch() {
    val vibrator = getSystemService(VibratorManager::class.java).defaultVibrator
    if (vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createOneShot(55, 145))
}

// Explicit broadcasts only. Android checks the sender's WRITE_SECURE_SETTINGS in the manifest.
class MacroReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = macroCommand(intent.action) ?: return
        val pending = goAsync()
        Controller.get(context).command(command).invokeOnCompletion { pending.finish() }
    }
}
