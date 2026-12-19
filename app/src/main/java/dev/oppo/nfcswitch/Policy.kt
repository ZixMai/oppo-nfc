package dev.oppo.nfcswitch

data class Rules(
    val apps: Set<String> = emptySet(),
    val enabled: Boolean = false,
    val delayMs: Int = 800,
    val resetOnLock: Boolean = true,
    val session: Boolean = false,
    val vibrate: Boolean = false
)

enum class Action { ENTER, WAIT, RETURN, SKIP }

fun decide(rules: Rules, foreground: String?, screenOff: Boolean): Action = when {
    !rules.enabled || rules.apps.isEmpty() -> if (rules.session) Action.RETURN else Action.SKIP
    screenOff -> if (rules.resetOnLock && rules.session) Action.RETURN else Action.SKIP
    foreground in rules.apps -> Action.ENTER
    rules.session && foreground != null -> Action.WAIT
    else -> Action.SKIP
}

// The service only receives window state changes. Ignore temporary system surfaces.
fun appWindow(pkg: String, cls: String, keyboard: String?, launcher: String? = null,
              fullScreen: Boolean = true, disappeared: Boolean = false): Boolean {
    if (disappeared || pkg.isBlank() || pkg == keyboard || pkg in transientPackages) return false
    if (pkg == "com.oplus.safecenter" && cls.endsWith("AppUnlockPasswordActivity")) return false
    // ColorOS also reports a non-fullscreen ScrollView from the launcher
    // when leaving Home. Only the fullscreen window indicates an actual return.
    if (pkg == launcher) return fullScreen
    return !cls.startsWith("android.widget.") && !cls.startsWith("android.inputmethodservice.") &&
        !cls.endsWith("Dialog") && !cls.endsWith("PopupWindow")
}

fun swipingOverlay(pkg: String, cls: String) =
    pkg == "com.oplus.accesscard" && cls.endsWith(".NFCCardSwipingActivity")

data class Foreground(val pkg: String, val at: Long)

// UsageEvents can arrive late. Never let a previous activity undo a newer window signal.
fun newerUsage(sample: Foreground?, last: Foreground?, now: Long): Boolean =
    sample != null && now - sample.at in 0..5_000 &&
        (last == null || last.at > now || sample.at > last.at)

enum class MacroCommand { SYNC, GOOGLE, ACCESS }

fun macroCommand(action: String?): MacroCommand? =
    MacroCommand.entries.find { action == "dev.oppo.nfcswitch." + it.name }

enum class SessionCheck { OK, RETRY, PAUSE }

fun checkSession(google: Boolean, mismatches: Int): SessionCheck = when {
    google -> SessionCheck.OK
    mismatches == 0 -> SessionCheck.RETRY
    else -> SessionCheck.PAUSE
}

private val transientPackages = setOf(
    "android", "com.android.systemui", "com.android.permissioncontroller",
    "com.google.android.permissioncontroller", "com.android.biometric",
    "com.oplus.biometric", "com.oplus.securitypermission"
)
