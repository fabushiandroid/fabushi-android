@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ombhrum.fabushi

import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import com.ombhrum.fabushi.phonecontrol.PhoneControlBridge
import com.ombhrum.fabushi.phonecontrol.PhoneControlDriver
import com.ombhrum.fabushi.phonecontrol.UnavailablePhoneControlDriver
import java.util.ArrayDeque
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlBridgeTest {

    private class FakePhoneDriver : PhoneControlDriver {
        val executedOps = mutableListOf<String>()

        override fun status(): PhoneControlDriverStatus = PhoneControlDriverStatus(
            accessibilityEnabled = true,
            serviceConnected = true,
            androidApiLevel = 35,
            screenWidth = 1080,
            screenHeight = 2400,
            supportedOps = listOf("capture_screen", "accessibility_tree", "gui_input"),
        )

        override fun isReadOnlyOp(opJson: JSONObject): Boolean =
            opJson.optString("op") in UnavailablePhoneControlDriver.READ_ONLY_OPS

        override fun summarizeOp(opJson: JSONObject): String = "op:${opJson.optString("op")}"

        override suspend fun execute(opJson: JSONObject): PhoneCommandResult {
            val op = opJson.optString("op")
            executedOps += op
            return PhoneCommandResult(
                ok = true,
                stdout = "executed:$op",
                dataUrl = if (op == "capture_screen") "data:image/jpeg;base64,QQ==" else null,
            )
        }
    }

    private class FakeComputerTransport : KernelTransport {
        val queuedEvents = ArrayDeque<JSONObject>()
        val claimedIds = HashSet<String>()
        val approvedCalls = mutableListOf<Pair<String, Boolean>>()
        val completedCalls = mutableListOf<JSONObject>()
        var registeredNodePolicy = "ask_every_time"

        fun enqueueEvent(event: JSONObject) {
            queuedEvents.addLast(event)
        }

        override fun invoke(method: String, params: JSONObject): KernelResult = when (method) {
            "sync.pollEvents" -> {
                val arr = JSONArray()
                while (queuedEvents.isNotEmpty()) arr.put(queuedEvents.removeFirst())
                KernelResult.Success(
                    JSONObject()
                        .put("events", arr)
                        .put("dropped_count", 0L)
                        .put("ws_status", "connected"),
                )
            }
            "computers.registerLocal" -> KernelResult.Success(
                JSONObject()
                    .put("node_id", "node-android-1")
                    .put("display_name", params.optString("display_name", "Pixel"))
                    .put("os_name", params.optString("os_name", "Android 15"))
                    .put("resolution", params.optString("resolution", "1080x2400"))
                    .put("device_id", params.optString("device_id", "dev-android-1"))
                    .put("online", true)
                    .put("is_current_device", true)
                    .put("run_policy", registeredNodePolicy),
            )
            "computers.updatePolicy" -> {
                registeredNodePolicy = params.optString("run_policy", registeredNodePolicy)
                KernelResult.Success(
                    JSONObject()
                        .put("node_id", params.optString("node_id", "node-android-1"))
                        .put("display_name", "Pixel")
                        .put("device_id", "dev-android-1")
                        .put("online", true)
                        .put("run_policy", registeredNodePolicy),
                )
            }
            "computers.claimCommand" -> {
                val cid = params.getString("command_id")
                val firstClaim = claimedIds.add(cid)
                KernelResult.Success(JSONObject().put("claimed", firstClaim))
            }
            "computers.approveCommand" -> {
                val cid = params.getString("command_id")
                val approved = params.getBoolean("approved")
                approvedCalls += cid to approved
                KernelResult.Success(
                    JSONObject()
                        .put("command_id", cid)
                        .put("node_id", "node-android-1")
                        .put("target_device_id", "dev-android-1")
                        .put("caller_label", "Fabushi AI")
                        .put("requires_user_approval", false)
                        .put("approved", approved)
                        .put("operation", JSONObject().put("op", "gui_input").put("action", "tap").put("x", 10).put("y", 20)),
                )
            }
            "computers.completeCommand" -> {
                completedCalls += params
                KernelResult.Success(JSONObject().put("ok", true))
            }
            else -> KernelResult.Success(JSONObject())
        }
    }

    private fun dispatchedEvent(
        commandId: String,
        op: JSONObject,
        requiresApproval: Boolean = true,
        approved: Boolean = false,
    ): JSONObject = JSONObject()
        .put("type", "computer_command_dispatched")
        .put(
            "command",
            JSONObject()
                .put("command_id", commandId)
                .put("node_id", "node-android-1")
                .put("target_device_id", "dev-android-1")
                .put("caller_bot_id", 777000L)
                .put("caller_label", "Fabushi AI")
                .put("requires_user_approval", requiresApproval)
                .put("approved", approved)
                .put("operation", op),
        )

    @Test
    fun enforcesAllFourRunPoliciesApprovalLifecycleCancellationAndAtMostOnceDedupe() = runTest {
        val transport = FakeComputerTransport()
        val driver = FakePhoneDriver()
        val client = KernelClient(transport, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        val bridge = PhoneControlBridge(client, driver, backgroundScope)

        val reg = bridge.registerDevice("Pixel 9", "Android 15", "1080x2400", "dev-android-1").getOrThrow()
        assertEquals("node-android-1", reg.nodeId)
        assertEquals(PhoneRunPolicy.ASK_EVERY_TIME, bridge.runPolicy.value)

        bridge.setEnabled(true)
        bridge.start("dev-android-1")
        client.startEventPump(backgroundScope)

        // 1. ASK_EVERY_TIME gates even read-only ops until user approves
        transport.enqueueEvent(dispatchedEvent("cmd-ask-1", JSONObject().put("op", "gui_input").put("action", "tap")))
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, bridge.pendingApprovals.value.size)
        assertTrue(driver.executedOps.isEmpty())

        // User approves -> approveCommand -> claimCommand -> driver.execute -> completeCommand
        bridge.approveCommand("cmd-ask-1")
        runCurrent()
        assertTrue(bridge.pendingApprovals.value.isEmpty())
        assertEquals(listOf("gui_input"), driver.executedOps)
        assertEquals(1, transport.completedCalls.size)
        assertEquals("cmd-ask-1", transport.completedCalls.last().getString("command_id"))

        // Duplicate delivery of already-claimed command MUST NOT execute twice (At-Most-Once)
        transport.enqueueEvent(
            dispatchedEvent("cmd-ask-1", JSONObject().put("op", "gui_input"), requiresApproval = false, approved = true),
        )
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, driver.executedOps.size)

        // 2. ALLOW_READ_ONLY auto-executes capture_screen & accessibility_tree, gates gui_input
        bridge.updatePolicy(PhoneRunPolicy.ALLOW_READ_ONLY).getOrThrow()
        transport.enqueueEvent(dispatchedEvent("cmd-ro-1", JSONObject().put("op", "capture_screen")))
        transport.enqueueEvent(dispatchedEvent("cmd-ro-2", JSONObject().put("op", "accessibility_tree")))
        transport.enqueueEvent(dispatchedEvent("cmd-mut-1", JSONObject().put("op", "gui_input").put("action", "tap")))
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(listOf("gui_input", "capture_screen", "accessibility_tree"), driver.executedOps)
        assertEquals(listOf("cmd-mut-1"), bridge.pendingApprovals.value.map { it.commandId })

        // ComputerCommandCancelled immediately dismisses pending banner
        transport.enqueueEvent(
            JSONObject()
                .put("type", "computer_command_cancelled")
                .put("command_id", "cmd-mut-1")
                .put("computer_id", "node-android-1"),
        )
        advanceTimeBy(200L)
        runCurrent()
        assertTrue(bridge.pendingApprovals.value.isEmpty())

        // 3. ALWAYS_ALLOW_AUTHORIZED auto-executes authorized commands (requiresUserApproval=false)
        bridge.updatePolicy(PhoneRunPolicy.ALWAYS_ALLOW_AUTHORIZED).getOrThrow()
        transport.enqueueEvent(
            dispatchedEvent("cmd-auto-1", JSONObject().put("op", "gui_input").put("action", "swipe"), requiresApproval = false),
        )
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(4, driver.executedOps.size)

        // 4. DISABLED auto-denies incoming commands without executing driver
        bridge.updatePolicy(PhoneRunPolicy.DISABLED).getOrThrow()
        transport.enqueueEvent(dispatchedEvent("cmd-denied-1", JSONObject().put("op", "capture_screen")))
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(4, driver.executedOps.size)
        assertTrue(transport.approvedCalls.any { it.first == "cmd-denied-1" && !it.second })
        assertFalse(bridge.pendingApprovals.value.any { it.commandId == "cmd-denied-1" })

        client.stopEventPump()
        bridge.stop()
    }
}
