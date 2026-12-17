package dev.oppo.nfcswitch

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

// For the supervised test only. Simulates focus without granting Accessibility access.
class WalletProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { start() }

    override fun onStart() {
        val driver = WalletDriver(targetContext)
        val results = Bundle()
        val control = Controller.get(targetContext)
        val ok = runCatching {
            runBlocking {
                val original = control.prefs.first()
                results.putString("initial", driver.current().name)
                check(driver.permitted && driver.current() == Wallet.ACCESS)
                check(!original.enabled && !original.session && !control.connected.value)
                suspend fun await(target: Wallet) {
                    withTimeout(4500) {
                        while (driver.current() != target || control.busy.value) delay(50)
                    }
                    check(control.message.value == null)
                }
                try {
                    control.onConnection(true, false)
                    control.configure { Rules(setOf("example.a", "example.b"), enabled = true) }
                    withTimeout(3000) { control.prefs.first { it.enabled } }
                    val start = SystemClock.elapsedRealtime()
                    control.onWindow("example.a")
                    await(Wallet.GOOGLE)
                    results.putLong("entryMs", SystemClock.elapsedRealtime() - start)
                    delay(1100)
                    control.onWindow("example.home")
                    delay(180)
                    control.onWindow("example.b")
                    repeat(12) {
                        delay(100)
                        check(driver.current() == Wallet.GOOGLE)
                    }
                    results.putString("rapidReturnCancelled", "yes")
                    val exit = SystemClock.elapsedRealtime()
                    control.onWindow("example.home")
                    await(Wallet.ACCESS)
                    results.putLong("exitMs", SystemClock.elapsedRealtime() - exit)
                    delay(300)
                    val finalState = control.prefs.first()
                    results.putString("afterExit", finalState.toString())
                    results.putString("lastError", control.message.value ?: "none")
                    check(!finalState.session && finalState.enabled)
                } finally {
                    control.onConnection(false, true)
                    control.configure { original }
                    withTimeout(3000) { control.prefs.first { it == original } }
                    check(driver.switchTo(Wallet.ACCESS))
                    results.putString("restored", driver.current().name)
                }
            }
        }.onFailure { results.putString("error", it.toString()) }.isSuccess
        finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, results)
    }
}
