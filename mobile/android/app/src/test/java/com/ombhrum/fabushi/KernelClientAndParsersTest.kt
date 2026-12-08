@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.ombhrum.fabushi

import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.*
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KernelClientAndParsersTest {

    private class RecordingTransport(
        private val handler: (String, JSONObject) -> KernelResult,
    ) : KernelTransport {
        val calls = mutableListOf<Pair<String, JSONObject>>()

        override fun invoke(method: String, params: JSONObject): KernelResult {
            calls += method to params
            return handler(method, params)
        }
    }

    @Test
    fun parseEnvelopeHandlesSuccessFailureAndMalformedJson() {
        val ok = MahayanaHost.parseEnvelope("""{"ok":true,"data":{"authenticated":true,"user_id":42}}""")
        assertTrue(ok is KernelResult.Success)
        assertEquals(42L, (ok as KernelResult.Success).asObject().getLong("user_id"))

        val err = MahayanaHost.parseEnvelope(
            """{"ok":false,"error":{"code":"unauthorized","message":"Token expired","retryable":false,"http_status":401}}""",
        )
        assertTrue(err is KernelResult.Failure)
        val ke = (err as KernelResult.Failure).error
        assertEquals("unauthorized", ke.code)
        assertEquals("Token expired", ke.message)
        assertFalse(ke.retryable)
        assertEquals(401, ke.httpStatus)

        val bad = MahayanaHost.parseEnvelope("not-json")
        assertTrue(bad is KernelResult.Failure)
        assertEquals("invalid_json", (bad as KernelResult.Failure).error.code)
    }

    @Test
    fun pollEventsParsesAll15Section18HostEventVariants() = runTest {
        val eventsJson = JSONArray()
            .put(JSONObject().put("type", "ws_status").put("status", "connected").put("detail", "ok"))
            .put(
                JSONObject()
                    .put("type", "message_new")
                    .put("chat_id", 100L)
                    .put("pts", 11L)
                    .put(
                        "message",
                        JSONObject()
                            .put("message_id", 501L)
                            .put("sender_id", 777000L)
                            .put("text", "Hello from bot")
                            .put("date_ms", 1700000001L)
                            .put("is_streaming", true),
                    ),
            )
            .put(
                JSONObject()
                    .put("type", "message_edit")
                    .put("chat_id", 100L)
                    .put("pts", 12L)
                    .put(
                        "message",
                        JSONObject()
                            .put("message_id", 501L)
                            .put("sender_id", 777000L)
                            .put("text", "Hello from bot — updated")
                            .put("is_streaming", true),
                    ),
            )
            .put(
                JSONObject()
                    .put("type", "message_delete")
                    .put("chat_id", 100L)
                    .put("pts", 13L)
                    .put("message_ids", JSONArray(listOf(500L))),
            )
            .put(JSONObject().put("type", "typing").put("chat_id", 100L).put("user_id", 777000L).put("action", "typing"))
            .put(JSONObject().put("type", "read_history").put("chat_id", 100L).put("max_id", 501L).put("outbox", true))
            .put(
                JSONObject()
                    .put("type", "reaction_updated")
                    .put("chat_id", 100L)
                    .put("message_id", 501L)
                    .put("reactions", JSONArray().put(JSONObject().put("emoji", "👍").put("count", 2).put("chosen", true))),
            )
            .put(JSONObject().put("type", "pinned_changed").put("chat_id", 100L).put("pinned_ids", JSONArray(listOf(501L))))
            .put(
                JSONObject()
                    .put("type", "poll_updated")
                    .put("chat_id", 100L)
                    .put("message_id", 502L)
                    .put(
                        "poll",
                        JSONObject()
                            .put("poll_id", 900L)
                            .put("question", "Ship v3.0?")
                            .put("total_voters", 3)
                            .put("options", JSONArray().put(JSONObject().put("id", 0).put("text", "Yes").put("voter_count", 3))),
                    ),
            )
            .put(JSONObject().put("type", "draft_updated").put("chat_id", 100L).put("text", "wip draft"))
            .put(JSONObject().put("type", "pts_gap").put("chat_id", 100L).put("local_pts", 10L).put("remote_pts", 20L))
            .put(
                JSONObject()
                    .put("type", "computer_command_dispatched")
                    .put(
                        "command",
                        JSONObject()
                            .put("command_id", "cmd-1")
                            .put("node_id", "node-android")
                            .put("target_device_id", "dev-1")
                            .put("caller_bot_id", 777000L)
                            .put("caller_label", "Fabushi AI")
                            .put("requires_user_approval", true)
                            .put("approved", false)
                            .put("operation", JSONObject().put("op", "capture_screen")),
                    ),
            )
            .put(
                JSONObject()
                    .put("type", "computer_command_cancelled")
                    .put("command_id", "cmd-1")
                    .put("computer_id", "node-android"),
            )
            .put(JSONObject().put("type", "ws_ack").put("client_nonce", 999L).put("message_id", 503L).put("pts", 14L))
            .put(JSONObject().put("type", "ws_error").put("code", 401).put("message", "expired"))

        val transport = RecordingTransport { method, _ ->
            assertEquals("sync.pollEvents", method)
            KernelResult.Success(
                JSONObject()
                    .put("events", eventsJson)
                    .put("dropped_count", 2L)
                    .put("ws_status", "connected"),
            )
        }
        val client = KernelClient(transport, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
        val batch = client.pollEvents(maxEvents = 64, timeoutMs = 100L).getOrThrow()

        assertEquals(15, batch.events.size)
        assertEquals(2L, batch.droppedCount)
        assertEquals(WsConnectionStatus.CONNECTED, batch.wsStatus)
        assertTrue(batch.events[0] is HostEvent.WsStatus)
        assertEquals("Hello from bot", (batch.events[1] as HostEvent.MessageNew).message.text)
        assertTrue((batch.events[2] as HostEvent.MessageEdit).message.isStreaming)
        assertEquals(listOf(500L), (batch.events[3] as HostEvent.MessageDelete).messageIds)
        assertEquals(777000L, (batch.events[4] as HostEvent.Typing).userId)
        assertTrue((batch.events[5] as HostEvent.ReadHistory).outbox)
        assertEquals("👍", (batch.events[6] as HostEvent.ReactionUpdated).reactions.single().emoji)
        assertEquals(listOf(501L), (batch.events[7] as HostEvent.PinnedChanged).pinnedIds)
        assertEquals("Ship v3.0?", (batch.events[8] as HostEvent.PollUpdated).poll.question)
        assertEquals("wip draft", (batch.events[9] as HostEvent.DraftUpdated).draftText)
        assertEquals(20L, (batch.events[10] as HostEvent.PtsGap).remotePts)
        assertEquals("cmd-1", (batch.events[11] as HostEvent.ComputerCommandDispatched).command.commandId)
        assertEquals("cmd-1", (batch.events[12] as HostEvent.ComputerCommandCancelled).commandId)
        assertEquals(999L, (batch.events[13] as HostEvent.WsAck).clientNonce)
        assertEquals(401, (batch.events[14] as HostEvent.WsError).code)
    }

    @Test
    fun workflowsBillingAndComputersRpcsParseAndPropagateErrorsCleanly() = runTest {
        val transport = RecordingTransport { method, _ ->
            when (method) {
                "workflows.list" -> KernelResult.Success(
                    JSONObject().put(
                        "workflows",
                        JSONArray().put(
                            JSONObject()
                                .put("workflow_id", "wf-morning")
                                .put("name", "Morning Digest")
                                .put("owner_bot_id", "777000")
                                .put("enabled", true)
                                .put("schedule", JSONObject().put("expression", "30 8 * * *").put("timezone", "Asia/Shanghai"))
                                .put("next_run_formatted", "Tomorrow 08:30"),
                        ),
                    ),
                )
                "workflows.run" -> KernelResult.Success(
                    JSONObject()
                        .put("run_id", "run-99")
                        .put("workflow_id", "wf-morning")
                        .put("status", "awaiting_approval")
                        .put("pending_approval_reason", "Approve external email send"),
                )
                "billing.listByok" -> KernelResult.Success(
                    JSONObject().put(
                        "providers",
                        JSONArray().put(
                            JSONObject()
                                .put("provider_id", "openai")
                                .put("display_name", "OpenAI")
                                .put("masked_key", "sk-••••99")
                                .put("models", JSONArray(listOf("gpt-5", "o3"))),
                        ),
                    ),
                )
                "billing.summary" -> KernelResult.Failure(KernelError("rate_limited", "Try later", retryable = true, httpStatus = 429))
                else -> KernelResult.Success(JSONObject())
            }
        }
        val client = KernelClient(transport, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

        val workflows = client.listWorkflows().getOrThrow()
        assertEquals(1, workflows.size)
        assertEquals("wf-morning", workflows[0].workflowId)
        assertEquals("30 8 * * *", workflows[0].scheduleExpression)
        assertEquals("Asia/Shanghai", workflows[0].timezone)

        val run = client.runWorkflow("wf-morning").getOrThrow()
        assertTrue(run.awaitingApproval)
        assertEquals("Approve external email send", run.pendingApprovalReason)

        val byok = client.listByok().getOrThrow()
        assertEquals(1, byok.size)
        assertEquals(listOf("gpt-5", "o3"), byok[0].models)

        val errRes = client.billingSummary()
        assertTrue(errRes.isFailure)
        val ex = errRes.exceptionOrNull() as? KernelException
        assertNotNull(ex)
        assertEquals("rate_limited", ex!!.kernelError.code)
        assertEquals(429, ex.kernelError.httpStatus)
        assertTrue(ex.kernelError.retryable)
    }
}
