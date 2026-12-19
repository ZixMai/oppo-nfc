package dev.oppo.nfcswitch

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.provider.Settings
import kotlinx.coroutines.delay

enum class Wallet(val title: String, val component: ComponentName?) {
    ACCESS("Access Card", ComponentName("com.oplus.accesscard",
        "com.oplus.accesscard.nfc_card.nfc.AccessCardHceService")),
    GOOGLE("Google Wallet", ComponentName("com.google.android.gms",
        "com.google.android.gms.tapandpay.hce.service.TpHceService")),
    UNKNOWN("Не определён", null)
}

class WalletDriver(private val context: Context) {
    val permitted get() = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
        PackageManager.PERMISSION_GRANTED

    fun current(): Wallet = runCatching {
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return Wallet.UNKNOWN
        val emulation = CardEmulation.getInstance(adapter)
        listOf(Wallet.ACCESS, Wallet.GOOGLE).singleOrNull {
            emulation.isDefaultServiceForCategory(it.component!!, CardEmulation.CATEGORY_PAYMENT)
        } ?: Wallet.UNKNOWN
    }.getOrDefault(Wallet.UNKNOWN)

    suspend fun switchTo(target: Wallet, blocked: () -> Boolean = { false }): Boolean {
        val component = requireNotNull(target.component)
        if (!permitted) return false
        if (current() == target) return true
        val accepted = runCatching {
            context.packageManager.getServiceInfo(component, 0)
            if (blocked()) return false
            Settings.Secure.putString(context.contentResolver, "nfc_payment_default_component",
                component.flattenToString())
        }.getOrDefault(false)
        if (!accepted) return false
        // The role and NFC service can briefly disagree while the OS reroutes payments.
        var matches = 0
        repeat(16) {
            delay(100)
            matches = if (current() == target) matches + 1 else 0
            if (matches == 2) return true
        }
        return false
    }
}
