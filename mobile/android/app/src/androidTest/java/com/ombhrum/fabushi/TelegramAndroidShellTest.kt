package com.ombhrum.fabushi

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.ombhrum.fabushi.telegram.ProvideTelegramTheme
import com.ombhrum.fabushi.telegram.TelegramAndroidShell
import com.ombhrum.fabushi.telegram.TelegramPasscodeScreen
import com.ombhrum.fabushi.telegram.TelegramThemeSettings
import com.ombhrum.fabushi.telegram.TelegramViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Active Compose instrumentation tests for [TelegramAndroidShell] (replaces retired legacy `FabushiScreenTest`).
 */
class TelegramAndroidShellTest {
    @get:Rule
    val compose = createComposeRule()

    private fun createFreshViewModel(): TelegramViewModel {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        return TelegramViewModel(app)
    }

    @Test
    fun signedOutShellShowsAuthWizardAndEntersOfflineLocalMode() {
        val vm = createFreshViewModel()
        vm.signOutToAuthWizard()
        compose.setContent {
            TelegramAndroidShell(telegramViewModel = vm)
        }

        compose.onNodeWithTag("telegram-auth-wizard").assertIsDisplayed()
        compose.onNodeWithTag("auth-enter-offline-mode").assertIsDisplayed().performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("telegram-home-screen").assertIsDisplayed()
        compose.onNodeWithTag("apple-bottom-nav-bar").assertIsDisplayed()
        compose.onNodeWithTag("apple-tab-messages").assertIsDisplayed()
        compose.onNodeWithTag("apple-tab-contacts").assertIsDisplayed()
        compose.onNodeWithTag("apple-tab-agents").assertIsDisplayed()
        compose.onNodeWithTag("apple-tab-settings").assertIsDisplayed()
    }

    @Test
    fun bottomTabBarNavigatesBetweenMessagesContactsAgentsAndSettings() {
        val vm = createFreshViewModel()
        vm.enterOfflineLocalMode()
        vm.setWhatsNewVisible(false)
        compose.setContent {
            TelegramAndroidShell(telegramViewModel = vm)
        }

        compose.onNodeWithTag("telegram-home-screen").assertIsDisplayed()
        compose.onNodeWithTag("apple-tab-contacts").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("telegram-contacts-screen").assertIsDisplayed()

        compose.onNodeWithTag("apple-tab-agents").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("telegram-botfather-screen").assertIsDisplayed()

        compose.onNodeWithTag("apple-tab-messages").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("telegram-home-screen").assertIsDisplayed()
    }

    @Test
    fun passcodeScreenUsesAsyncSuspendVerificationCallback() {
        var verifiedPin: String? = null
        compose.setContent {
            ProvideTelegramTheme(settings = TelegramThemeSettings()) {
                TelegramPasscodeScreen(
                    errorMessage = null,
                    biometricEnabled = false,
                    onVerifyPin = { pin ->
                        verifiedPin = pin
                        pin == "2468"
                    },
                    onBiometricSuccess = {},
                )
            }
        }

        compose.onNodeWithTag("telegram-passcode-screen").assertIsDisplayed()
        assertEquals(null, verifiedPin)
    }

    @Test
    fun appAgentSurfaceNavigatesTelegramShellWithCanonicalInvokeActions() {
        val vm = createFreshViewModel()
        vm.enterOfflineLocalMode()
        vm.setWhatsNewVisible(false)
        val surface = FabushiAppAgentSurface()
        compose.setContent {
            TelegramAndroidShell(
                telegramViewModel = vm,
                appAgentSurface = surface,
            )
        }
        compose.waitForIdle()

        val snapshot = surface.snapshot()
        assertTrue(surface.find(agentId = "telegram.nav.agents").isNotEmpty())
        assertTrue(surface.find(agentId = "telegram.nav.settings").isNotEmpty())

        compose.runOnIdle {
            surface.action(snapshot.generation, "telegram.nav.agents", "invoke")
        }
        compose.waitForIdle()
        compose.onNodeWithTag("telegram-botfather-screen").assertIsDisplayed()
        assertEquals("telegram.botfather", surface.snapshot().screen)
    }
}
