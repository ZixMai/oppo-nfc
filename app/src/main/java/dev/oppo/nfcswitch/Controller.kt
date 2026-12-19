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
private val vibrateKey = booleanPreferencesKey("vibrate")
private val sessionKey = booleanPreferencesKey("session")

private fun Preferences.rules() = Rules(
    this[appsKey].orEmpty(), this[autoKey] ?: false, this[delayKey] ?: 800,
    this[lockKey] ?: true, this[sessionKey] ?: false, this[vibrateKey] ?: false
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
    val journal = Journal(context, scope)
    private val usage = UsageReader(context)
    val usageAllowed = MutableStateFlow(usage.allowed())
    private var foreground: Foreground? = null
    private var screenOff = context.lockedForSwitch()
    private var pending: Job? = null
    private var checks: Job? = null
    private var generation = 0L
    private var mismatches = 0
    @Volatile private var overlayUntil = 0L
    private val reader = ReaderGuard(context) { present ->
        journal.add(if (present) "Поле считывателя" else "Телефон убран от считывателя")
        if (!present) retryAfterField()
    }

    init {
        journal.add(if (reader.register()) "Подписка на события поля NFC" else "Нет подписки на поле NFC")
        scope.launch {
            prefs.map { it.enabled }.distinctUntilChanged().combine(connected) { enabled, active ->
                enabled && active
            }.collectLatest { active ->
                if (!active) return@collectLatest
                while (isActive) {
                    delay(1_200)
                    if (!screenOff) enqueue { poll() }.join()
                }
            }
        }
    }

    // Work and delayed callbacks enter the same queue. Never cancel a write in flight.
    private fun enqueue(block: suspend () -> Unit) = scope.launch {
        mutex.withLock {
            try {
                block()
            } catch (_: IOException) {
                message.value = "Ошибка сохранения настроек. Проверьте кошелёк вручную."
                journal.add("Ошибка записи настроек")
            } catch (_: SecurityException) {
                message.value = "Система ограничила доступ. Проверьте разрешения."
                journal.add("Отказ системы в доступе")
            }
        }
    }

    private fun blocked() = reader.blocked() || android.os.SystemClock.elapsedRealtime() < overlayUntil

    private suspend fun read(): Wallet {
        granted.value = driver.permitted
        return withContext(Dispatchers.IO) { driver.current() }.also { wallet.value = it }
    }

    fun refresh() { enqueue { usageAllowed.value = usage.allowed(); read() } }

    fun configure(transform: (Rules) -> Rules) {
        enqueue {
            val changed = context.settings.edit {
                val next = transform(it.rules())
                it[appsKey] = next.apps
                it[autoKey] = next.enabled && next.apps.isNotEmpty()
                it[delayKey] = next.delayMs
                it[lockKey] = next.resetOnLock
                it[vibrateKey] = next.vibrate
            }.rules()
            message.value = null
            journal.add("Настройки · авто ${changed.enabled}, выбрано ${changed.apps.size}")
            if (changed.enabled || changed.session) evaluate(changed, "Настройки")
        }
    }

    private fun cancelTimers() {
        generation++
        checks?.cancel()
        pending?.cancel()
        pending = null
        mismatches = 0
    }

    private suspend fun pause(reason: String) {
        cancelTimers()
        context.settings.edit {
            it[autoKey] = false
            it[sessionKey] = false
        }
        message.value = "$reason Автоматика на паузе."
        journal.add(message.value!!)
    }

    private suspend fun applyWallet(target: Wallet, rules: Rules): Boolean {
        busy.value = true
        try {
            val switched = withContext(Dispatchers.IO) { driver.switchTo(target, ::blocked) }
            val actual = read()
            if (!switched || actual != target) {
                if (blocked()) {
                    journal.add("Смена отложена · поле NFC")
                    return false
                }
                pause("Не подтверждён ${target.title}. Выбран ${actual.title}.")
                return false
            }
            journal.add("Подтверждён ${target.title}")
            if (rules.vibrate && target == Wallet.GOOGLE) runCatching { context.confirmSwitch() }
            message.value = null
            return true
        } finally {
            busy.value = false
        }
    }

    fun manual(target: Wallet) { enqueue { choose(target) } }

    private suspend fun choose(target: Wallet) {
        if (context.lockedForSwitch() || blocked()) {
            message.value = "Смена недоступна при блокировке или у считывателя."
            journal.add("Ручная смена отклонена")
            return
        }
        cancelTimers()
        val rules = context.settings.edit {
            it[autoKey] = false
            it[sessionKey] = false
        }.rules()
        journal.add("Ручной выбор · ${target.title}, авто на паузе")
        if (read() != target) applyWallet(target, rules)
    }

    fun command(command: MacroCommand) = scope.launch {
        // Keep goAsync alive across an exit timer even when only the receiver is running.
        var exit: Job? = null
        enqueue {
            runCommand(command)
            exit = pending
        }.join()
        exit?.join()
    }

    private suspend fun runCommand(command: MacroCommand) {
        journal.add("Intent · ${command.name}")
        when (command) {
            MacroCommand.ACCESS -> choose(Wallet.ACCESS)
            MacroCommand.GOOGLE -> choose(Wallet.GOOGLE)
            MacroCommand.SYNC -> {
                val rules = prefs.first()
                if (!rules.enabled || context.lockedForSwitch()) {
                    journal.add("Сверка пропущена · пауза или блокировка")
                    return
                }
                val sample = usage.recent()
                if (!connected.value && sample == null) {
                    journal.add("Нет службы и свежего события статистики")
                    return
                }
                screenOff = false
                mergeUsage(sample, rules)
                journal.add("Сверка · ${read().title}, служба ${connected.value}, свежая статистика ${sample != null}")
                evaluate(rules, "Intent")
            }
        }
    }

    private fun scheduleChecks() {
        checks?.cancel()
        val id = generation
        checks = scope.launch {
            for ((wait, elapsed) in listOf(500L to 500, 1000L to 1500)) {
                delay(wait)
                enqueue {
                    if (generation == id) audit("+$elapsed мс")
                }
            }
        }
    }

    // A changed system wallet may be the user's choice. Verify twice, then yield to it.
    private suspend fun audit(label: String?) {
        val rules = prefs.first()
        if (!rules.enabled || !rules.session || screenOff || foreground?.pkg !in rules.apps) return
        val actual = read()
        if (label != null || actual != Wallet.GOOGLE) journal.add("${label ?: "Контроль"} · ${actual.title}")
        if (blocked()) return
        when (checkSession(actual == Wallet.GOOGLE, mismatches)) {
            SessionCheck.OK -> mismatches = 0
            SessionCheck.RETRY -> mismatches++
            SessionCheck.PAUSE -> pause("Изменился кошелёк · ${actual.title}.")
        }
    }

    private suspend fun enter(rules: Rules, source: String) {
        if (rules.session) {
            audit(source)
            return
        }
        if (blocked() || screenOff || context.lockedForSwitch()) return
        val actual = read()
        if (!granted.value || actual == Wallet.UNKNOWN) {
            pause("Нет права записи или не определён текущий кошелёк.")
            return
        }
        journal.add("$source · вход ${foreground?.pkg} · ${actual.title}")
        context.settings.edit { it[sessionKey] = true }
        scheduleChecks()
        if (actual == Wallet.ACCESS && !applyWallet(Wallet.GOOGLE, rules) && blocked()) {
            context.settings.edit { it[sessionKey] = false }
        }
    }

    private suspend fun restore() {
        val rules = prefs.first()
        if (!rules.session || blocked()) return
        when (read()) {
            Wallet.UNKNOWN -> { pause("Кошелёк изменён или недоступен."); return }
            Wallet.GOOGLE -> if (!applyWallet(Wallet.ACCESS, rules)) return
            Wallet.ACCESS -> Unit
        }
        context.settings.edit { it[sessionKey] = false }
        journal.add("Сессия завершена · Access Card")
    }

    private suspend fun evaluate(rules: Rules, source: String) {
        val action = decide(rules, foreground?.pkg, screenOff)
        if (action != Action.WAIT) {
            pending?.cancel()
            pending = null
        }
        when (action) {
            Action.ENTER -> enter(rules, source)
            Action.RETURN -> restore()
            Action.WAIT -> if (pending == null) {
                val id = generation
                journal.add("$source · выход, ожидание ${rules.delayMs} мс")
                pending = scope.launch {
                    delay(rules.delayMs.toLong())
                    enqueue {
                        if (id != generation) return@enqueue
                        pending = null
                        val latest = prefs.first()
                        if (latest.enabled && !screenOff) mergeUsage(usage.recent(), latest)
                        if (decide(latest, foreground?.pkg, screenOff) == Action.WAIT) restore()
                    }.join()
                }
            }
            Action.SKIP -> Unit
        }
    }

    private fun changeForeground(next: Foreground, rules: Rules, source: String): Boolean {
        val prior = foreground
        foreground = next
        if (next.pkg == prior?.pkg) return false
        cancelTimers()
        if (rules.enabled && next.pkg in rules.apps) {
            journal.add("$source · ${next.pkg}")
            if (rules.session) scheduleChecks()
        }
        return true
    }

    private fun mergeUsage(sample: Foreground?, rules: Rules): Boolean {
        if (sample == null || !newerUsage(sample, foreground, System.currentTimeMillis())) return false
        return changeForeground(sample, rules, "Статистика")
    }

    private suspend fun poll() {
        val rules = prefs.first()
        if (!connected.value || screenOff || !rules.enabled || context.lockedForSwitch()) return
        usageAllowed.value = usage.allowed()
        if (usageAllowed.value && mergeUsage(usage.recent(), rules)) {
            evaluate(rules, "Статистика")
        } else if (rules.session && foreground?.pkg in rules.apps) audit(null)
    }

    fun onWindow(pkg: String, at: Long = System.currentTimeMillis()) {
        enqueue {
            if (screenOff || !connected.value) return@enqueue
            val rules = prefs.first()
            if (changeForeground(Foreground(pkg, at), rules, "Окно") && rules.enabled)
                evaluate(rules, "Окно")
        }
    }

    private fun retryAfterField() {
        scope.launch {
            delay(850)
            enqueue {
                val rules = prefs.first()
                if (blocked() || !rules.enabled && !rules.session) return@enqueue
                if (!screenOff && rules.enabled) mergeUsage(usage.recent(), rules)
                evaluate(rules, "После считывателя")
            }
        }
    }

    fun onCardOverlay() {
        overlayUntil = android.os.SystemClock.elapsedRealtime() + 800
        journal.add("Окно считывания Access Card")
        retryAfterField()
    }

    fun onAdapter(enabled: Boolean) {
        if (!enabled) reader.adapterOff()
        enqueue {
            val rules = prefs.first()
            journal.add(if (enabled) "NFC включён" else "NFC выключен")
            if (!rules.enabled || !enabled || screenOff || context.lockedForSwitch()) return@enqueue
            mergeUsage(usage.recent(), rules)
            evaluate(rules, "NFC")
        }
    }

    fun onScreen(off: Boolean) {
        enqueue {
            screenOff = off
            val rules = prefs.first()
            if (off) cancelTimers()
            if (!rules.enabled) return@enqueue
            if (!off) mergeUsage(usage.recent(), rules)
            evaluate(rules, if (off) "Блокировка" else "Разблокировка")
        }
    }

    fun onConnection(active: Boolean, locked: Boolean) {
        connected.value = active
        enqueue {
            foreground = null
            screenOff = locked
            cancelTimers()
            journal.add(if (active) "Служба подключена" else "Служба отключена")
            val rules = prefs.first()
            if (active && rules.enabled && !locked) mergeUsage(usage.recent(), rules)
            if (rules.enabled && foreground?.pkg in rules.apps) evaluate(rules, "Подключение")
            else if (rules.session && rules.enabled) restore()
            read()
        }
    }
}
