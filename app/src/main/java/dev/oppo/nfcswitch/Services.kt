package dev.oppo.nfcswitch

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.nfc.NfcAdapter
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine

class FocusService : AccessibilityService() {
    private val controller by lazy { Controller.get(this) }
    private var keyboard: String? = null
    private var launcher: String? = null
    private var registered = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) {
                when (intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, -1)) {
                    NfcAdapter.STATE_ON -> controller.onAdapter(true)
                    NfcAdapter.STATE_OFF -> controller.onAdapter(false)
                }
            } else controller.onScreen(intent.action == Intent.ACTION_SCREEN_OFF || lockedForSwitch())
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        keyboard = Settings.Secure.getString(contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .resolveActivity(packageManager)?.packageName
        if (!registered) {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            }
            // These are protected system broadcasts, including the privileged NFC process.
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, RECEIVER_EXPORTED)
            else registerReceiver(screen, filter)
            registered = true
        }
        controller.onConnection(true, lockedForSwitch())
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val disappeared = event.contentChangeTypes and
            AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED != 0
        if (!disappeared && swipingOverlay(pkg, event.className?.toString().orEmpty())) {
            controller.onCardOverlay()
            return
        }
        if (appWindow(pkg, event.className?.toString().orEmpty(), keyboard, launcher,
                event.isFullScreen, disappeared)) {
            val age = (SystemClock.uptimeMillis() - event.eventTime).coerceAtLeast(0)
            controller.onWindow(pkg, System.currentTimeMillis() - age)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (registered) unregisterReceiver(screen)
        controller.onConnection(false, true)
        super.onDestroy()
    }
}

// One-tap pause/resume. Never start a wallet switch from a locked tile.
class SwitchTile : TileService() {
    private val controller by lazy { Controller.get(this) }
    private var listener: Job? = null
    override fun onStartListening() {
        listener?.cancel()
        controller.refresh()
        listener = CoroutineScope(Dispatchers.Main).launch {
            combine(controller.prefs, controller.connected, controller.granted) { rules, live, granted ->
                when {
                    !live || !granted -> Tile.STATE_UNAVAILABLE to "Нет разрешений"
                    rules.apps.isEmpty() -> Tile.STATE_UNAVAILABLE to "Список пуст"
                    rules.enabled -> Tile.STATE_ACTIVE to "Автоматически"
                    else -> Tile.STATE_INACTIVE to "На паузе"
                }
            }.collect { (status, text) ->
                qsTile?.apply {
                    state = status
                    subtitle = text
                    updateTile()
                }
            }
        }
    }

    override fun onClick() {
        val toggle = Runnable { controller.configure { it.copy(enabled = !it.enabled) } }
        if (isLocked) unlockAndRun(toggle) else toggle.run()
    }

    override fun onStopListening() { listener?.cancel() }
}
