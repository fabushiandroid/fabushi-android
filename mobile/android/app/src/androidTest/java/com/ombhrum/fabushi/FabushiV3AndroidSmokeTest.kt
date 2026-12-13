package com.ombhrum.fabushi

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import com.ombhrum.fabushi.core.KernelResult
import com.ombhrum.fabushi.core.MahayanaHost
import com.ombhrum.fabushi.model.MainTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lean v3.0.0 instrumentation smoke tests ensuring `:app:compileDebugAndroidTestKotlin` and
 * on-device JNI host bootstrap stay green against the unified Desktop kernel.
 */
class FabushiV3AndroidSmokeTest {

    @Test
    fun applicationIsLightweightAndExposesFourDesktopAlignedMainTabs() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        assertTrue(app is Application)
        assertEquals(listOf(MainTab.CHATS, MainTab.SWIPE, MainTab.PLUGINS, MainTab.SETTINGS), MainTab.entries)
        assertEquals(MainActivity::class.java.simpleName, "MainActivity")
    }

    @Test
    fun nativeHostTestInstanceAnswersSection18AuthAndPreferencesRpcs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        MahayanaHost(context, featureHostTest = true).use { host ->
            val authRes = host.invoke("auth.status")
            assertTrue("Expected auth.status success, got $authRes", authRes is KernelResult.Success)
            val prefsRes = host.invoke("app.getPreferences")
            assertTrue("Expected app.getPreferences success, got $prefsRes", prefsRes is KernelResult.Success)
        }
    }
}
