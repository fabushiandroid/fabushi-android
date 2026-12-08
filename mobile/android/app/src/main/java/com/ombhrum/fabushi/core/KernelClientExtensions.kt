package com.ombhrum.fabushi.core

import com.ombhrum.fabushi.model.*
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
// 6. Scheduled Tasks & Workflows (workflows.*)
// ============================================================================

suspend fun KernelClient.listWorkflows(
    botId: String? = null,
    enabledOnly: Boolean = false,
): Result<List<WorkflowSummary>> = call(
    "workflows.list",
    JSONObject().put("enabled_only", enabledOnly).apply { botId?.let { put("bot_id", it) } },
) { it.optJSONArray("workflows").mapObjects(KernelParsers::parseWorkflow) }

suspend fun KernelClient.getWorkflow(workflowId: String): Result<WorkflowSummary> = call(
    "workflows.get",
    JSONObject().put("workflow_id", workflowId),
) { KernelParsers.parseWorkflow(it) }

suspend fun KernelClient.createWorkflow(
    name: String,
    description: String,
    ownerBotId: String? = null,
    scheduleExpression: String? = null,
    timezone: String? = null,
    misfirePolicy: String = "run_once_on_wake",
    enabled: Boolean = true,
): Result<WorkflowSummary> = call(
    "workflows.create",
    JSONObject()
        .put("name", name)
        .put("description", description)
        .put("misfire_policy", misfirePolicy)
        .put("enabled", enabled)
        .apply {
            ownerBotId?.takeIf { it.isNotBlank() }?.let { put("owner_bot_id", it) }
            scheduleExpression?.takeIf { it.isNotBlank() }?.let { put("schedule", it) }
            timezone?.takeIf { it.isNotBlank() }?.let { put("timezone", it) }
        },
) { KernelParsers.parseWorkflow(it) }

suspend fun KernelClient.updateWorkflow(
    workflowId: String,
    name: String? = null,
    description: String? = null,
    scheduleExpression: String? = null,
    timezone: String? = null,
    enabled: Boolean? = null,
): Result<WorkflowSummary> = call(
    "workflows.update",
    JSONObject().put("workflow_id", workflowId).apply {
        name?.let { put("name", it) }
        description?.let { put("description", it) }
        scheduleExpression?.let { put("schedule", it) }
        timezone?.let { put("timezone", it) }
        enabled?.let { put("enabled", it) }
    },
) { KernelParsers.parseWorkflow(it) }

suspend fun KernelClient.deleteWorkflow(workflowId: String): Result<Unit> =
    callUnit("workflows.delete", JSONObject().put("workflow_id", workflowId))

suspend fun KernelClient.pauseWorkflow(workflowId: String): Result<WorkflowSummary> =
    call("workflows.pause", JSONObject().put("workflow_id", workflowId)) { KernelParsers.parseWorkflow(it) }

suspend fun KernelClient.resumeWorkflow(workflowId: String): Result<WorkflowSummary> =
    call("workflows.resume", JSONObject().put("workflow_id", workflowId)) { KernelParsers.parseWorkflow(it) }

suspend fun KernelClient.runWorkflow(workflowId: String, dryRun: Boolean = false): Result<WorkflowRunRecord> = call(
    "workflows.run",
    JSONObject().put("workflow_id", workflowId).put("dry_run", dryRun),
) { KernelParsers.parseWorkflowRun(it) }

suspend fun KernelClient.listWorkflowRuns(workflowId: String, limit: Int = 20): Result<List<WorkflowRunRecord>> = call(
    "workflows.listRuns",
    JSONObject().put("workflow_id", workflowId).put("limit", limit),
) { it.optJSONArray("runs").mapObjects(KernelParsers::parseWorkflowRun) }

suspend fun KernelClient.resumeWorkflowRun(
    runId: String,
    approved: Boolean,
    note: String? = null,
): Result<WorkflowRunRecord> = call(
    "workflows.resumeRun",
    JSONObject().put("run_id", runId).put("approved", approved).apply {
        note?.takeIf { it.isNotBlank() }?.let { put("note", it) }
    },
) { KernelParsers.parseWorkflowRun(it) }

suspend fun KernelClient.previewSchedule(
    expression: String,
    timezone: String? = null,
    count: Int = 5,
): Result<List<SchedulePreviewItem>> = call(
    "workflows.previewSchedule",
    JSONObject().put("expression", expression).put("count", count).apply {
        timezone?.takeIf { it.isNotBlank() }?.let { put("timezone", it) }
    },
) {
    it.optJSONArray("runs").mapObjects { r ->
        SchedulePreviewItem(
            timestampMs = r.optLong("fire_at_ms", r.optLong("timestamp_ms", 0L)),
            formatted = r.optString("formatted", r.optString("iso", "")),
        )
    }
}

suspend fun KernelClient.listCron(botId: Long? = null): Result<List<CronJobSummary>> = call(
    "workflows.listCron",
    JSONObject().apply { botId?.let { put("bot_id", it) } },
) { it.optJSONArray("jobs").mapObjects(KernelParsers::parseCronJob) }

suspend fun KernelClient.saveCron(
    name: String,
    schedule: String,
    prompt: String,
    jobId: String? = null,
    botId: Long? = null,
    chatId: Long? = null,
    enabled: Boolean = true,
): Result<CronJobSummary> = call(
    "workflows.saveCron",
    JSONObject()
        .put("name", name)
        .put("schedule", schedule)
        .put("prompt", prompt)
        .put("enabled", enabled)
        .apply {
            jobId?.let { put("job_id", it) }
            botId?.let { put("bot_id", it) }
            chatId?.let { put("chat_id", it) }
        },
) { KernelParsers.parseCronJob(it) }

suspend fun KernelClient.deleteCron(jobId: String, botId: Long? = null): Result<Unit> = callUnit(
    "workflows.deleteCron",
    JSONObject().put("job_id", jobId).apply { botId?.let { put("bot_id", it) } },
)

suspend fun KernelClient.runCron(jobId: String, botId: Long? = null): Result<Unit> = callUnit(
    "workflows.runCron",
    JSONObject().put("job_id", jobId).apply { botId?.let { put("bot_id", it) } },
)

// ============================================================================
// 7. Unified Phone Control / Computers (computers.*)
// ============================================================================

suspend fun KernelClient.registerLocalComputer(
    displayName: String,
    osName: String,
    resolution: String,
    ipAddress: String = "127.0.0.1",
    deviceId: String? = null,
): Result<ComputerNodeRecord> = call(
    "computers.registerLocal",
    JSONObject()
        .put("display_name", displayName)
        .put("ip_address", ipAddress)
        .put("os_name", osName)
        .put("resolution", resolution)
        .apply { deviceId?.let { put("device_id", it) } },
) { KernelParsers.parseComputerNode(it) }

suspend fun KernelClient.listComputers(): Result<Pair<List<ComputerNodeRecord>, List<PendingPhoneCommand>>> =
    call("computers.list") {
        Pair(
            it.optJSONArray("computers").mapObjects(KernelParsers::parseComputerNode),
            it.optJSONArray("pending_approvals").mapObjects(KernelParsers::parsePendingPhoneCommand),
        )
    }

suspend fun KernelClient.updateComputerPolicy(
    nodeId: String,
    runPolicy: PhoneRunPolicy? = null,
    displayName: String? = null,
): Result<ComputerNodeRecord> = call(
    "computers.updatePolicy",
    JSONObject().put("node_id", nodeId).apply {
        runPolicy?.let { put("run_policy", it.wire) }
        displayName?.let { put("display_name", it) }
    },
) { KernelParsers.parseComputerNode(it) }

suspend fun KernelClient.pollComputerCommands(): Result<List<PendingPhoneCommand>> = call("computers.pollCommands") {
    it.optJSONArray("commands").mapObjects(KernelParsers::parsePendingPhoneCommand)
}

suspend fun KernelClient.approveComputerCommand(commandId: String, approved: Boolean): Result<PendingPhoneCommand> = call(
    "computers.approveCommand",
    JSONObject().put("command_id", commandId).put("approved", approved),
) { KernelParsers.parsePendingPhoneCommand(it) }

suspend fun KernelClient.completeComputerCommand(
    commandId: String,
    nodeId: String,
    result: PhoneCommandResult,
): Result<Unit> = callUnit(
    "computers.completeCommand",
    JSONObject()
        .put("command_id", commandId)
        .put("node_id", nodeId)
        .put("ok", result.ok)
        .put("exit_code", result.exitCode)
        .put("stdout", result.stdout)
        .put("stderr", result.stderr)
        .put("entries", JSONArray(result.entries))
        .put("duration_ms", result.durationMs)
        .apply { result.dataUrl?.let { put("data_url", it) } },
)

suspend fun KernelClient.claimComputerCommand(commandId: String): Result<Boolean> = call(
    "computers.claimCommand",
    JSONObject().put("command_id", commandId),
) { it.optBoolean("claimed", false) }

// ============================================================================
// 8. Billing & Marketplace (billing.*, marketplace.*)
// ============================================================================

suspend fun KernelClient.billingPlans(): Result<List<SubscriptionPlan>> = call("billing.plans") {
    it.optJSONArray("plans").mapObjects { p ->
        val monthlyCents = p.optLongOrNull("monthly_usd_micros")?.div(10_000L)
            ?: p.optLong("price_monthly_cents", 0L)
        SubscriptionPlan(
            planId = p.optNonBlank("plan_id") ?: p.optString("id", ""),
            name = p.optString("name", ""),
            priceMonthlyCents = monthlyCents,
            currency = p.optString("currency", "USD"),
            description = p.optString("description", ""),
            features = p.optJSONArray("features").toStringList(),
        )
    }
}

suspend fun KernelClient.billingSummary(): Result<BillingSummary> = call("billing.summary") {
    val sub = it.optJSONObject("subscription")
    val planId = sub?.optNonBlank("plan_id")
        ?: it.optNonBlank("plan_tier")
        ?: it.optNonBlank("plan_id")
        ?: "free"
    val balanceCents = it.optLongOrNull("credit_balance_micros")?.div(10_000L)
        ?: it.optLong("credit_balance_cents", it.optLong("balance_cents", 0L))
    BillingSummary(
        planId = planId,
        planName = sub?.optNonBlank("plan_name")
            ?: it.optNonBlank("plan_name")
            ?: planId.replaceFirstChar { ch -> ch.uppercase() },
        status = sub?.optNonBlank("status") ?: it.optString("status", "active"),
        creditBalanceCents = balanceCents,
        currency = it.optString("currency", "USD"),
        renewsAtMs = sub?.optLongOrNull("current_period_end_ms")
            ?: sub?.optLongOrNull("renews_at_ms")
            ?: it.optLongOrNull("renews_at_ms"),
    )
}

suspend fun KernelClient.billingUsage(): Result<UsageSummary> = call("billing.usage") {
    val lim = it.optJSONObject("limits") ?: it
    val go = lim.optJSONObject("go") ?: it.optJSONObject("go_usage")
    val firstBudget = lim.optJSONArray("budgets")?.optJSONObject(0)
    val usedPct = when {
        lim.has("used_percent") -> lim.optDouble("used_percent", 0.0)
        go != null -> go.optDouble("used_percent", go.optDouble("five_hour_used_percent", 0.0))
        firstBudget != null -> {
            val limitMicros = firstBudget.optLong("limit_micros", 0L)
            val spentMicros = firstBudget.optLong("spent_micros", 0L)
            if (limitMicros > 0L) (spentMicros.toDouble() * 100.0 / limitMicros.toDouble()).coerceIn(0.0, 100.0) else 0.0
        }
        else -> 0.0
    }
    val creditMicros = lim.optLongOrNull("credit_balance_micros")
    val remaining = lim.optNonBlank("remaining_label")
        ?: go?.optNonBlank("remaining_label")
        ?: creditMicros?.let { m -> "\$%.2f".format(m.toDouble() / 1_000_000.0) }
        ?: ""
    val period = lim.optNonBlank("period_label")
        ?: firstBudget?.optNonBlank("window")
        ?: lim.optJSONObject("workspace")?.optNonBlank("plan_tier")
        ?: ""
    UsageSummary(
        usedPercent = usedPct,
        remainingLabel = remaining,
        periodLabel = period,
        isLimited = lim.optBoolean("is_limited", go?.optBoolean("is_limited", false) ?: false),
    )
}

suspend fun KernelClient.listByok(): Result<List<ByokProvider>> = call("billing.listByok") {
    it.optJSONArray("providers").mapObjects { p ->
        val id = p.optNonBlank("slug") ?: p.optNonBlank("provider_id") ?: p.optString("id", "")
        ByokProvider(
            providerId = id,
            displayName = p.optNonBlank("display_name") ?: id,
            baseUrl = p.optString("base_url", ""),
            maskedKey = p.optNonBlank("masked_key") ?: "••••",
            models = p.optJSONArray("models").toStringList(),
            enabled = p.optBoolean("enabled", true),
        )
    }
}

suspend fun KernelClient.upsertByok(
    providerId: String,
    displayName: String,
    apiKey: String,
    baseUrl: String? = null,
    models: List<String> = emptyList(),
): Result<ByokProvider> = call(
    "billing.upsertByok",
    JSONObject()
        .put("provider_id", providerId)
        .put("display_name", displayName)
        .put("api_key", apiKey)
        .put("models", JSONArray(models))
        .apply { baseUrl?.takeIf { it.isNotBlank() }?.let { put("base_url", it) } },
) {
    val id = it.optNonBlank("slug") ?: it.optNonBlank("provider_id") ?: providerId
    ByokProvider(
        providerId = id,
        displayName = it.optNonBlank("display_name") ?: displayName,
        baseUrl = it.optString("base_url", baseUrl.orEmpty()),
        maskedKey = it.optNonBlank("masked_key") ?: "••••",
        models = it.optJSONArray("models").toStringList().ifEmpty { models },
    )
}

suspend fun KernelClient.deleteByok(providerId: String): Result<Unit> =
    callUnit("billing.deleteByok", JSONObject().put("provider_id", providerId))

suspend fun KernelClient.listApiKeys(): Result<List<ApiKeyRecord>> = call("billing.listApiKeys") {
    it.optJSONArray("keys").mapObjects { k ->
        ApiKeyRecord(
            keyId = k.optNonBlank("key_id") ?: k.optString("id", ""),
            name = k.optString("name", ""),
            prefix = k.optNonBlank("key_prefix") ?: k.optString("prefix", ""),
            scope = k.optNonBlank("permission_level") ?: k.optString("scope", "default"),
            createdAtMs = k.optLong("created_at_ms", 0L),
        )
    }
}

suspend fun KernelClient.createApiKey(name: String, scope: String = "default"): Result<Pair<ApiKeyRecord, String>> = call(
    "billing.createApiKey",
    JSONObject().put("name", name).put("scope", scope),
) {
    val k = it.optJSONObject("key") ?: it
    val plaintext = it.optNonBlank("plaintext_key")
        ?: it.optNonBlank("secret_once")
        ?: k.optNonBlank("secret_once")
        ?: k.optNonBlank("plaintext_key")
        ?: ""
    Pair(
        ApiKeyRecord(
            keyId = k.optNonBlank("key_id") ?: k.optString("id", ""),
            name = k.optString("name", name),
            prefix = k.optNonBlank("key_prefix") ?: k.optString("prefix", ""),
            scope = k.optNonBlank("permission_level") ?: k.optString("scope", scope),
            createdAtMs = k.optLong("created_at_ms", System.currentTimeMillis()),
        ),
        plaintext,
    )
}

suspend fun KernelClient.revokeApiKey(keyId: String): Result<Unit> =
    callUnit("billing.revokeApiKey", JSONObject().put("key_id", keyId))

suspend fun KernelClient.billingCheckout(
    kind: String,
    planId: String? = null,
    amountCents: Long? = null,
    paymentRail: String? = null,
): Result<String> = call(
    "billing.checkout",
    JSONObject().put("kind", kind).apply {
        planId?.let { put("plan_id", it) }
        amountCents?.let { put("amount_cents", it) }
        paymentRail?.let { put("payment_rail", it) }
    },
) { it.optNonBlank("checkout_url") ?: it.optNonBlank("qr_code_url") ?: it.optString("url", "") }

suspend fun KernelClient.redeemCode(code: String): Result<String> = call(
    "billing.redeemCode",
    JSONObject().put("code", code),
) {
    it.optNonBlank("message")
        ?: it.optNonBlank("granted_plan")?.let { plan -> "已兑换套餐: $plan" }
        ?: "兑换成功"
}

suspend fun KernelClient.marketplaceCatalog(
    category: String? = null,
    query: String? = null,
): Result<List<MarketplaceItem>> = call(
    "marketplace.catalog",
    JSONObject().apply {
        category?.let { put("category", it) }
        query?.takeIf { it.isNotBlank() }?.let { put("query", it) }
    },
) {
    it.optJSONArray("apps").mapObjects { a ->
        val itemId = a.optNonBlank("appId")
            ?: a.optNonBlank("app_id")
            ?: a.optNonBlank("slug")
            ?: a.optString("id", "")
        MarketplaceItem(
            id = itemId,
            name = a.optString("name", ""),
            description = a.optNonBlank("zhDescription")
                ?: a.optNonBlank("zh_description")
                ?: a.optString("description", ""),
            category = a.optString("category", category ?: "apps"),
            verified = a.optBoolean("verified", a.optBoolean("isOfficial", false)),
            connected = a.optBoolean("connected", false),
            authType = a.optNonBlank("authType") ?: a.optNonBlank("auth_type") ?: "none",
        )
    }
}

suspend fun KernelClient.marketplaceListApps(): Result<List<MarketplaceConnection>> = call("marketplace.listApps") {
    it.optJSONArray("connections").mapObjects { c ->
        val appId = c.optNonBlank("appId") ?: c.optString("app_id", "")
        val connId = c.optNonBlank("connectionId")
            ?: c.optNonBlank("connection_id")
            ?: c.optNonBlank("mcpServerId")
            ?: c.optNonBlank("mcp_server_id")
            ?: c.optNonBlank("id")
            ?: appId
        MarketplaceConnection(
            connectionId = connId,
            appId = appId,
            name = c.optNonBlank("name") ?: appId,
            status = c.optString("status", "connected"),
        )
    }
}

suspend fun KernelClient.marketplaceConnectApp(
    appId: String,
    config: JSONObject? = null,
): Result<MarketplaceConnection> = call(
    "marketplace.connectApp",
    JSONObject().put("app_id", appId).apply { config?.let { put("config", it) } },
) {
    val resolvedAppId = it.optNonBlank("appId") ?: it.optNonBlank("app_id") ?: appId
    val connId = it.optNonBlank("connectionId")
        ?: it.optNonBlank("connection_id")
        ?: it.optNonBlank("mcpServerId")
        ?: it.optNonBlank("mcp_server_id")
        ?: it.optNonBlank("id")
        ?: resolvedAppId
    MarketplaceConnection(
        connectionId = connId,
        appId = resolvedAppId,
        name = it.optNonBlank("name") ?: resolvedAppId,
        status = it.optString("status", "connected"),
    )
}

suspend fun KernelClient.marketplaceDisconnectApp(connectionId: String): Result<Unit> =
    callUnit("marketplace.disconnectApp", JSONObject().put("connection_id", connectionId))

suspend fun KernelClient.marketplaceInstallAgent(agentId: String): Result<Unit> =
    callUnit("marketplace.installAgent", JSONObject().put("agent_id", agentId))

suspend fun KernelClient.marketplaceInstallSkill(skillId: String, botId: Long? = null): Result<Unit> = callUnit(
    "marketplace.installSkill",
    JSONObject().put("skill_id", skillId).apply { botId?.let { put("bot_id", it) } },
)

suspend fun KernelClient.marketplaceStartOAuth(
    appId: String,
    redirectUri: String? = null,
): Result<OAuthStartResult> = call(
    "marketplace.startOAuth",
    JSONObject().put("app_id", appId).apply { redirectUri?.let { put("redirect_uri", it) } },
) {
    OAuthStartResult(
        attemptId = it.optNonBlank("attemptId") ?: it.optString("attempt_id", ""),
        authorizeUrl = it.optNonBlank("authorizeUrl") ?: it.optString("authorize_url", ""),
    )
}

// ============================================================================
// 9. Vault & Resilience (vault.*, resilience.*)
// ============================================================================

suspend fun KernelClient.vaultGetEnvelope(): Result<VaultEnvelopeStatus> = call("vault.getEnvelope") {
    val env = it.optJSONObject("envelope")
    VaultEnvelopeStatus(
        initialized = env != null,
        kdfAlgorithm = env?.optString("kdf_alg", "").orEmpty(),
        updatedAtMs = env?.optLongOrNull("updated_at_ms"),
    )
}

suspend fun KernelClient.vaultInitEnvelope(envelope: JSONObject): Result<VaultEnvelopeStatus> = call(
    "vault.initEnvelope",
    JSONObject().put("envelope", envelope),
) { VaultEnvelopeStatus(initialized = true) }

suspend fun KernelClient.vaultRequestDeviceSync(deviceLabel: String = "Fabushi Android"): Result<String> = call(
    "vault.requestDeviceSync",
    JSONObject().put("device_label", deviceLabel),
) {
    it.optNonBlank("verification_code")
        ?: it.optNonBlank("sync_code")
        ?: it.optString("request_id", "")
}

suspend fun KernelClient.sanitizeError(message: String, status: Int? = null): Result<KernelError> = call(
    "resilience.sanitizeError",
    JSONObject().put("message", message).apply { status?.let { put("status", it) } },
) {
    KernelError(
        code = it.optString("code", "error"),
        message = it.optString("message", message),
        retryable = it.optBoolean("retryable", false),
        httpStatus = status,
    )
}

suspend fun KernelClient.nextAttempt(scope: String): Result<Long> =
    call("resilience.nextAttempt", JSONObject().put("scope", scope)) { it.optLong("attempt", 0L) }

suspend fun KernelClient.checkAttempt(scope: String, attempt: Long): Result<Boolean> = call(
    "resilience.checkAttempt",
    JSONObject().put("scope", scope).put("attempt", attempt),
) { it.optBoolean("current", false) }

suspend fun KernelClient.draftSave(chatId: Long, text: String, replyTo: Long? = null): Result<Unit> = callUnit(
    "resilience.draftSave",
    JSONObject().put("chat_id", chatId).put("text", text).apply { replyTo?.let { put("reply_to", it) } },
)

suspend fun KernelClient.draftLoad(chatId: Long): Result<String?> =
    call("resilience.draftLoad", JSONObject().put("chat_id", chatId)) { it.optNonBlank("text") }

suspend fun KernelClient.draftDelete(chatId: Long): Result<Unit> =
    callUnit("resilience.draftDelete", JSONObject().put("chat_id", chatId))

// ============================================================================
// 10. App Preferences & Storage (app.*)
// ============================================================================

suspend fun KernelClient.getPreferences(): Result<AppPreferences> =
    call("app.getPreferences") { KernelParsers.parsePreferences(it) }

suspend fun KernelClient.setPreferences(patch: JSONObject): Result<AppPreferences> =
    call("app.setPreferences", patch) { KernelParsers.parsePreferences(it) }

suspend fun KernelClient.storageStats(): Result<StorageStats> = call("app.storageStats") {
    StorageStats(
        dbBytes = it.optLong("db_bytes", 0L),
        mediaCacheBytes = it.optLong("media_cache_bytes", 0L),
        totalBytes = it.optLong("total_bytes", 0L),
        cachedChats = it.optInt("cached_chats", 0),
    )
}

suspend fun KernelClient.clearCache(includeMedia: Boolean = true): Result<Long> = call(
    "app.clearCache",
    JSONObject().put("include_media", includeMedia),
) { it.optLong("cleared_bytes", 0L) }
