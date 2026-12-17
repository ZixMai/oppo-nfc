package dev.oppo.nfcswitch

import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    private val active = Rules(setOf("a", "b"), enabled = true, session = true)

    @Test fun selectedStartsSession() {
        assertEquals(Action.ENTER, decide(active.copy(session = false), "a", false))
        assertEquals(Action.SKIP, decide(active.copy(session = false), "home", false))
    }

    @Test fun rapidTransitionsCancelReturn() {
        assertEquals(listOf(Action.ENTER, Action.WAIT, Action.ENTER, Action.ENTER, Action.WAIT),
            listOf("a", "home", "b", "a", "home").map { decide(active, it, false) })
    }

    @Test fun lockRespectsSetting() {
        assertEquals(Action.RETURN, decide(active, "a", true))
        assertEquals(Action.SKIP, decide(active.copy(resetOnLock = false), "a", true))
        assertEquals(Action.SKIP, decide(active.copy(session = false), "a", true))
    }

    @Test fun emptyOrPausedDoesNotStart() {
        for (r in listOf(active.copy(apps = emptySet()), active.copy(enabled = false))) {
            assertEquals(Action.RETURN, decide(r, "a", false))
            assertEquals(Action.SKIP, decide(r.copy(session = false), "a", false))
        }
    }

    @Test fun scopeChangesTakeEffect() {
        assertEquals(Action.WAIT, decide(active.copy(apps = setOf("b")), "a", false))
        assertEquals(Action.SKIP, decide(active, null, false))
    }

    @Test fun ignoresTransientSurfaces() {
        assertFalse(appWindow("ime", "Keyboard", "ime"))
        assertFalse(appWindow("com.android.systemui", "Biometrics", null))
        assertFalse(appWindow("a", "android.app.Dialog", null))
        assertTrue(appWindow("com.android.launcher", "Home", null))
    }

    @Test fun launcherPaneDisappearingIsNotAReturnHome() {
        val home = "com.android.launcher"
        val widget = "android.widget.ScrollView"
        assertFalse(appWindow(home, widget, "ime", home, fullScreen = false, disappeared = true))
        assertFalse(appWindow(home, widget, "ime", home, fullScreen = false))
        assertFalse(appWindow("a", "Activity", "ime", home, disappeared = true))
        assertTrue(appWindow(home, "com.android.launcher.Launcher", "ime", home, fullScreen = true))
        assertFalse(appWindow("another.app", widget, "ime", home))
        assertFalse(appWindow("com.android.systemui", widget, "ime", home))
        assertEquals(Action.WAIT, decide(active, home, false))
    }
}
