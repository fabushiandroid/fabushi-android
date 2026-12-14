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

private fun parseMarketplaceItem(a: JSONObject, forcedKind: String? = null, fallbackCat: String = "apps"): MarketplaceItem {
    val itemId = a.optNonBlank("appId")
        ?: a.optNonBlank("app_id")
        ?: a.optNonBlank("slug")
        ?: a.optString("id", "")
    val kind = forcedKind ?: a.optNonBlank("kind") ?: when (fallbackCat.lowercase()) {
        "agents" -> "agent"
        "skills" -> "skill"
        else -> "connector"
    }
    return MarketplaceItem(
        id = itemId,
        name = a.optString("name", a.optString("title", itemId)),
        description = a.optNonBlank("zhDescription")
            ?: a.optNonBlank("zh_description")
            ?: a.optString("description", ""),
        category = a.optNonBlank("category") ?: fallbackCat,
        verified = a.optBoolean("verified", a.optBoolean("isOfficial", false)),
        connected = a.optBoolean("connected", false),
        authType = a.optNonBlank("authKind")
            ?: a.optNonBlank("authType")
            ?: a.optNonBlank("auth_type")
            ?: "none",
        kind = kind,
        slug = a.optNonBlank("slug") ?: itemId,
        tagline = a.optNonBlank("zhTagline") ?: a.optNonBlank("zh_tagline") ?: a.optString("tagline", ""),
        installs = a.optLong("installs", 0L),
        brandHex = a.optNonBlank("brandHex") ?: a.optNonBlank("brand_hex"),
    )
}

suspend fun KernelClient.marketplaceCatalogBundle(
    category: String? = null,
    query: String? = null,
): Result<MarketplaceCatalogBundle> = call(
    "marketplace.catalog",
    JSONObject().apply {
        category?.takeIf { it.isNotBlank() && it != "apps" && it != "agents" && it != "skills" }
            ?.let { put("category", it) }
        query?.takeIf { it.isNotBlank() }?.let { put("query", it) }
    },
) {
    val apps = it.optJSONArray("apps").mapObjects { a -> parseMarketplaceItem(a, fallbackCat = "apps") }
    val agents = it.optJSONArray("agents").mapObjects { a -> parseMarketplaceItem(a, forcedKind = "agent", fallbackCat = "agents") }
    val skills = it.optJSONArray("skills").mapObjects { a -> parseMarketplaceItem(a, forcedKind = "skill", fallbackCat = "skills") }
    val connections = it.optJSONArray("connections").mapObjects { c ->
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
    MarketplaceCatalogBundle(
        apps = apps,
        agents = agents,
        skills = skills,
        connections = connections,
        isOfflineBundled = it.optString("source", "") == "bundled_offline",
    )
}

suspend fun KernelClient.marketplaceCatalog(
    category: String? = null,
    query: String? = null,
): Result<List<MarketplaceItem>> = marketplaceCatalogBundle(category, query).map { bundle ->
    when (category?.lowercase()) {
        "apps" -> bundle.apps
        "agents" -> bundle.agents
        "skills" -> bundle.skills
        else -> bundle.allItems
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

suspend fun KernelClient.marketplaceProbeConnection(appId: String): Result<String> = call(
    "marketplace.probeConnection",
    JSONObject().put("app_id", appId),
) { it.optString("status", "ok") }

suspend fun KernelClient.marketplaceDisconnectApp(connectionId: String): Result<Unit> =
    callUnit("marketplace.disconnectApp", JSONObject().put("connection_id", connectionId))

suspend fun KernelClient.marketplaceDeleteMcp(serverId: String): Result<Unit> =
    callUnit("marketplace.deleteMcp", JSONObject().put("server_id", serverId))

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

suspend fun KernelClient.checkpointWal(): Result<Unit> = callUnit("app.checkpointWal")

suspend fun KernelClient.storageStats(): Result<StorageStats> = call("app.storageStats") {
    StorageStats(
        dbBytes = it.optLong("db_bytes", 0L),
        mediaCacheBytes = it.optLong("media_cache_bytes", 0L),
        appsBytes = it.optLong("apps_bytes", 0L),
        totalBytes = it.optLong("total_bytes", 0L),
        cachedChats = it.optInt("cached_chats", 0),
    )
}

suspend fun KernelClient.clearCache(includeMedia: Boolean = true): Result<Long> = call(
    "app.clearCache",
    JSONObject().put("include_media", includeMedia),
) { it.optLong("cleared_bytes", 0L) }

// ============================================================================
// 11. Desktop-Aligned Plugin System (plugins.*)
// ============================================================================

suspend fun KernelClient.pluginsEnsureFlagship(force: Boolean = false): Result<InstalledPlugin?> = call(
    "plugins.ensureFlagship",
    JSONObject().put("force", force),
) { it.optJSONObject("plugin")?.let(KernelParsers::parseInstalledPlugin) }

suspend fun KernelClient.pluginsListInstalled(): Result<List<InstalledPlugin>> = call("plugins.listInstalled") {
    val fapps = it.optJSONArray("plugins").mapObjects(KernelParsers::parseInstalledPlugin)
    val hosted = it.optJSONArray("hosted_apps").mapObjects(KernelParsers::parseHostedAppAsPlugin)
    fapps + hosted
}

suspend fun KernelClient.pluginsListCatalog(
    query: String? = null,
    category: String? = null,
    distributionKind: String? = null,
    hasUiOnly: Boolean = false,
    swipeFeedOnly: Boolean = false,
): Result<List<PluginCatalogItem>> = call(
    "plugins.listCatalog",
    JSONObject().apply {
        query?.takeIf { it.isNotBlank() }?.let { put("query", it) }
        category?.takeIf { it.isNotBlank() }?.let { put("category", it) }
        distributionKind?.takeIf { it.isNotBlank() }?.let { put("distribution_kind", it) }
        if (hasUiOnly) put("has_ui", true)
        if (swipeFeedOnly) put("swipe_feed", true)
    },
) { it.optJSONArray("items").mapObjects(KernelParsers::parsePluginCatalogItem) }

suspend fun KernelClient.pluginsInspectArchive(
    filePath: String? = null,
    archiveBase64: String? = null,
    filenameHint: String? = null,
): Result<PluginArchivePreview> = call(
    "plugins.inspectArchive",
    JSONObject().apply {
        filePath?.let { put("file_path", it) }
        archiveBase64?.let { put("archive_base64", it) }
        filenameHint?.let { put("filename_hint", it) }
    },
) { KernelParsers.parsePluginArchivePreview(it) }

suspend fun KernelClient.pluginsInstallArchive(
    filePath: String? = null,
    archiveBase64: String? = null,
    filenameHint: String? = null,
    approvedDiff: Boolean = false,
): Result<InstalledPlugin> = call(
    "plugins.installArchive",
    JSONObject().put("approved_diff", approvedDiff).apply {
        filePath?.let { put("file_path", it) }
        archiveBase64?.let { put("archive_base64", it) }
        filenameHint?.let { put("filename_hint", it) }
    },
) { KernelParsers.parseInstalledPlugin(it.optJSONObject("plugin") ?: it) }

suspend fun KernelClient.pluginsInstallFromCatalog(
    appId: String,
    version: String? = null,
    approvedDiff: Boolean = true,
): Result<InstalledPlugin> = call(
    "plugins.installFromCatalog",
    JSONObject().put("app_id", appId).put("approved_diff", approvedDiff).apply {
        version?.takeIf { it.isNotBlank() }?.let { put("version", it) }
    },
) {
    it.optJSONObject("plugin")?.let(KernelParsers::parseInstalledPlugin)
        ?: it.optJSONObject("hosted_app")?.let(KernelParsers::parseHostedAppAsPlugin)
        ?: KernelParsers.parseInstalledPlugin(it)
}

suspend fun KernelClient.pluginsSetEnabled(appId: String, enabled: Boolean): Result<Unit> = callUnit(
    "plugins.setEnabled",
    JSONObject().put("app_id", appId).put("enabled", enabled),
)

suspend fun KernelClient.pluginsRollback(appId: String): Result<InstalledPlugin> = call(
    "plugins.rollback",
    JSONObject().put("app_id", appId),
) { KernelParsers.parseInstalledPlugin(it.optJSONObject("plugin") ?: it) }

suspend fun KernelClient.pluginsUninstall(appId: String): Result<Unit> = callUnit(
    "plugins.uninstall",
    JSONObject().put("app_id", appId),
)

suspend fun KernelClient.pluginsLaunchInfo(
    appId: String,
    interactiveMode: String = "explore",
    autoTour: Boolean = false,
    muted: Boolean = false,
    dpr: String = "auto",
): Result<PluginLaunchInfo> {
    val normalizedInteraction = when (interactiveMode.trim().lowercase()) {
        "browse" -> "browse"
        "explore", "interactive" -> "explore"
        else -> "explore"
    }
    return call(
        "plugins.launchInfo",
        JSONObject()
            .put("app_id", appId)
            .put("interaction", normalizedInteraction)
            .put("interaction_mode", normalizedInteraction)
            .put("autoplay_tour", autoTour)
            .put("auto_tour", autoTour)
            .put("muted", muted)
            .put("dpr", dpr),
    ) { KernelParsers.parsePluginLaunchInfo(it) }
}

suspend fun KernelClient.pluginsDispatchHostRpc(
    appId: String,
    requestJson: JSONObject,
): Result<JSONObject> = call(
    "plugins.dispatchHostRpc",
    JSONObject().put("app_id", appId).put("request", requestJson),
) { it }

suspend fun KernelClient.pluginsApproveOnceRpc(
    appId: String,
    method: String,
    params: JSONObject = JSONObject(),
): Result<String> = call(
    "plugins.approveOnceRpc",
    JSONObject()
        .put("app_id", appId)
        .put("method", method)
        .put("params", params),
) { it.optString("digest", "") }

suspend fun KernelClient.pluginsInvokeWasmTool(
    appId: String,
    toolName: String,
    arguments: JSONObject = JSONObject(),
): Result<JSONObject> = call(
    "plugins.invokeWasmTool",
    JSONObject().put("app_id", appId).put("tool_name", toolName).put("arguments", arguments),
) { it }

suspend fun KernelClient.pluginsRecordCrash(appId: String, reason: String): Result<JSONObject> = call(
    "plugins.recordCrash",
    JSONObject().put("app_id", appId).put("reason", reason),
) { it }

suspend fun KernelClient.pluginsSyncPull(appId: String, sinceRev: Long = 0L): Result<JSONObject> = call(
    "plugins.syncPull",
    JSONObject().put("app_id", appId).put("since_rev", sinceRev),
) { it }

suspend fun KernelClient.pluginsSyncPush(appId: String, sinceRev: Long = 0L): Result<JSONObject> = call(
    "plugins.syncPush",
    JSONObject().put("app_id", appId).put("since_rev", sinceRev),
) { it }

suspend fun KernelClient.pluginsShortcutsList(): Result<List<PersonalWebShortcut>> = call(
    "plugins.shortcutsList",
) {
    val arr = it.optJSONArray("shortcuts") ?: it.optJSONArray("items")
    arr.mapObjects(KernelParsers::parsePersonalWebShortcut)
}

suspend fun KernelClient.pluginsShortcutUpsert(
    shortcutId: String,
    name: String,
    url: String,
    iconEmoji: String = "🌐",
    category: String = "web",
): Result<PersonalWebShortcut> = call(
    "plugins.shortcutUpsert",
    JSONObject()
        .put("shortcut_id", shortcutId)
        .put("name", name)
        .put("url", url)
        .put("iconEmoji", iconEmoji)
        .put("icon_emoji", iconEmoji)
        .put("category", category),
) { KernelParsers.parsePersonalWebShortcut(it.optJSONObject("shortcut") ?: it) }

suspend fun KernelClient.pluginsShortcutDelete(shortcutId: String): Result<Unit> = callUnit(
    "plugins.shortcutDelete",
    JSONObject().put("shortcut_id", shortcutId),
)

// ============================================================================
// 12. Bot MiniApps (miniapps.*)
// ============================================================================

suspend fun KernelClient.miniAppsLaunch(
    botUsername: String,
    shortName: String? = null,
    chatId: Long? = null,
    startParam: String? = null,
    launchMode: String = "full_screen",
): Result<MiniAppLaunchResult> = call(
    "miniapps.launch",
    JSONObject().put("bot_username", botUsername.removePrefix("@")).put("launch_mode", launchMode).apply {
        shortName?.takeIf { it.isNotBlank() }?.let { put("short_name", it) }
        chatId?.let { put("chat_id", it) }
        startParam?.takeIf { it.isNotBlank() }?.let { put("start_param", it) }
    },
) { KernelParsers.parseMiniAppLaunchResult(it) }

suspend fun KernelClient.miniAppsSendAction(
    botUsername: String,
    shortName: String,
    actionId: String,
    payload: JSONObject = JSONObject(),
    chatId: Long? = null,
    actionType: String? = null,
): Result<JSONObject> {
    val widgetId = payload.optNonBlank("widget_id")
    val resolvedType = actionType?.takeIf { it.isNotBlank() } ?: when {
        actionId == "main_button" || widgetId == "main_button" -> "main_button_click"
        actionId == "secondary_button" || widgetId == "secondary_button" -> "secondary_button_click"
        actionId == "back_button" || widgetId == "back_button" -> "back_button_click"
        actionId == "settings_button" || widgetId == "settings_button" -> "settings_button_click"
        actionId == "copilot_prompt" || widgetId == "copilot_suggestion" -> "ai_copilot"
        actionId == "send_data" -> "send_data"
        else -> "widget_event"
    }
    val body = JSONObject()
        .put("bot_username", botUsername.removePrefix("@"))
        .put("short_name", shortName)
        .put("action_type", resolvedType)
        .apply {
            (widgetId ?: actionId.takeIf { it.isNotBlank() })?.let { put("widget_id", it) }
            if (resolvedType == "ai_copilot") {
                val prompt = payload.optNonBlank("prompt") ?: payload.optNonBlank("value") ?: actionId
                put("prompt", prompt)
            } else if (resolvedType == "send_data") {
                val data = payload.optNonBlank("data") ?: payload.optNonBlank("value") ?: payload.toString()
                put("data", data)
            } else if (payload.length() > 0) {
                val valueField = when {
                    payload.has("value") && !payload.isNull("value") -> payload.opt("value")
                    payload.has("checked") && !payload.isNull("checked") -> payload.opt("checked")
                    payload.has("count") && !payload.isNull("count") -> payload.opt("count")
                    else -> payload
                }
                put("value", valueField)
            }
            chatId?.let { put("chat_id", it) }
        }
    return call("miniapps.sendAction", body) { it }
}

suspend fun KernelClient.miniAppsCloudStorageGet(
    botUsername: String,
    keys: List<String>,
    shortName: String = "app",
): Result<Map<String, String>> = call(
    "miniapps.cloudStorageGet",
    JSONObject()
        .put("bot_username", botUsername.removePrefix("@"))
        .put("short_name", shortName.ifBlank { "app" })
        .put("keys", JSONArray(keys)),
) {
    val valuesObj = it.optJSONObject("items") ?: it.optJSONObject("values") ?: it
    val out = LinkedHashMap<String, String>()
    val iter = valuesObj.keys()
    while (iter.hasNext()) {
        val k = iter.next()
        if (keys.isEmpty() || k in keys) {
            out[k] = valuesObj.optString(k, "")
        }
    }
    out
}

suspend fun KernelClient.miniAppsCloudStorageSet(
    botUsername: String,
    key: String,
    value: String,
    shortName: String = "app",
): Result<Unit> = callUnit(
    "miniapps.cloudStorageSet",
    JSONObject()
        .put("bot_username", botUsername.removePrefix("@"))
        .put("short_name", shortName.ifBlank { "app" })
        .put("key", key)
        .put("value", value),
)

suspend fun KernelClient.miniAppsCloudStorageDelete(
    botUsername: String,
    key: String,
    shortName: String = "app",
): Result<Unit> = callUnit(
    "miniapps.cloudStorageDelete",
    JSONObject()
        .put("bot_username", botUsername.removePrefix("@"))
        .put("short_name", shortName.ifBlank { "app" })
        .put("key", key),
)

suspend fun KernelClient.miniAppsGetWebMcpBridgeJs(): Result<String> = call(
    "miniapps.getWebMcpBridgeJs",
) { it.optString("script", "") }

// ============================================================================
// 13. Swipe Feed, Code Scenes & AI Moderation (scenes.*, moderation.*)
// ============================================================================

suspend fun KernelClient.scenesSwipeFeed(muted: Boolean = false): Result<List<SwipeFeedItem>> = call(
    "scenes.swipeFeed",
    JSONObject().put("muted", muted),
) { it.optJSONArray("items").mapObjects(KernelParsers::parseSwipeFeedItem) }

suspend fun KernelClient.scenesPrepareSwipeItem(
    appId: String,
    version: String? = null,
    sha256: String? = null,
    interaction: String = "browse",
    autoTour: Boolean = true,
    muted: Boolean = false,
    dpr: String = "auto",
): Result<PreparedSwipeItem> = call(
    "scenes.prepareSwipeItem",
    JSONObject()
        .put("app_id", appId)
        .put("interaction", interaction)
        .put("autoplay_tour", autoTour)
        .put("muted", muted)
        .put("dpr", dpr)
        .apply {
            version?.takeIf { it.isNotBlank() }?.let { put("version", it) }
            sha256?.takeIf { it.isNotBlank() }?.let { put("sha256", it) }
        },
) { KernelParsers.parsePreparedSwipeItem(it) }

suspend fun KernelClient.scenesGetBundle(
    sceneId: String,
    autoTour: Boolean = true,
    muted: Boolean = false,
    dpr: String = "auto",
): Result<String> = call(
    "scenes.getBundle",
    JSONObject()
        .put("scene_id", sceneId)
        .put("auto_tour", autoTour)
        .put("autoplay_tour", autoTour)
        .put("muted", muted)
        .put("dpr", dpr),
) { it.optNonBlank("scene_url") ?: it.optString("launch_url", "") }

suspend fun KernelClient.scenesToggleLike(sceneId: String): Result<Pair<Boolean, Long>> = call(
    "scenes.like",
    JSONObject().put("scene_id", sceneId),
) {
    val liked = when {
        it.has("liked_by_me") -> it.optBoolean("liked_by_me", false)
        it.has("liked") -> it.optBoolean("liked", false)
        else -> false
    }
    Pair(liked, it.optLong("likes_count", it.optLong("like_count", 0L)))
}

suspend fun KernelClient.scenesToggleBookmark(sceneId: String): Result<Pair<Boolean, Long>> = call(
    "scenes.bookmark",
    JSONObject().put("scene_id", sceneId),
) {
    val saved = when {
        it.has("bookmarked_by_me") -> it.optBoolean("bookmarked_by_me", false)
        it.has("bookmarked") -> it.optBoolean("bookmarked", false)
        else -> false
    }
    Pair(saved, it.optLong("bookmarks_count", it.optLong("bookmark_count", 0L)))
}

suspend fun KernelClient.scenesRecordView(sceneId: String): Result<Unit> =
    callUnit("scenes.view", JSONObject().put("scene_id", sceneId))

suspend fun KernelClient.scenesListComments(sceneId: String): Result<List<SceneComment>> = call(
    "scenes.commentsList",
    JSONObject().put("scene_id", sceneId),
) {
    it.optJSONArray("comments").mapObjects { c ->
        SceneComment(
            commentId = c.optString("id", c.optString("comment_id", "")),
            authorName = c.optString("author_name", c.optString("username", "User")),
            content = c.optNonBlank("body") ?: c.optString("content", ""),
            createdAtMs = c.optLong("created_at_ms", 0L),
        )
    }
}

suspend fun KernelClient.scenesAddComment(sceneId: String, content: String): Result<SceneComment> = call(
    "scenes.commentAdd",
    JSONObject()
        .put("scene_id", sceneId)
        .put("body", content)
        .put("text", content),
) { resp ->
    val c = resp.optJSONObject("comment") ?: resp
    SceneComment(
        commentId = c.optString("id", c.optString("comment_id", System.currentTimeMillis().toString())),
        authorName = c.optString("author_name", "我"),
        content = c.optNonBlank("body") ?: c.optNonBlank("content") ?: content,
        createdAtMs = c.optLong("created_at_ms", System.currentTimeMillis()),
    )
}

suspend fun KernelClient.moderationReport(
    targetKind: String,
    targetId: String,
    reason: String,
    detail: String = "",
): Result<Unit> {
    val domain = when (targetKind.trim().lowercase()) {
        "code_scene", "scene", "scene3d" -> "code_scene"
        "game", "game2d", "game3d", "web_game", "hosted_web_game" -> "game"
        "mini_app", "fapp_app", "miniapp_package", "plugin", "app" -> "mini_app"
        "marketplace_app", "marketplace" -> "marketplace_app"
        "automation_app", "automation" -> "automation_app"
        "moment", "post" -> "moment"
        "community_post" -> "community_post"
        "music" -> "music"
        "book" -> "book"
        "product" -> "product"
        else -> "mini_app"
    }
    val reasonCategory = when (reason.trim().lowercase()) {
        "spam_or_low_quality", "spam", "ad", "ads", "low_quality" -> "spam_or_low_quality"
        "harassment_or_hate", "harassment", "abuse", "hate" -> "harassment_or_hate"
        "nsfw_or_violence", "nsfw", "inappropriate", "adult", "violence" -> "nsfw_or_violence"
        "scam_or_fraud", "scam", "fraud" -> "scam_or_fraud"
        "illegal_or_harmful", "illegal", "harmful" -> "illegal_or_harmful"
        "copyright_or_impersonation", "copyright", "ip", "impersonation" -> "copyright_or_impersonation"
        "malware_or_privacy", "malware", "privacy" -> "malware_or_privacy"
        else -> "other"
    }
    return callUnit(
        "moderation.report",
        JSONObject()
            .put("domain", domain)
            .put("target_id", targetId)
            .put("reason_category", reasonCategory)
            .put("reason_detail", detail),
    )
}

// ============================================================================
// 14. Hermes Bot Inspector & Activity Timeline (hermes.*, activity.*)
// ============================================================================

suspend fun KernelClient.hermesGetSoul(botId: Long? = null): Result<BotSoulDoc> = call(
    "hermes.getSoul",
    JSONObject().apply { botId?.let { put("bot_id", it) } },
) { KernelParsers.parseBotSoulDoc(it) }

suspend fun KernelClient.hermesSaveSoul(
    botId: Long? = null,
    personaName: String,
    content: String,
    systemPrompt: String? = null,
    welcomeMessage: String? = null,
    model: String? = null,
): Result<BotSoulDoc> = call(
    "hermes.saveSoul",
    JSONObject()
        .put("persona_name", personaName)
        .put("content", content)
        .apply {
            botId?.let { put("bot_id", it) }
            systemPrompt?.let { put("system_prompt", it) }
            welcomeMessage?.let { put("welcome_message", it) }
            model?.let { put("model", it) }
        },
) { KernelParsers.parseBotSoulDoc(it) }

suspend fun KernelClient.hermesGetMemory(botId: Long? = null): Result<BotMemoryDoc> = call(
    "hermes.getMemory",
    JSONObject().apply { botId?.let { put("bot_id", it) } },
) { KernelParsers.parseBotMemoryDoc(it) }

suspend fun KernelClient.hermesSaveMemory(
    botId: Long? = null,
    memoryMarkdown: String,
    userMarkdown: String? = null,
): Result<BotMemoryDoc> = call(
    "hermes.saveMemory",
    JSONObject()
        .put("memory_markdown", memoryMarkdown)
        .apply {
            botId?.let { put("bot_id", it) }
            userMarkdown?.let { put("user_markdown", it) }
        },
) { KernelParsers.parseBotMemoryDoc(it) }

suspend fun KernelClient.hermesListSkills(botId: Long? = null): Result<List<BotSkillItem>> = call(
    "hermes.listSkills",
    JSONObject().apply { botId?.let { put("bot_id", it) } },
) { it.optJSONArray("skills").mapObjects(KernelParsers::parseBotSkillItem) }

suspend fun KernelClient.hermesSaveSkill(
    botId: Long? = null,
    name: String,
    content: String,
    description: String? = null,
    category: String? = null,
    enabled: Boolean = true,
): Result<BotSkillItem> = call(
    "hermes.saveSkill",
    JSONObject()
        .put("name", name)
        .put("content", content)
        .put("enabled", enabled)
        .apply {
            botId?.let { put("bot_id", it) }
            description?.takeIf { it.isNotBlank() }?.let { put("description", it) }
            category?.takeIf { it.isNotBlank() }?.let { put("category", it) }
        },
) { KernelParsers.parseBotSkillItem(it) }

suspend fun KernelClient.hermesToggleSkill(
    botId: Long? = null,
    name: String,
    enabled: Boolean,
): Result<BotSkillItem> = call(
    "hermes.patchSkill",
    JSONObject().put("name", name).put("patch", JSONObject().put("enabled", enabled)).apply {
        botId?.let { put("bot_id", it) }
    },
) { KernelParsers.parseBotSkillItem(it) }

suspend fun KernelClient.hermesApproveSkill(
    botId: Long? = null,
    name: String,
): Result<BotSkillItem> = call(
    "hermes.approveSkill",
    JSONObject().put("name", name).apply { botId?.let { put("bot_id", it) } },
) { KernelParsers.parseBotSkillItem(it) }

suspend fun KernelClient.hermesDeleteSkill(
    botId: Long? = null,
    name: String,
): Result<Unit> = callUnit(
    "hermes.deleteSkill",
    JSONObject().put("name", name).apply { botId?.let { put("bot_id", it) } },
)

suspend fun KernelClient.hermesListToolsets(botId: Long? = null): Result<List<BotToolsetItem>> = call(
    "hermes.listToolsets",
    JSONObject().apply { botId?.let { put("bot_id", it) } },
) { it.optJSONArray("toolsets").mapObjects(KernelParsers::parseBotToolsetItem) }

suspend fun KernelClient.hermesUpdateToolset(
    botId: Long? = null,
    toolset: String,
    enabled: Boolean,
): Result<List<BotToolsetItem>> = call(
    "hermes.updateToolsets",
    JSONObject().put("toolset", toolset).put("enabled", enabled).apply {
        botId?.let { put("bot_id", it) }
    },
) { it.optJSONArray("toolsets").mapObjects(KernelParsers::parseBotToolsetItem) }

suspend fun KernelClient.hermesUpdateToolsets(
    botId: Long? = null,
    enabledToolsets: List<String>,
): Result<List<BotToolsetItem>> = call(
    "hermes.updateToolsets",
    JSONObject().put("enabled_toolsets", JSONArray(enabledToolsets)).apply {
        botId?.let { put("bot_id", it) }
    },
) { it.optJSONArray("toolsets").mapObjects(KernelParsers::parseBotToolsetItem) }

suspend fun KernelClient.hermesListApprovals(botId: Long? = null): Result<List<HermesApprovalItem>> = call(
    "hermes.listApprovals",
    JSONObject().apply { botId?.let { put("bot_id", it) } },
) { it.optJSONArray("approvals").mapObjects(KernelParsers::parseHermesApprovalItem) }

suspend fun KernelClient.hermesDecideApproval(
    approvalId: String,
    approved: Boolean,
    reason: String? = null,
): Result<HermesApprovalItem> = call(
    "hermes.decideApproval",
    JSONObject()
        .put("approval_id", approvalId)
        .put("decision", if (approved) "approve" else "deny")
        .put("approved", approved)
        .apply { reason?.takeIf { it.isNotBlank() }?.let { put("reason", it) } },
) { KernelParsers.parseHermesApprovalItem(it) }

suspend fun KernelClient.activityListTopics(
    botId: String,
    filter: String = "all",
    limit: Int = 50,
    isZh: Boolean = true,
): Result<List<ActivityTopicSummary>> = call(
    "activity.listTopics",
    JSONObject()
        .put("bot_id", botId)
        .put("filter", filter)
        .put("limit", limit)
        .put("is_zh", isZh),
) { it.optJSONArray("topics").mapObjects(KernelParsers::parseActivityTopicSummary) }

suspend fun KernelClient.activityDeleteTopic(
    botId: String,
    topicId: String,
    eventIds: List<String> = emptyList(),
): Result<Int> = call(
    "activity.deleteTopic",
    JSONObject().put("bot_id", botId).put("topic_id", topicId).apply {
        if (eventIds.isNotEmpty()) put("event_ids", JSONArray(eventIds))
    },
) { it.optInt("deleted", 0) }

suspend fun KernelClient.activityClearForBot(botId: String): Result<Int> = call(
    "activity.clearForBot",
    JSONObject().put("bot_id", botId),
) { it.optInt("deleted", 0) }

