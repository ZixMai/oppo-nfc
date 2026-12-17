package dev.oppo.nfcswitch

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

private val Context.settings by preferencesDataStore("nfc")
private val appsKey = stringSetPreferencesKey("apps")
private val autoKey = booleanPreferencesKey("auto")
private val delayKey = intPreferencesKey("delay")
private val lockKey = booleanPreferencesKey("lock")
private val sessionKey = booleanPreferencesKey("session")

private fun Preferences.rules() = Rules(
    this[appsKey].orEmpty(), this[autoKey] ?: false, this[delayKey] ?: 800,
    this[lockKey] ?: true, this[sessionKey] ?: false
)

class SwitchApp : Application() {
    val controller by lazy { Controller(this) }
}

class Controller internal constructor(private val context: Application) {
    companion object {
        fun get(context: Context) = (context.applicationContext as SwitchApp).controller
    }

    private val driver = WalletDriver(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    val prefs = context.settings.data.map { it.rules() }
    val wallet = MutableStateFlow(Wallet.UNKNOWN)
    val connected = MutableStateFlow(false)
    val granted = MutableStateFlow(driver.permitted)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    private var lastApp: String? = null
    private var screenOff = false
    private var pending: Job? = null

    // Keep all writes, including the session marker, in order. Never cancel a write in flight.
    private fun enqueue(block: suspend () -> Unit) = scope.launch {
        mutex.withLock {
            try {
                block()
            } catch (_: IOException) {
                message.value = "Ошибка сохранения настроек. Проверьте кошелёк вручную."
            }
        }
    }

    private suspend fun read(): Wallet {
        granted.value = driver.permitted
        return withContext(Dispatchers.IO) { driver.current() }.also { wallet.value = it }
    }

    fun refresh() { enqueue { read() } }

    fun configure(transform: (Rules) -> Rules) {
        enqueue {
            val changed = context.settings.edit {
                val next = transform(it.rules())
                it[appsKey] = next.apps
                it[autoKey] = next.enabled && next.apps.isNotEmpty()
                it[delayKey] = next.delayMs
                it[lockKey] = next.resetOnLock
            }.rules()
            message.value = null
            if (changed.enabled || changed.session) evaluate(changed)
        }
    }

    private suspend fun fail() {
        context.settings.edit { it[autoKey] = false }
        message.value = "Смена кошелька не подтверждена. Автоматика на паузе. Проверьте настройки NFC."
    }

    private suspend fun applyWallet(target: Wallet): Boolean {
        busy.value = true
        try {
            val switched = withContext(Dispatchers.IO) { driver.switchTo(target) }
            val actual = read()
            if (!switched || actual != target) {
                fail()
                return false
            }
            message.value = null
            return true
        } finally {
            busy.value = false
        }
    }

    fun manual(target: Wallet) {
        enqueue {
            pending?.cancel()
            context.settings.edit { it[autoKey] = false }
            if (applyWallet(target)) context.settings.edit { it[sessionKey] = false }
        }
    }

    private suspend fun enter(rules: Rules) {
        when (read()) {
            Wallet.UNKNOWN -> { fail(); return }
            Wallet.ACCESS -> if (rules.session) {
                // A manual change outside our UI takes priority.
                context.settings.edit { it[sessionKey] = false; it[autoKey] = false }
                message.value = "Обнаружена ручная смена кошелька. Автоматика на паузе."
                return
            }
            Wallet.GOOGLE -> if (rules.session) return
        }
        if (!granted.value) { fail(); return }
        context.settings.edit { it[sessionKey] = true }
        if (wallet.value != Wallet.GOOGLE) applyWallet(Wallet.GOOGLE)
    }

    private suspend fun restore() {
        if (!prefs.first().session) return
        when (read()) {
            Wallet.UNKNOWN -> { fail(); return }
            Wallet.GOOGLE -> if (!applyWallet(Wallet.ACCESS)) return
            Wallet.ACCESS -> Unit
        }
        context.settings.edit { it[sessionKey] = false }
    }

    private suspend fun evaluate(rules: Rules) {
        val action = decide(rules, lastApp, screenOff)
        if (action != Action.WAIT) {
            pending?.cancel()
            pending = null
        }
        when (action) {
            Action.ENTER -> if (connected.value) enter(rules)
            Action.RETURN -> restore()
            Action.WAIT -> if (pending?.isActive != true) {
                pending = scope.launch {
                    delay(rules.delayMs.toLong())
                    mutex.withLock {
                        try {
                            if (decide(prefs.first(), lastApp, screenOff) == Action.WAIT) restore()
                        } catch (_: IOException) {
                            message.value = "Проверьте кошелёк вручную. Ошибка чтения настроек."
                        }
                    }
                }
            }
            Action.SKIP -> Unit
        }
    }

    fun onWindow(pkg: String) {
        enqueue {
            if (screenOff || pkg == lastApp) return@enqueue
            lastApp = pkg
            val rules = prefs.first()
            if (rules.enabled) evaluate(rules)
        }
    }

    fun onScreen(off: Boolean) {
        enqueue {
            screenOff = off
            val rules = prefs.first()
            if (rules.enabled) evaluate(rules)
        }
    }

    fun onConnection(active: Boolean, locked: Boolean) {
        connected.value = active
        enqueue {
            lastApp = null
            screenOff = locked
            pending?.cancel()
            val rules = prefs.first()
            if (rules.session && rules.enabled) restore()
            read()
        }
    }
}
