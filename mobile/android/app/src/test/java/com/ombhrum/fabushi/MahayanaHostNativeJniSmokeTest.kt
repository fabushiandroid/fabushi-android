@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ombhrum.fabushi

import android.app.Application
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.PhoneRunPolicy
import com.ombhrum.fabushi.model.WsConnectionStatus
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real JVM -> JNI -> Rust (`libmahayana_app_host.so` built from Desktop `gpui_telegram_client` +
 * `opencode_core`) -> Kotlin `KernelClient` end-to-end smoke & contract tests.
 */
class MahayanaHostNativeJniSmokeTest {

    private fun createIsolatedHost(): Pair<MahayanaHost, File> {
        val tempDir = Files.createTempDirectory("fabushi-v3-jni-smoke").toFile()
        val app = object : Application() {
            override fun getFilesDir(): File = tempDir
            override fun getCacheDir(): File = tempDir
        }
        return MahayanaHost(app, featureHostTest = true) to tempDir
    }

    @Test
    fun realJniRoundTripsAuthSyncComputersResiliencePreferencesAndFailClosedUnknownMethod() = runTest {
        val (host, tempDir) = createIsolatedHost()
        try {
            val client = KernelClient(host, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

            // 1. Auth & Passcode & Accounts
            val initialAuth = client.authStatus().getOrThrow()
            assertFalse(initialAuth.authenticated)
            assertFalse(initialAuth.passcodeEnabled)
            assertTrue(initialAuth.deviceId.isNotBlank())

            val ep = client.setEndpoint("http://127.0.0.1:1").getOrThrow()
            assertEquals("http://127.0.0.1:1", ep.serverUrl)
            assertFalse(ep.reachable)

            assertTrue(client.passcodeSet("2468").getOrThrow())
            assertTrue(client.passcodeVerify("2468").getOrThrow())
            assertFalse(client.passcodeVerify("0000").getOrThrow())
            assertFalse(client.passcodeSet(null, currentPasscode = "2468").getOrThrow())

            val accounts = client.accountsList().getOrThrow()
            assertTrue(accounts.isEmpty())

            // 2. Sync & WS & Cached Snapshot
            val wsStatus = client.wsStatus().getOrThrow()
            assertTrue(
                "Expected DISCONNECTED or CONNECTING before login, got $wsStatus",
                wsStatus == WsConnectionStatus.DISCONNECTED || wsStatus == WsConnectionStatus.CONNECTING,
            )
            assertEquals(WsConnectionStatus.DISCONNECTED, client.wsDisconnect().getOrThrow())

            val batch = client.pollEvents(maxEvents = 16, timeoutMs = 0L).getOrThrow()
            assertEquals(0L, batch.droppedCount)
            assertTrue(
                batch.wsStatus == WsConnectionStatus.DISCONNECTED || batch.wsStatus == WsConnectionStatus.CONNECTING,
            )

            val snapshot = client.cachedSnapshot().getOrThrow()
            assertTrue(snapshot.chats.isEmpty())

            // 3. Computers At-Most-Once Claim (real gpui_telegram_client dedupe over JNI)
            val cmdId = "jni-smoke-cmd-${System.nanoTime()}"
            assertTrue("First claim must succeed", client.claimComputerCommand(cmdId).getOrThrow())
            assertFalse("Duplicate claim must be rejected At-Most-Once", client.claimComputerCommand(cmdId).getOrThrow())

            // 4. Resilience via real opencode_core (WireError, AttemptCounter, DraftJournal)
            val sanitized = client.sanitizeError("Too many requests", status = 429).getOrThrow()
            assertTrue(sanitized.code.isNotBlank())
            assertTrue(sanitized.retryable)

            val attempt1 = client.nextAttempt("chat_42").getOrThrow()
            val attempt2 = client.nextAttempt("chat_42").getOrThrow()
            assertTrue(attempt2 > attempt1)
            assertFalse(client.checkAttempt("chat_42", attempt1).getOrThrow())
            assertTrue(client.checkAttempt("chat_42", attempt2).getOrThrow())

            client.draftSave(chatId = 42L, text = "Hello from real Rust DraftJournal", replyTo = 7L).getOrThrow()
            assertEquals("Hello from real Rust DraftJournal", client.draftLoad(42L).getOrThrow())
            client.draftDelete(42L).getOrThrow()
            assertNull(client.draftLoad(42L).getOrThrow())

            // 5. Preferences & Storage Stats
            val defaultPrefs = client.getPreferences().getOrThrow()
            assertEquals("system", defaultPrefs.themeMode)

            val updatedPrefs = client.setPreferences(
                JSONObject()
                    .put("theme_mode", "dark")
                    .put("language", "en")
                    .put("phone_control_enabled", true)
                    .put("phone_control_policy", PhoneRunPolicy.ALLOW_READ_ONLY.wire),
            ).getOrThrow()
            assertEquals("dark", updatedPrefs.themeMode)
            assertEquals("en", updatedPrefs.language)
            assertTrue(updatedPrefs.phoneControlEnabled)
            assertEquals(PhoneRunPolicy.ALLOW_READ_ONLY, updatedPrefs.phoneControlPolicy)

            val stats = client.storageStats().getOrThrow()
            assertTrue(stats.totalBytes >= 0L)

            // 6. Unknown method fails closed with structured KernelError
            val unknownRes = host.invoke("nonexistent.rpcMethod", JSONObject())
            assertTrue("Expected failure for unknown RPC, got $unknownRes", unknownRes is KernelResult.Failure)
            val err = (unknownRes as KernelResult.Failure).error
            assertTrue(err.code.isNotBlank())
            assertTrue(err.message.isNotBlank())
        } finally {
            host.close()
            tempDir.deleteRecursively()
        }
    }
}
