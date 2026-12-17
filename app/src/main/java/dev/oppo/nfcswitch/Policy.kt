package dev.oppo.nfcswitch

data class Rules(
    val apps: Set<String> = emptySet(),
    val enabled: Boolean = false,
    val delayMs: Int = 800,
    val resetOnLock: Boolean = true,
    val session: Boolean = false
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
    // ColorOS also reports a non-fullscreen ScrollView from the launcher
    // when leaving Home. Only the fullscreen window indicates an actual return.
    if (pkg == launcher) return fullScreen
    return !cls.startsWith("android.widget.") && !cls.startsWith("android.inputmethodservice.") &&
        !cls.endsWith("Dialog") && !cls.endsWith("PopupWindow")
}

private val transientPackages = setOf(
    "android", "com.android.systemui", "com.android.permissioncontroller",
    "com.google.android.permissioncontroller", "com.android.biometric",
    "com.oplus.biometric", "com.oplus.securitypermission"
)
