package com.ombhrum.fabushi.telegram

import android.media.AudioAttributes
import android.media.MediaPlayer
import com.ombhrum.fabushi.iapServerRejectionReason
import com.ombhrum.fabushi.isIapServerPayloadVerified
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.optStrictString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
}

internal fun extractCreatedApiKeySecret(resp: JSONObject): String? {
    val top = resp.optStrictString("secret_once")
        ?: resp.optStrictString("secretOnce")
        ?: resp.optStrictString("key")
        ?: resp.optStrictString("secret")
        ?: resp.optStrictString("api_key")
        ?: resp.optStrictString("apiKey")
    if (top != null) return top
    val nested = resp.optJSONObject("apiKey") ?: resp.optJSONObject("api_key")
    return nested?.let {
        it.optStrictString("secret_once")
            ?: it.optStrictString("secretOnce")
            ?: it.optStrictString("key")
            ?: it.optStrictString("secret")
    }
}

private val HIGH_PRIORITY_LOCAL_CARD_KINDS = setOf(
    "connectoraction",
    "qrlogin",
    "vaultlogin",
    "clickcaptcha",
    "reuseconfirm",
    "browserlivepreview",
)

/**
 * Modular controller wiring M2 Rust JSON-RPC namespaces into typed `TelegramUiState` contracts
 * consumed by M4 & M5 surfaces:
 * - V51 Paid Subscriptions & Multi-Rail Billing (all 22 `billing.*` RPCs)
 * - Bluesky / AT Protocol Fused Community (all 16 `community.*` RPCs, preserving Rust Ozone/PWI/depth-2 metadata)
 * - Apple Content Hub & Creations (all 10 `catalog.*` & `creations.*` RPCs)
 * - Custom JSON Themes (all 4 `theme.*` RPCs)
 * - IM Parity Hooks (`telegram.server.{translateMessage,fetchInstantView,listScheduled,sendScheduled,sendScheduledNow,listTopics,createTopic,listStories}`)
 * - Orca `"Needs You"` Priority-Folded Inbox (`state.orcaInboxState`)
 */
internal class TelegramBillingCommunityController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<TelegramUiState>,
    private val rpc: (method: String, params: JSONObject) -> Result<JSONObject>,
    private val generationFence: GenerationFence,
    private val onBanner: (String) -> Unit,
    private val onUnauthorized: (reason: String, expectedGen: Long) -> Unit = { _, _ -> },
) {
    private val billingEpoch = AtomicLong(0L)
    private val communityEpoch = AtomicLong(0L)
    private val contentHubEpoch = AtomicLong(0L)
    private val themesEpoch = AtomicLong(0L)

    private val catalogMusicLock = Any()
    private var catalogMusicPlayer: MediaPlayer? = null
    private var catalogMusicPrepared: Boolean = false
    private var catalogMusicTickerJob: Job? = null
    private var communityLiveRefreshJob: Job? = null
    private val catalogMusicPlaybackEpoch = AtomicLong(0L)

    fun onAccountReset() {
        billingEpoch.incrementAndGet()
        communityEpoch.incrementAndGet()
        contentHubEpoch.incrementAndGet()
        themesEpoch.incrementAndGet()
        communityLiveRefreshJob?.cancel()
        communityLiveRefreshJob = null
        stopCatalogMusicPlayback(clearState = true)
    }

    // ========================================================================
    // 1. V51 Paid Subscriptions & Multi-Rail Billing (22 `billing.*` RPCs)
    // ========================================================================

    fun refreshBillingOverview(workspaceId: String? = null) {
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = billingEpoch.get()
        state.update { it.copy(billingState = it.billingState.copy(loading = true, error = null)) }
        scope.launch {
            val wsParams = JSONObject().apply { workspaceId?.takeIf { it.isNotBlank() }?.let { put("workspaceId", it) } }
            val (plansRes, summaryRes, limitsRes) = withContext(Dispatchers.IO) {
                Triple(
                    rpc("billing.plans", JSONObject()),
                    rpc("billing.summary", wsParams),
                    rpc("billing.usageLimits", wsParams),
                )
            }
            if (!generationFence.isCurrent(capturedGen) || billingEpoch.get() != capturedEpoch) return@launch
            val plans = plansRes.getOrNull()?.let(::parseBillingPlans)
            val summary = summaryRes.getOrNull()
            val limits = limitsRes.getOrNull()
            val error = listOf(plansRes, summaryRes, limitsRes)
                .firstOrNull { it.isFailure }?.exceptionOrNull()?.message
            val anySucceeded = plans != null || summary != null || limits != null
            state.update { cur ->
                val prev = cur.billingState
                val subObj = summary?.optJSONObject("subscription") ?: summary
                val extraObj = summary?.optJSONObject("extraUsage") ?: summary?.optJSONObject("extra_usage")
                val autoObj = summary?.optJSONObject("autoRecharge") ?: summary?.optJSONObject("auto_recharge")
                val nextWindows = limits?.let(::parseAllowanceWindows)
                    ?: summary?.let(::parseAllowanceWindows)?.takeIf { it.isNotEmpty() }
                    ?: prev.allowanceWindows
                cur.copy(
                    billingState = prev.copy(
                        loading = false,
                        error = error,
                        plans = plans ?: prev.plans,
                        activePlanId = subObj?.optNullableString("planId")
                            ?: subObj?.optNullableString("plan_id")
                            ?: subObj?.optNullableString("planTier")
                            ?: subObj?.optNullableString("plan_tier")
                            ?: summary?.optNullableString("planTier")
                            ?: summary?.optNullableString("plan_tier")
                            ?: prev.activePlanId,
                        subscriptionStatus = subObj?.optNullableString("status") ?: prev.subscriptionStatus,
                        seats = subObj?.let {
                            when {
                                it.has("seats") && !it.isNull("seats") -> it.optInt("seats", prev.seats)
                                it.has("seat_count") && !it.isNull("seat_count") -> it.optInt("seat_count", prev.seats)
                                it.has("seatCount") && !it.isNull("seatCount") -> it.optInt("seatCount", prev.seats)
                                else -> prev.seats
                            }
                        } ?: prev.seats,
                        creditBalanceCents = summary?.let {
                            parseCentsOrMicros(
                                obj = it,
                                centKeys = listOf("creditBalanceCents", "credit_balance_cents", "balanceCents", "balance_cents"),
                                microKeys = listOf("credit_balance_micros", "credit_balance_usd_micros", "creditBalanceMicros", "balance_micros", "balance_usd_micros"),
                                fallback = prev.creditBalanceCents,
                            )
                        } ?: prev.creditBalanceCents,
                        currency = summary?.optNullableString("currency") ?: prev.currency,
                        extraUsageEnabled = extraObj?.optBoolean("enabled", prev.extraUsageEnabled)
                            ?: summary?.let {
                                when {
                                    it.has("extraUsageEnabled") && !it.isNull("extraUsageEnabled") -> it.optBoolean("extraUsageEnabled", prev.extraUsageEnabled)
                                    it.has("extra_usage_enabled") && !it.isNull("extra_usage_enabled") -> it.optBoolean("extra_usage_enabled", prev.extraUsageEnabled)
                                    else -> prev.extraUsageEnabled
                                }
                            }
                            ?: prev.extraUsageEnabled,
                        extraUsageMonthlyCapCents = extraObj?.let {
                            parseOptionalCentsOrMicros(
                                obj = it,
                                centKeys = listOf("monthlyCapCents", "monthly_cap_cents"),
                                microKeys = listOf("monthly_cap_micros", "monthlyCapMicros", "monthly_cap_usd_micros"),
                            )
                        } ?: prev.extraUsageMonthlyCapCents,
                        autoRechargeEnabled = autoObj?.optBoolean("enabled", prev.autoRechargeEnabled)
                            ?: summary?.let {
                                when {
                                    it.has("autoRechargeEnabled") && !it.isNull("autoRechargeEnabled") -> it.optBoolean("autoRechargeEnabled", prev.autoRechargeEnabled)
                                    it.has("auto_recharge_enabled") && !it.isNull("auto_recharge_enabled") -> it.optBoolean("auto_recharge_enabled", prev.autoRechargeEnabled)
                                    else -> prev.autoRechargeEnabled
                                }
                            }
                            ?: prev.autoRechargeEnabled,
                        autoRechargeThresholdCents = autoObj?.let {
                            parseCentsOrMicros(
                                obj = it,
                                centKeys = listOf("thresholdCents", "autoRechargeThresholdCents", "trigger_cents", "threshold_cents"),
                                microKeys = listOf("trigger_usd_micros", "trigger_micros", "threshold_micros", "triggerUsdMicros"),
                                fallback = prev.autoRechargeThresholdCents,
                            )
                        } ?: prev.autoRechargeThresholdCents,
                        autoRechargeAmountCents = autoObj?.let {
                            parseCentsOrMicros(
                                obj = it,
                                centKeys = listOf("amountCents", "autoRechargeAmountCents", "topup_cents", "amount_cents"),
                                microKeys = listOf("topup_usd_micros", "topup_micros", "amount_micros", "topupUsdMicros"),
                                fallback = prev.autoRechargeAmountCents,
                            )
                        } ?: prev.autoRechargeAmountCents,
                        allowanceWindows = nextWindows,
                        lastSyncedAtMs = if (anySucceeded) System.currentTimeMillis() else prev.lastSyncedAtMs,
                    ),
                )
            }
        }
    }

    fun checkoutSubscription(planId: String, rail: String, seats: Int = 1, returnUrl: String? = null) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject()
                .put("planId", planId)
                .put("rail", rail)
                .put("seats", seats.coerceAtLeast(1))
            returnUrl?.takeIf { it.isNotBlank() }?.let { params.put("returnUrl", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.checkoutSubscription", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val url = resp.optNullableString("checkoutUrl")
                    ?: resp.optNullableString("checkout_url")
                    ?: resp.optNullableString("url")
                state.update {
                    it.copy(
                        billingState = it.billingState.copy(
                            lastCheckoutUrl = url,
                            error = null,
                            lastMessage = "已创建 $planId 订阅支付单 ($rail)",
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { it.copy(billingState = it.billingState.copy(error = err.message)) }
                onBanner("发起订阅结账失败：${err.message}")
            }
        }
    }

    fun checkoutCredits(amountCents: Long, rail: String, returnUrl: String? = null) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject().put("amountCents", amountCents).put("rail", rail)
            returnUrl?.takeIf { it.isNotBlank() }?.let { params.put("returnUrl", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.checkoutCredits", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val url = resp.optNullableString("checkoutUrl")
                    ?: resp.optNullableString("checkout_url")
                    ?: resp.optNullableString("url")
                state.update {
                    it.copy(
                        billingState = it.billingState.copy(
                            lastCheckoutUrl = url,
                            error = null,
                            lastMessage = "已创建额度充值订单",
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { it.copy(billingState = it.billingState.copy(error = err.message)) }
                onBanner("充值结账失败：${err.message}")
            }
        }
    }

    suspend fun verifyGooglePlayIap(
        productId: String,
        purchaseToken: String,
        orderId: String? = null,
    ): Result<JSONObject> {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        val params = JSONObject()
            .put("platform", "google_play")
            .put("productId", productId)
            .put("purchaseToken", purchaseToken)
        orderId?.takeIf { it.isNotBlank() }?.let { params.put("orderId", it) }
        val res = withContext(Dispatchers.IO) { rpc("billing.verifyIap", params) }
        if (!generationFence.isCurrent(capturedGen)) {
            return Result.failure(CancellationException("Account switched during IAP verification"))
        }
        return res.fold(
            onSuccess = { payload ->
                if (!isIapServerPayloadVerified(payload)) {
                    val reason = iapServerRejectionReason(payload)
                    state.update { cur ->
                        cur.copy(billingState = cur.billingState.copy(error = reason, lastMessage = null))
                    }
                    Result.failure(IllegalStateException(reason))
                } else {
                    val subObj = payload.optJSONObject("subscription")
                    val verifiedPlanId = payload.optStrictString("planId")
                        ?: payload.optStrictString("plan_id")
                        ?: payload.optStrictString("activePlanId")
                        ?: payload.optStrictString("active_plan_id")
                        ?: subObj?.optStrictString("planId")
                        ?: subObj?.optStrictString("plan_id")
                    val verifiedStatus = payload.optStrictString("subscriptionStatus")
                        ?: payload.optStrictString("subscription_status")
                        ?: subObj?.optStrictString("status")
                        ?: if (!verifiedPlanId.isNullOrBlank()) "active" else null
                    val verifiedSeats = payload.optInt("seats", subObj?.optInt("seats", 0) ?: 0).takeIf { it > 0 }
                    val updatedCreditBalance = parseOptionalCentsOrMicros(
                        payload,
                        centKeys = listOf("creditBalanceCents", "credit_balance_cents", "balanceCents", "balance_cents"),
                        microKeys = listOf("creditBalanceMicros", "credit_balance_micros"),
                    )
                    val creditsDelta = parseOptionalCentsOrMicros(
                        payload,
                        centKeys = listOf("creditsAddedCents", "credits_added_cents", "creditDeltaCents", "credit_delta_cents"),
                        microKeys = listOf("creditsAddedMicros", "credits_added_micros"),
                    )
                    state.update { cur ->
                        val prevBilling = cur.billingState
                        val nextBalance = when {
                            updatedCreditBalance != null -> updatedCreditBalance
                            creditsDelta != null && creditsDelta > 0L -> prevBilling.creditBalanceCents + creditsDelta
                            else -> prevBilling.creditBalanceCents
                        }
                        cur.copy(
                            billingState = prevBilling.copy(
                                activePlanId = verifiedPlanId ?: prevBilling.activePlanId,
                                subscriptionStatus = verifiedStatus ?: prevBilling.subscriptionStatus,
                                seats = verifiedSeats ?: prevBilling.seats,
                                creditBalanceCents = nextBalance,
                                error = null,
                                lastMessage = "Google Play 订单校验成功",
                                lastSyncedAtMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                    refreshBillingOverview()
                    Result.success(payload)
                }
            },
            onFailure = { err ->
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(error = err.message))
                }
                Result.failure(err)
            },
        )
    }

    fun paySubscriptionWithCredit(planId: String, seats: Int = 1) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("billing.payWithCredit", JSONObject().put("planId", planId).put("seats", seats.coerceAtLeast(1)))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已使用余额订阅 $planId")
                refreshBillingOverview()
            }.onFailure { err ->
                state.update { it.copy(billingState = it.billingState.copy(error = err.message)) }
                onBanner("余额支付失败：${err.message}")
            }
        }
    }

    fun cancelSubscription(reason: String? = null, immediate: Boolean = false) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject().put("immediate", immediate)
            reason?.takeIf { it.isNotBlank() }?.let { params.put("reason", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.cancelSubscription", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已提交取消订阅请求")
                refreshBillingOverview()
            }.onFailure { err ->
                onBanner("取消订阅失败：${err.message}")
            }
        }
    }

    fun updateExtraUsage(enabled: Boolean, monthlyCapCents: Long? = null) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject().put("enabled", enabled)
            monthlyCapCents?.let { params.put("monthlyCapCents", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.updateExtraUsage", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update {
                    it.copy(
                        billingState = it.billingState.copy(
                            extraUsageEnabled = enabled,
                            extraUsageMonthlyCapCents = monthlyCapCents ?: it.billingState.extraUsageMonthlyCapCents,
                            error = null,
                        ),
                    )
                }
            }.onFailure { err -> onBanner("更新超额用量设置失败：${err.message}") }
        }
    }

    fun updateAutoRecharge(enabled: Boolean, thresholdCents: Long? = null, amountCents: Long? = null) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject().put("enabled", enabled)
            thresholdCents?.let { params.put("autoRechargeThresholdCents", it) }
            amountCents?.let { params.put("autoRechargeAmountCents", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.updateAutoRecharge", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update {
                    it.copy(
                        billingState = it.billingState.copy(
                            autoRechargeEnabled = enabled,
                            autoRechargeThresholdCents = thresholdCents ?: it.billingState.autoRechargeThresholdCents,
                            autoRechargeAmountCents = amountCents ?: it.billingState.autoRechargeAmountCents,
                            error = null,
                        ),
                    )
                }
            }.onFailure { err -> onBanner("更新自动充值失败：${err.message}") }
        }
    }

    fun updateBillingPreferences(
        extraUsageEnabled: Boolean? = null,
        monthlyCapCents: Long? = null,
        autoRechargeEnabled: Boolean? = null,
        autoRechargeThresholdCents: Long? = null,
        autoRechargeAmountCents: Long? = null,
    ) {
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject()
            extraUsageEnabled?.let { params.put("extraUsageEnabled", it) }
            monthlyCapCents?.let { params.put("monthlyCapCents", it) }
            autoRechargeEnabled?.let { params.put("autoRechargeEnabled", it) }
            autoRechargeThresholdCents?.let { params.put("autoRechargeThresholdCents", it) }
            autoRechargeAmountCents?.let { params.put("autoRechargeAmountCents", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.updatePreferences", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val prev = cur.billingState
                    cur.copy(
                        billingState = prev.copy(
                            extraUsageEnabled = extraUsageEnabled ?: prev.extraUsageEnabled,
                            extraUsageMonthlyCapCents = monthlyCapCents ?: prev.extraUsageMonthlyCapCents,
                            autoRechargeEnabled = autoRechargeEnabled ?: prev.autoRechargeEnabled,
                            autoRechargeThresholdCents = autoRechargeThresholdCents ?: prev.autoRechargeThresholdCents,
                            autoRechargeAmountCents = autoRechargeAmountCents ?: prev.autoRechargeAmountCents,
                            error = null,
                        ),
                    )
                }
            }.onFailure { err -> onBanner("保存计费偏好失败：${err.message}") }
        }
    }

    fun redeemBillingCode(code: String) {
        val clean = code.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        billingEpoch.incrementAndGet()
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.redeemCode", JSONObject().put("code", clean)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("兑换码激活成功")
                refreshBillingOverview()
            }.onFailure { err ->
                state.update { it.copy(billingState = it.billingState.copy(error = err.message)) }
                onBanner("兑换码无效：${err.message}")
            }
        }
    }

    fun refreshBudgets(workspaceId: String? = null) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().apply { workspaceId?.let { put("workspaceId", it) } }
            val res = withContext(Dispatchers.IO) { rpc("billing.listBudgets", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("budgets") ?: resp.optJSONArray("policies") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id")
                            ?: o.optNullableString("policyId")
                            ?: o.optNullableString("policy_id")
                            ?: o.optNullableString("budgetId")
                            ?: o.optNullableString("budget_id")
                            ?: continue
                        add(
                            BillingBudgetItem(
                                id = id,
                                name = o.optNullableString("name") ?: "Budget $id",
                                workspaceId = o.optNullableString("workspaceId") ?: o.optNullableString("workspace_id"),
                                monthlyLimitCents = parseCentsOrMicros(
                                    obj = o,
                                    centKeys = listOf("monthlyLimitCents", "monthly_limit_cents", "limitCents", "limit_cents"),
                                    microKeys = listOf("monthly_limit_micros", "monthlyLimitMicros", "limit_micros"),
                                    fallback = 0L,
                                ),
                                spentCents = parseCentsOrMicros(
                                    obj = o,
                                    centKeys = listOf("spentCents", "spent_cents", "usedCents", "used_cents"),
                                    microKeys = listOf("spent_micros", "spentMicros", "used_micros"),
                                    fallback = 0L,
                                ),
                                alertThresholdPct = o.optInt("alertThresholdPct", o.optInt("alert_threshold_pct", 80)),
                                enabled = o.optBoolean("enabled", true),
                            ),
                        )
                    }
                }
                state.update { it.copy(billingState = it.billingState.copy(budgets = items)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(error = cur.billingState.error ?: err.message))
                }
            }
        }
    }

    fun upsertBudget(
        name: String,
        monthlyLimitCents: Long,
        workspaceId: String? = null,
        policyId: String? = null,
        alertThresholdPct: Int = 80,
    ) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("name", name)
                .put("monthlyLimitCents", monthlyLimitCents)
                .put("alertThresholdPct", alertThresholdPct)
            workspaceId?.takeIf { it.isNotBlank() }?.let { params.put("workspaceId", it) }
            policyId?.takeIf { it.isNotBlank() }?.let { params.put("policyId", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.upsertBudget", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { refreshBudgets(workspaceId) }
                .onFailure { err -> onBanner("保存预算策略失败：${err.message}") }
        }
    }

    fun deleteBudget(policyId: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.deleteBudget", JSONObject().put("policyId", policyId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(budgets = cur.billingState.budgets.filterNot { it.id == policyId }))
                }
            }.onFailure { err -> onBanner("删除预算失败：${err.message}") }
        }
    }

    fun refreshApiKeys(workspaceId: String? = null) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().apply { workspaceId?.let { put("workspaceId", it) } }
            val res = withContext(Dispatchers.IO) { rpc("billing.listApiKeys", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("apiKeys") ?: resp.optJSONArray("api_keys") ?: resp.optJSONArray("keys") ?: JSONArray()
                val keys = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id")
                            ?: o.optNullableString("keyId")
                            ?: o.optNullableString("key_id")
                            ?: continue
                        val scopesArr = o.optJSONArray("scopes")
                        val scopes = buildList {
                            if (scopesArr != null) {
                                for (j in 0 until scopesArr.length()) {
                                    scopesArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                                }
                            }
                        }
                        add(
                            BillingApiKeyItem(
                                id = id,
                                name = o.optNullableString("name") ?: id,
                                prefix = o.optNullableString("prefix")
                                    ?: o.optNullableString("keyPrefix")
                                    ?: o.optNullableString("key_prefix")
                                    ?: "fb_sk_",
                                scopes = scopes,
                                createdAt = o.optNullableString("createdAt") ?: o.optNullableString("created_at") ?: "",
                                expiresAt = o.optNullableString("expiresAt") ?: o.optNullableString("expires_at"),
                                revoked = o.optBoolean("revoked", false),
                            ),
                        )
                    }
                }
                state.update { it.copy(billingState = it.billingState.copy(apiKeys = keys)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(error = cur.billingState.error ?: err.message))
                }
            }
        }
    }

    fun createApiKey(name: String, scopes: List<String>, expiresInDays: Int? = null, workspaceId: String? = null) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("name", name)
                .put("scopes", JSONArray(scopes))
            expiresInDays?.let { params.put("expiresInDays", it) }
            workspaceId?.takeIf { it.isNotBlank() }?.let { params.put("workspaceId", it) }
            val res = withContext(Dispatchers.IO) { rpc("billing.createApiKey", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val secret = extractCreatedApiKeySecret(resp)
                state.update { it.copy(billingState = it.billingState.copy(lastCreatedApiKeySecret = secret)) }
                refreshApiKeys(workspaceId)
            }.onFailure { err -> onBanner("创建 API Key 失败：${err.message}") }
        }
    }

    fun revokeApiKey(keyId: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.revokeApiKey", JSONObject().put("keyId", keyId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(apiKeys = cur.billingState.apiKeys.filterNot { it.id == keyId }))
                }
            }.onFailure { err -> onBanner("吊销 API Key 失败：${err.message}") }
        }
    }

    fun refreshByokProviders(workspaceId: String? = null) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().apply { workspaceId?.let { put("workspaceId", it) } }
            val res = withContext(Dispatchers.IO) { rpc("billing.listByok", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("providers")
                    ?: resp.optJSONArray("byokProviders")
                    ?: resp.optJSONArray("byok_providers")
                    ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val slug = o.optNullableString("slug")
                            ?: o.optNullableString("providerId")
                            ?: o.optNullableString("provider_id")
                            ?: continue
                        val modelsArr = o.optJSONArray("models")
                        val models = buildList {
                            if (modelsArr != null) {
                                for (j in 0 until modelsArr.length()) {
                                    modelsArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                                }
                            }
                        }
                        add(
                            BillingByokProviderItem(
                                slug = slug,
                                displayName = o.optNullableString("displayName")
                                    ?: o.optNullableString("display_name")
                                    ?: o.optNullableString("name")
                                    ?: slug,
                                protocol = o.optNullableString("providerKind")
                                    ?: o.optNullableString("provider_kind")
                                    ?: o.optNullableString("protocol")
                                    ?: "openai_compat",
                                baseUrl = o.optNullableString("baseUrl") ?: o.optNullableString("base_url") ?: "",
                                models = models,
                                enabled = o.optBoolean("enabled", true),
                            ),
                        )
                    }
                }
                state.update { it.copy(billingState = it.billingState.copy(byokProviders = items)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(error = cur.billingState.error ?: err.message))
                }
            }
        }
    }

    fun upsertByokProvider(
        slug: String,
        protocol: String,
        baseUrl: String,
        apiKey: String?,
        displayName: String? = null,
        models: List<String> = emptyList(),
    ) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("slug", slug)
                .put("providerKind", protocol)
                .put("baseUrl", baseUrl)
            displayName?.takeIf { it.isNotBlank() }?.let { params.put("displayName", it) }
            apiKey?.takeIf { it.isNotBlank() }?.let { params.put("apiKey", it) }
            if (models.isNotEmpty()) params.put("models", JSONArray(models))
            val res = withContext(Dispatchers.IO) { rpc("billing.upsertByok", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { refreshByokProviders() }
                .onFailure { err -> onBanner("保存 BYOK 供应商失败：${err.message}") }
        }
    }

    fun deleteByokProvider(slug: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.deleteByok", JSONObject().put("slug", slug)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(byokProviders = cur.billingState.byokProviders.filterNot { it.slug == slug }))
                }
            }.onFailure { err -> onBanner("删除 BYOK 供应商失败：${err.message}") }
        }
    }

    fun exportBillingUsageCsv(days: Int = 30) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.exportUsageCsv", JSONObject().put("days", days.coerceIn(1, 365))) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val csv = resp.optNonNullString("csv")
                val filename = resp.optNullableString("filename") ?: "fabushi-usage.csv"
                state.update {
                    it.copy(
                        billingState = it.billingState.copy(
                            lastExportedCsv = csv,
                            lastExportedCsvFilename = filename,
                            lastMessage = "已导出用量 CSV ($filename)",
                        ),
                    )
                }
            }.onFailure { err -> onBanner("导出 CSV 失败：${err.message}") }
        }
    }

    fun clearLastCreatedApiKeySecret() {
        state.update { it.copy(billingState = it.billingState.copy(lastCreatedApiKeySecret = null)) }
    }

    fun clearLastCheckoutUrl() {
        state.update { it.copy(billingState = it.billingState.copy(lastCheckoutUrl = null)) }
    }

    fun clearLastExportedCsv() {
        state.update {
            it.copy(
                billingState = it.billingState.copy(
                    lastExportedCsv = null,
                    lastExportedCsvFilename = null,
                ),
            )
        }
    }

    fun openBillingPortal() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.portal", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val url = resp.optStrictString("url")
                    ?: resp.optStrictString("portalUrl")
                    ?: resp.optStrictString("portal_url")
                if (url != null) {
                    state.update { cur ->
                        cur.copy(
                            billingState = cur.billingState.copy(
                                billingPortalUrl = url,
                                lastCheckoutUrl = url,
                                error = null,
                                lastMessage = "已创建 Stripe 计费管理门户会话",
                            ),
                        )
                    }
                } else {
                    onBanner("计费门户未返回有效链接")
                }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(billingState = cur.billingState.copy(error = err.message ?: "计费门户暂不可用"))
                }
                onBanner("打开计费门户失败：${err.message ?: "503 stripe_not_configured"}")
            }
        }
    }

    fun refreshGoUsage() {
        val capturedGen = generationFence.currentGeneration
        state.update { cur ->
            cur.copy(billingState = cur.billingState.copy(goUsageLoading = true, goUsageError = null))
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("billing.goUsage", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val usageObj = resp.optJSONObject("usage") ?: resp
                val windows = parseAllowanceWindows(usageObj)
                val summary = usageObj.optStrictString("summary")
                    ?: if (windows.isNotEmpty()) {
                        windows.joinToString(" · ") { w ->
                            "${w.windowName}: ${(w.fraction * 100f).toInt()}%"
                        }
                    } else {
                        "Go 用量已同步"
                    }
                state.update { cur ->
                    cur.copy(
                        billingState = cur.billingState.copy(
                            goUsageLoading = false,
                            goUsageError = null,
                            goUsageWindows = windows,
                            goUsageSummary = summary,
                            allowanceWindows = if (windows.isNotEmpty()) windows else cur.billingState.allowanceWindows,
                            lastSyncedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(
                        billingState = cur.billingState.copy(
                            goUsageLoading = false,
                            goUsageError = err.message ?: "Go 用量拉取失败",
                        ),
                    )
                }
            }
        }
    }

    // ========================================================================
    // 2. Bluesky / AT Protocol Fused Community (19 `community.*` RPCs, R13)
    // ========================================================================

    fun setCommunityTheme(mode: CommunityThemeMode) {
        state.update { it.copy(communityState = it.communityState.copy(themeMode = mode)) }
    }

    fun selectCommunityTab(tab: String) {
        val clean = tab.trim().lowercase().ifBlank { "discover" }
        state.update { cur -> cur.copy(communityState = cur.communityState.copy(activeTab = clean)) }
        when (clean) {
            "communities" -> loadCommunityFeed(tab = "communities")
            "following" -> loadCommunityFeed(tab = "following")
            "trending" -> {
                refreshCommunityTrendingAndAlgoPrefs()
                loadCommunityFeed(tab = "discover", sort = "trending")
            }
            else -> loadCommunityFeed(tab = clean)
        }
    }

    fun refreshCommunityTrendingAndAlgoPrefs() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val (prefsRes, trendingRes) = withContext(Dispatchers.IO) {
                Pair(
                    rpc("community.getAlgoPrefs", JSONObject()),
                    rpc("community.getTrending", JSONObject().put("limit", 20)),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val parsedPrefs = prefsRes.getOrNull()?.let(::parseCommunityAlgoPrefs)
            val parsedTrending = trendingRes.getOrNull()?.let(::parseCommunityTrending)
            state.update { cur ->
                cur.copy(
                    communityAlgoPrefs = parsedPrefs ?: cur.communityAlgoPrefs,
                    communityTrending = parsedTrending ?: cur.communityTrending,
                )
            }
        }
    }

    fun updateCommunityAlgoPrefs(prefs: CommunityAlgoPrefsUi) {
        val capturedGen = generationFence.currentGeneration
        state.update { cur -> cur.copy(communityAlgoPrefs = prefs) }
        scope.launch {
            val payload = JSONObject()
                .put("recency_weight", prefs.recencyWeight.toDouble())
                .put("engagement_weight", prefs.engagementWeight.toDouble())
                .put("following_boost", prefs.followingBoost.toDouble())
                .put("hide_bots", prefs.hideBots)
                .put("hide_reposts", prefs.hideReposts)
                .put("preferred_topics", JSONArray(prefs.preferredTopics))
                .put("muted_keywords", JSONArray(prefs.mutedKeywords))
            val res = withContext(Dispatchers.IO) { rpc("community.putAlgoPrefs", payload) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val updated = parseCommunityAlgoPrefs(resp)
                state.update { cur ->
                    cur.copy(
                        communityAlgoPrefs = updated,
                        toastBanner = "已保存社区推荐算法偏好",
                    )
                }
            }.onFailure { err ->
                onBanner("更新社区算法偏好失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun onCommunityLiveEvent(
        eventKind: String,
        communityId: String? = null,
        postId: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val capturedGen = generationFence.currentGeneration
        state.update { cur ->
            cur.copy(
                communityState = cur.communityState.copy(
                    liveEventCount = cur.communityState.liveEventCount + 1,
                    lastLiveEventAtMs = timestampMs,
                ),
            )
        }
        // Debounced live refresh of active community feed / thread
        communityLiveRefreshJob?.cancel()
        communityLiveRefreshJob = scope.launch {
            delay(400L)
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val snap = state.value
            val activeTab = snap.communityState.activeTab
            val feedUri = communityId?.takeIf { it.isNotBlank() } ?: snap.communityState.activeFeedUri
            if (snap.subScreen == TelegramSubScreen.COMMUNITY || snap.communityState.posts.isNotEmpty()) {
                loadCommunityFeed(
                    feedUri = feedUri,
                    tab = if (activeTab == "communities") "communities" else null,
                )
            }
            val activeThreadRoot = snap.communityState.activeThreadPosts.firstOrNull()?.uri
            if (!activeThreadRoot.isNullOrBlank() && (postId == null || activeThreadRoot.contains(postId) || eventKind.contains("comment", ignoreCase = true))) {
                loadPostThread(activeThreadRoot)
            }
        }
    }

    private fun parseCommunityAlgoPrefs(resp: JSONObject): CommunityAlgoPrefsUi {
        val o = resp.optJSONObject("prefs") ?: resp.optJSONObject("algo_prefs") ?: resp
        val topics = buildList {
            val arr = o.optJSONArray("preferred_topics") ?: o.optJSONArray("preferredTopics")
            if (arr != null) for (i in 0 until arr.length()) arr.optNonNullString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
        val muted = buildList {
            val arr = o.optJSONArray("muted_keywords") ?: o.optJSONArray("mutedKeywords")
            if (arr != null) for (i in 0 until arr.length()) arr.optNonNullString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
        return CommunityAlgoPrefsUi(
            recencyWeight = o.optDouble("recency_weight", o.optDouble("recencyWeight", 0.5)).toFloat().coerceIn(0f, 1f),
            engagementWeight = o.optDouble("engagement_weight", o.optDouble("engagementWeight", 0.5)).toFloat().coerceIn(0f, 1f),
            followingBoost = o.optDouble("following_boost", o.optDouble("followingBoost", 0.5)).toFloat().coerceIn(0f, 1f),
            hideBots = o.optBoolean("hide_bots", o.optBoolean("hideBots", false)),
            hideReposts = o.optBoolean("hide_reposts", o.optBoolean("hideReposts", false)),
            preferredTopics = topics,
            mutedKeywords = muted,
        )
    }

    private fun parseCommunityTrending(resp: JSONObject): List<CommunityTrendingItem> {
        val arr = resp.optJSONArray("topics")
            ?: resp.optJSONArray("trending")
            ?: resp.optJSONArray("items")
            ?: resp.optJSONArray("posts")
            ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val topic = o.optStrictString("topic")
                    ?: o.optStrictString("tag")
                    ?: o.optStrictString("title")
                    ?: o.optStrictString("name")
                    ?: o.optStrictString("text")?.take(48)
                    ?: continue
                val id = o.optStrictString("id") ?: o.optStrictString("uri") ?: "trend-$i"
                add(
                    CommunityTrendingItem(
                        id = id,
                        topic = topic,
                        displayName = o.optStrictString("display_name") ?: o.optStrictString("displayName") ?: topic,
                        postCount = o.optInt("post_count", o.optInt("postCount", o.optInt("count", 0))).coerceAtLeast(0),
                        summary = o.optStrictString("summary") ?: o.optStrictString("description") ?: "",
                        category = o.optStrictString("category") ?: "",
                        postUri = o.optStrictString("uri") ?: o.optStrictString("post_uri"),
                    ),
                )
            }
        }
    }

    fun refreshCommunityFeeds() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("community.getSavedFeeds", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("feeds") ?: resp.optJSONArray("communities") ?: JSONArray()
                val feeds = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optNullableString("slug") ?: o.optNullableString("uri") ?: continue
                        add(
                            CommunitySavedFeedItem(
                                id = id,
                                uri = o.optNullableString("uri") ?: id,
                                displayName = o.optNullableString("displayName") ?: o.optNullableString("name") ?: id,
                                description = o.optNullableString("description").orEmpty(),
                            ),
                        )
                    }
                }
                state.update { it.copy(communityState = it.communityState.copy(savedFeeds = feeds)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(error = cur.communityState.error ?: err.message))
                }
            }
        }
    }

    fun loadCommunityFeed(
        feedUri: String? = null,
        cursor: String? = null,
        limit: Int = 30,
        append: Boolean = false,
        actor: String? = null,
        listId: String? = null,
        tab: String? = null,
        sort: String? = null,
    ) {
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = communityEpoch.incrementAndGet()
        state.update { it.copy(communityState = it.communityState.copy(loading = true, error = null, activeFeedUri = feedUri)) }
        scope.launch {
            val params = JSONObject().put("limit", limit.coerceIn(1, 100))
            feedUri?.takeIf { it.isNotBlank() }?.let { params.put("feedUri", it) }
            cursor?.takeIf { it.isNotBlank() }?.let { params.put("cursor", it) }
            actor?.takeIf { it.isNotBlank() }?.let { params.put("actor", it) }
            listId?.takeIf { it.isNotBlank() }?.let { params.put("listId", it) }
            tab?.takeIf { it.isNotBlank() }?.let { params.put("tab", it) }
            sort?.takeIf { it.isNotBlank() }?.let { params.put("sort", it) }
            val res = withContext(Dispatchers.IO) { rpc("community.getFeed", params) }
            if (!generationFence.isCurrent(capturedGen) || communityEpoch.get() != capturedEpoch) return@launch
            res.onSuccess { resp ->
                val posts = parseCommunityPosts(resp.optJSONArray("posts") ?: resp.optJSONArray("feed") ?: resp.optJSONArray("items"))
                val nextCursor = resp.optNullableString("cursor") ?: resp.optNullableString("nextCursor")
                state.update { cur ->
                    val merged = if (append) (cur.communityState.posts + posts).distinctBy { it.uri } else posts
                    cur.copy(
                        communityState = cur.communityState.copy(
                            loading = false,
                            error = null,
                            posts = merged,
                            nextCursor = nextCursor,
                            lastSyncedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { it.copy(communityState = it.communityState.copy(loading = false, error = err.message)) }
            }
        }
    }

    fun loadCommunityProfilePosts(actor: String, limit: Int = 30) {
        val clean = actor.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("actor", clean).put("limit", limit.coerceIn(1, 100))
            val res = withContext(Dispatchers.IO) { rpc("community.getFeed", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val posts = parseCommunityPosts(resp.optJSONArray("posts") ?: resp.optJSONArray("feed") ?: resp.optJSONArray("items"))
                state.update { cur -> cur.copy(communityState = cur.communityState.copy(profilePosts = posts)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(error = cur.communityState.error ?: err.message))
                }
            }
        }
    }

    fun refreshCommunityLists(actor: String? = null) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().apply {
                actor?.takeIf { it.isNotBlank() }?.let { put("actor", it) }
            }
            val res = withContext(Dispatchers.IO) { rpc("community.listLists", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("lists") ?: resp.optJSONArray("items") ?: JSONArray()
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optNullableString("uri") ?: continue
                        val creator = o.optJSONObject("creator")
                        add(
                            CommunityListItem(
                                id = id,
                                uri = o.optNullableString("uri") ?: id,
                                name = o.optNullableString("name") ?: o.optNullableString("displayName") ?: id,
                                purpose = o.optNullableString("purpose") ?: "curatelist",
                                description = o.optNullableString("description").orEmpty(),
                                memberCount = o.optInt("listItemCount", o.optInt("memberCount", o.optInt("member_count", 0))),
                                creatorHandle = creator?.optNullableString("handle")
                                    ?: o.optNullableString("creatorHandle")
                                    ?: "",
                            ),
                        )
                    }
                }
                state.update { it.copy(communityState = it.communityState.copy(lists = parsed)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(error = cur.communityState.error ?: err.message))
                }
            }
        }
    }

    fun loadPostThread(uri: String, depth: Int = 6) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("community.getPostThread", JSONObject().put("uri", uri).put("depth", depth.coerceIn(1, 10)))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val threadObj = resp.optJSONObject("thread")
                val root = (threadObj?.optJSONObject("post") ?: resp.optJSONObject("post") ?: threadObj)?.let(::parseCommunityPost)
                val repliesArr = threadObj?.optJSONArray("replies")
                    ?: threadObj?.optJSONArray("comments")
                    ?: resp.optJSONArray("replies")
                    ?: resp.optJSONArray("comments")
                    ?: resp.optJSONArray("posts")
                    ?: resp.optJSONArray("thread")
                val replies = parseCommunityThreadReplies(repliesArr)
                val list = (listOfNotNull(root) + replies).distinctBy { it.uri }
                state.update { it.copy(communityState = it.communityState.copy(activeThreadPosts = list)) }
            }.onFailure { err -> onBanner("加载帖子详情失败：${err.message}") }
        }
    }

    fun createCommunityPost(
        text: String,
        replyToUri: String? = null,
        quoteUri: String? = null,
        mediaIds: List<String> = emptyList(),
        threadgate: String? = null,
        postgate: String? = null,
    ) {
        val clean = text.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("text", clean)
            replyToUri?.takeIf { it.isNotBlank() }?.let { params.put("replyToUri", it) }
            quoteUri?.takeIf { it.isNotBlank() }?.let { params.put("quoteUri", it) }
            if (mediaIds.isNotEmpty()) params.put("mediaIds", JSONArray(mediaIds))
            threadgate?.takeIf { it.isNotBlank() }?.let { params.put("threadgate", it) }
            postgate?.takeIf { it.isNotBlank() }?.let { params.put("postgate", it) }
            val res = withContext(Dispatchers.IO) { rpc("community.createPost", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val created = (resp.optJSONObject("post") ?: resp).let(::parseCommunityPost)
                if (created != null) {
                    state.update { cur ->
                        cur.copy(communityState = cur.communityState.copy(posts = listOf(created) + cur.communityState.posts))
                    }
                }
                onBanner("帖子发布成功")
            }.onFailure { err -> onBanner("发布帖子失败：${err.message}") }
        }
    }

    fun deleteCommunityPost(uri: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("community.deletePost", JSONObject().put("uri", uri)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val cs = cur.communityState
                    val keep: (CommunityPostItem) -> Boolean = { it.uri != uri && it.id != uri }
                    cur.copy(
                        communityState = cs.copy(
                            posts = cs.posts.filter(keep),
                            activeThreadPosts = cs.activeThreadPosts.filter(keep),
                            searchResults = cs.searchResults.filter(keep),
                            bookmarks = cs.bookmarks.filter(keep),
                            profilePosts = cs.profilePosts.filter(keep),
                            translatedTextByUri = cs.translatedTextByUri - uri,
                            translatingUris = cs.translatingUris - uri,
                        ),
                    )
                }
            }.onFailure { err -> onBanner("删除帖子失败：${err.message}") }
        }
    }

    fun toggleCommunityLike(uri: String) = toggleCommunityEngagement("community.toggleLike", uri, syncBookmarkList = false) { p ->
        val next = !p.liked
        p.copy(liked = next, likeCount = (p.likeCount + if (next) 1 else -1).coerceAtLeast(0))
    }

    fun toggleCommunityRepost(uri: String) = toggleCommunityEngagement("community.toggleRepost", uri, syncBookmarkList = false) { p ->
        val next = !p.reposted
        p.copy(reposted = next, repostCount = (p.repostCount + if (next) 1 else -1).coerceAtLeast(0))
    }

    fun toggleCommunityBookmark(uri: String) = toggleCommunityEngagement("community.toggleBookmark", uri, syncBookmarkList = true) { p ->
        p.copy(bookmarked = !p.bookmarked)
    }

    private fun toggleCommunityEngagement(
        method: String,
        uri: String,
        syncBookmarkList: Boolean = false,
        transform: (CommunityPostItem) -> CommunityPostItem,
    ) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc(method, JSONObject().put("uri", uri)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val cs = cur.communityState
                    val mapList: (List<CommunityPostItem>) -> List<CommunityPostItem> = { list ->
                        list.map { if (it.uri == uri || it.id == uri) transform(it) else it }
                    }
                    val updatedPosts = mapList(cs.posts)
                    val updatedThread = mapList(cs.activeThreadPosts)
                    val updatedSearch = mapList(cs.searchResults)
                    val updatedProfile = mapList(cs.profilePosts)
                    val updatedBookmarks = if (syncBookmarkList) {
                        val mapped = mapList(cs.bookmarks).filter { it.bookmarked }
                        val foundUpdated = (updatedPosts + updatedThread + updatedSearch + updatedProfile)
                            .firstOrNull { it.uri == uri || it.id == uri }
                        if (foundUpdated != null && foundUpdated.bookmarked && mapped.none { it.uri == foundUpdated.uri }) {
                            listOf(foundUpdated) + mapped
                        } else {
                            mapped
                        }
                    } else {
                        mapList(cs.bookmarks)
                    }
                    cur.copy(
                        communityState = cs.copy(
                            posts = updatedPosts,
                            activeThreadPosts = updatedThread,
                            searchResults = updatedSearch,
                            bookmarks = updatedBookmarks,
                            profilePosts = updatedProfile,
                        ),
                    )
                }
            }.onFailure { err -> onBanner("社区操作失败：${err.message}") }
        }
    }

    fun refreshCommunityNotifications(cursor: String? = null) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val res = withContext(Dispatchers.IO) { rpc("community.getNotifications", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("notifications") ?: resp.optJSONArray("items") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optNullableString("uri") ?: "notif-$i"
                        val author = o.optJSONObject("author")
                        val record = o.optJSONObject("record")
                        add(
                            CommunityNotificationItem(
                                id = id,
                                reason = o.optNullableString("reason") ?: o.optNullableString("kind") ?: "like",
                                actorHandle = author?.optNullableString("handle") ?: o.optNullableString("actorHandle") ?: "",
                                actorDisplayName = author?.optNullableString("displayName") ?: o.optNullableString("actorDisplayName") ?: "",
                                text = record?.optNullableString("text") ?: o.optNullableString("text") ?: "",
                                createdAt = o.optNullableString("createdAt") ?: o.optNullableString("created_at") ?: o.optNullableString("indexedAt") ?: "",
                                isRead = o.optBoolean("isRead", o.optBoolean("is_read", false)),
                                subjectUri = o.optNullableString("reasonSubject")
                                    ?: o.optNullableString("reason_subject")
                                    ?: o.optNullableString("postUri")
                                    ?: o.optNullableString("post_uri")
                                    ?: o.optNullableString("subjectUri"),
                            ),
                        )
                    }
                }
                val unreadCount = when {
                    resp.has("unreadCount") && !resp.isNull("unreadCount") -> resp.optInt("unreadCount", 0)
                    resp.has("unread_count") && !resp.isNull("unread_count") -> resp.optInt("unread_count", 0)
                    else -> items.count { !it.isRead }
                }.coerceAtLeast(0)
                state.update {
                    it.copy(
                        communityState = it.communityState.copy(
                            notifications = items,
                            unreadNotificationCount = unreadCount,
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(error = cur.communityState.error ?: err.message))
                }
            }
        }
    }

    fun searchCommunity(query: String, cursor: String? = null) {
        val clean = query.trim()
        val capturedGen = generationFence.currentGeneration
        state.update { it.copy(communityState = it.communityState.copy(searchQuery = clean)) }
        if (clean.isEmpty()) {
            state.update { it.copy(communityState = it.communityState.copy(searchResults = emptyList())) }
            return
        }
        scope.launch {
            val params = JSONObject().put("query", clean)
            cursor?.let { params.put("cursor", it) }
            val res = withContext(Dispatchers.IO) { rpc("community.search", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val hits = parseCommunityPosts(resp.optJSONArray("posts") ?: resp.optJSONArray("results") ?: resp.optJSONArray("items"))
                state.update { it.copy(communityState = it.communityState.copy(searchResults = hits, error = null)) }
            }.onFailure { err ->
                state.update { cur -> cur.copy(communityState = cur.communityState.copy(error = err.message)) }
                onBanner("社区搜索失败：${err.message}")
            }
        }
    }

    fun loadCommunityProfile(actor: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("community.getProfile", JSONObject().put("actor", actor)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val o = resp.optJSONObject("profile") ?: resp.optJSONObject("actor") ?: resp
                val viewer = o.optJSONObject("viewer")
                val following = o.optBoolean("following", viewer?.optNullableString("following") != null)
                val profile = CommunityProfileModel(
                    actor = actor,
                    handle = o.optNullableString("handle") ?: actor,
                    displayName = o.optNullableString("displayName") ?: o.optNullableString("name") ?: actor,
                    description = o.optNullableString("description") ?: o.optNullableString("bio") ?: "",
                    followersCount = o.optInt("followersCount", o.optInt("followers_count", 0)),
                    followsCount = o.optInt("followsCount", o.optInt("follows_count", 0)),
                    postsCount = o.optInt("postsCount", o.optInt("posts_count", 0)),
                    following = following,
                    avatarUrl = o.optNullableString("avatar") ?: o.optNullableString("avatarUrl"),
                    did = o.optNullableString("did").orEmpty(),
                )
                state.update { it.copy(communityState = it.communityState.copy(activeProfile = profile, error = null)) }
                loadCommunityProfilePosts(profile.handle.ifBlank { actor })
            }.onFailure { err ->
                state.update { cur -> cur.copy(communityState = cur.communityState.copy(error = err.message)) }
                onBanner("加载用户资料失败：${err.message}")
            }
        }
    }

    fun toggleCommunityFollow(actor: String, follow: Boolean) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("community.toggleFollow", JSONObject().put("actor", actor).put("follow", follow))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val p = cur.communityState.activeProfile
                    cur.copy(
                        communityState = cur.communityState.copy(
                            activeProfile = if (p != null && (p.actor == actor || p.handle == actor)) {
                                val delta = when {
                                    follow && !p.following -> 1
                                    !follow && p.following -> -1
                                    else -> 0
                                }
                                p.copy(
                                    following = follow,
                                    followersCount = (p.followersCount + delta).coerceAtLeast(0),
                                )
                            } else p,
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { cur -> cur.copy(communityState = cur.communityState.copy(error = err.message)) }
                onBanner("关注操作失败：${err.message}")
            }
        }
    }

    fun refreshCommunityBookmarks() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("community.getBookmarks", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val list = parseCommunityPosts(
                    resp.optJSONArray("bookmarks")
                        ?: resp.optJSONArray("posts")
                        ?: resp.optJSONArray("feed")
                        ?: resp.optJSONArray("items"),
                )
                state.update { it.copy(communityState = it.communityState.copy(bookmarks = list)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(error = cur.communityState.error ?: err.message))
                }
            }
        }
    }

    fun refreshCommunityBots() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("community.listBots", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("bots") ?: resp.optJSONArray("identities") ?: JSONArray()
                val bots = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optNullableString("handle") ?: continue
                        add(
                            CommunityBotIdentity(
                                id = id,
                                handle = o.optNullableString("handle") ?: id,
                                displayName = o.optNullableString("displayName") ?: o.optNullableString("name") ?: id,
                                description = o.optNullableString("description").orEmpty(),
                                chatBotId = o.optLong("chatBotId", o.optLong("bot_id", 0L)).takeIf { it > 0L },
                                did = o.optNullableString("did").orEmpty(),
                                avatarShape = o.optNullableString("avatarShape") ?: o.optNullableString("avatar_shape"),
                                avatarColor = o.optNullableString("avatarColor") ?: o.optNullableString("avatar_color"),
                            ),
                        )
                    }
                }
                state.update { it.copy(communityState = it.communityState.copy(bots = bots)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(error = cur.communityState.error ?: err.message))
                }
            }
        }
    }

    fun reportCommunityContent(postId: String, reasonType: String = "other", reason: String = "") {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("postId", postId).put("reasonType", reasonType)
            if (reason.isNotBlank()) params.put("reason", reason)
            val res = withContext(Dispatchers.IO) { rpc("community.modReport", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { onBanner("已提交社区内容举报") }
                .onFailure { err -> onBanner("举报失败：${err.message}") }
        }
    }

    fun translateCommunityPost(post: CommunityPostItem) {
        val curState = state.value
        val policy = evaluateCommunityPostPolicy(post, isAuthenticated = curState.isAuthenticated)
        if (!policy.canTranslate || post.text.isBlank()) return
        val uri = post.uri.trim().ifBlank { post.id.trim() }
        if (uri.isEmpty()) return

        if (curState.communityState.translatedTextByUri.containsKey(uri)) {
            state.update { cur ->
                cur.copy(
                    communityState = cur.communityState.copy(
                        translatedTextByUri = cur.communityState.translatedTextByUri - uri,
                    ),
                )
            }
            return
        }
        if (uri in curState.communityState.translatingUris) return

        val isEn = curState.uiLanguage.startsWith("en", ignoreCase = true)
        val targetLangCode = if (isEn) "en" else "zh-CN"
        val targetLangLabel = if (isEn) "English" else "Simplified Chinese"
        val isAuthed = curState.isAuthenticated
        val capturedGen = generationFence.currentGeneration

        state.update { cur ->
            cur.copy(
                communityState = cur.communityState.copy(
                    translatingUris = cur.communityState.translatingUris + uri,
                ),
            )
        }

        scope.launch {
            var serverError: String? = null
            if (isAuthed) {
                val serverRes = withContext(Dispatchers.IO) {
                    rpc(
                        "telegram.server.translateMessage",
                        JSONObject()
                            .put("targetLang", targetLangCode)
                            .put("text", post.text),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                if (serverRes.isSuccess) {
                    val resp = serverRes.getOrNull()
                    val translated = resp?.optNullableString("translated_text")
                        ?: resp?.optNullableString("translatedText")
                        ?: resp?.optNullableString("translation")
                        ?: ""
                    if (translated.isNotBlank()) {
                        state.update { cur ->
                            cur.copy(
                                communityState = cur.communityState.copy(
                                    translatingUris = cur.communityState.translatingUris - uri,
                                    translatedTextByUri = cur.communityState.translatedTextByUri + (uri to translated.trim()),
                                ),
                            )
                        }
                        return@launch
                    }
                } else {
                    val msg = serverRes.exceptionOrNull()?.message.orEmpty()
                    val is401 = msg.contains("HTTP 401") ||
                        (msg.contains("401") && (msg.contains("Unauthorized", ignoreCase = true) || msg.contains("invalid token", ignoreCase = true)))
                    if (is401) {
                        state.update { cur ->
                            cur.copy(communityState = cur.communityState.copy(translatingUris = cur.communityState.translatingUris - uri))
                        }
                        onUnauthorized(msg.ifBlank { "HTTP 401" }, capturedGen)
                        return@launch
                    }
                    serverError = msg.ifBlank { "Server translation unavailable" }
                }
            }

            val magpieRes = withContext(Dispatchers.IO) {
                rpc(
                    "magpie.chatComplete",
                    JSONObject().put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", "Translate the community post into $targetLangLabel. Output only the translation."))
                            .put(JSONObject().put("role", "user").put("content", post.text)),
                    ),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            magpieRes.onSuccess { resp ->
                val reply = resp.optNonNullString("reply")
                    .ifBlank { resp.optNonNullString("content") }
                    .ifBlank { resp.optNonNullString("text") }
                    .trim()
                state.update { cur ->
                    val nextMap = if (reply.isNotBlank()) {
                        cur.communityState.translatedTextByUri + (uri to reply)
                    } else {
                        cur.communityState.translatedTextByUri
                    }
                    cur.copy(
                        communityState = cur.communityState.copy(
                            translatingUris = cur.communityState.translatingUris - uri,
                            translatedTextByUri = nextMap,
                        ),
                    )
                }
                if (reply.isBlank()) {
                    onBanner(if (isEn) "Translation service returned empty output" else "翻译服务未返回有效译文")
                }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(communityState = cur.communityState.copy(translatingUris = cur.communityState.translatingUris - uri))
                }
                val detail = serverError ?: err.message ?: (if (isEn) "Translation service unconfigured" else "未配置翻译服务或 Magpie API Key")
                onBanner(if (isEn) "Translation unavailable: $detail" else "翻译暂不可用：$detail")
            }
        }
    }

    // ========================================================================
    // 3. Apple Content Hub & Creations (10 `catalog.*` & `creations.*` RPCs)
    // ========================================================================

    fun loadCatalog(category: String = "all", query: String? = null) {
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = contentHubEpoch.incrementAndGet()
        state.update {
            it.copy(
                contentHubState = it.contentHubState.copy(
                    loading = true,
                    error = null,
                    activeCategory = category,
                    searchQuery = query.orEmpty(),
                ),
            )
        }
        scope.launch {
            val params = JSONObject().put("category", category)
            query?.takeIf { it.isNotBlank() }?.let { params.put("query", it) }
            val res = withContext(Dispatchers.IO) { rpc("catalog.list", params) }
            if (!generationFence.isCurrent(capturedGen) || contentHubEpoch.get() != capturedEpoch) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("items") ?: resp.optJSONArray("catalog") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (!isPublicCatalogJsonObject(o)) continue
                        val id = o.optNullableString("id") ?: o.optNullableString("itemId") ?: continue
                        add(
                            CatalogItemModel(
                                id = id,
                                category = o.optNullableString("category") ?: category,
                                title = o.optNullableString("title") ?: id,
                                subtitle = o.optNullableString("subtitle").orEmpty(),
                                author = o.optNullableString("author") ?: o.optNullableString("creatorName") ?: "",
                                coverUrl = o.optNullableString("coverUrl") ?: o.optNullableString("cover_url"),
                                rating = o.optDouble("rating", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                                progressPercent = o.optInt("progressPercent", o.optInt("progress", 0)).coerceIn(0, 100),
                                bookmarked = o.optBoolean("bookmarked", o.optBoolean("favorite", false)),
                                played = o.optBoolean("played", false),
                                payloadJson = o.toString(),
                            ),
                        )
                    }
                }
                state.update {
                    it.copy(
                        contentHubState = it.contentHubState.copy(
                            loading = false,
                            error = null,
                            catalogItems = items,
                            lastSyncedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { it.copy(contentHubState = it.contentHubState.copy(loading = false, error = err.message)) }
            }
        }
    }

    fun updateCatalogItemState(
        itemId: String,
        progressPercent: Int? = null,
        bookmarked: Boolean? = null,
        played: Boolean? = null,
    ) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("itemId", itemId)
            progressPercent?.let { params.put("progressPercent", it.coerceIn(0, 100)) }
            bookmarked?.let { params.put("bookmarked", it) }
            played?.let { params.put("played", it) }
            val res = withContext(Dispatchers.IO) { rpc("catalog.updateItemState", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val updated = cur.contentHubState.catalogItems.map { item ->
                        if (item.id == itemId) {
                            item.copy(
                                progressPercent = progressPercent ?: item.progressPercent,
                                bookmarked = bookmarked ?: item.bookmarked,
                                played = played ?: item.played,
                            )
                        } else item
                    }
                    cur.copy(contentHubState = cur.contentHubState.copy(catalogItems = updated, error = null))
                }
            }.onFailure { err ->
                state.update { cur -> cur.copy(contentHubState = cur.contentHubState.copy(error = err.message)) }
                onBanner("更新内容状态失败：${err.message}")
            }
        }
    }

    fun loadCatalogLeaderboard(itemId: String, limit: Int = 20) {
        val clean = itemId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("itemId", clean).put("limit", limit.coerceIn(1, 200))
            val res = withContext(Dispatchers.IO) { rpc("catalog.getLeaderboard", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("entries")
                    ?: resp.optJSONArray("leaderboard")
                    ?: resp.optJSONArray("items")
                    ?: JSONArray()
                val entries = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val name = o.optNullableString("displayName")
                            ?: o.optNullableString("display_name")
                            ?: o.optNullableString("name")
                            ?: o.optNullableString("handle")
                            ?: "Player #${i + 1}"
                        add(
                            CatalogLeaderboardEntry(
                                rank = o.optInt("rank", i + 1).coerceAtLeast(1),
                                displayName = name,
                                score = o.optLong("score", o.optLong("points", 0L)),
                                handle = o.optNullableString("handle").orEmpty(),
                            ),
                        )
                    }
                }
                state.update { cur ->
                    cur.copy(
                        contentHubState = cur.contentHubState.copy(
                            leaderboardByItemId = cur.contentHubState.leaderboardByItemId + (clean to entries),
                            error = null,
                        ),
                    )
                }
            }.onFailure { err ->
                state.update { cur -> cur.copy(contentHubState = cur.contentHubState.copy(error = err.message)) }
                onBanner("加载排行榜失败：${err.message}")
            }
        }
    }

    fun submitCatalogReview(itemId: String, rating: Int, title: String? = null, comment: String = "") {
        val cleanId = itemId.trim().ifBlank { return }
        if (rating !in 1..5) {
            onBanner("评分必须在 1 到 5 星之间")
            return
        }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("itemId", cleanId).put("rating", rating)
            title?.trim()?.takeIf { it.isNotEmpty() }?.let { params.put("title", it) }
            comment.trim().takeIf { it.isNotEmpty() }?.let { params.put("comment", it) }
            val res = withContext(Dispatchers.IO) { rpc("catalog.submitReview", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { onBanner("已提交评分与评价") }
                .onFailure { err -> onBanner("提交评价失败：${err.message}") }
        }
    }

    fun playOrToggleCatalogMusicTrack(item: CatalogItemModel) {
        val curTrack = state.value.contentHubState.nowPlaying
        val hasLivePlayer = synchronized(catalogMusicLock) { catalogMusicPlayer != null }
        if (curTrack?.itemId == item.id && hasLivePlayer) {
            if (curTrack.loading) {
                stopCatalogMusicPlayback(clearState = true)
            } else {
                toggleNowPlayingPlayback()
            }
            return
        }
        val meta = parseCatalogMusicTrack(item)
        val isZh = !isEnglishLanguage(state.value.uiLanguage)
        if (meta.audioUrl == null) {
            onBanner(if (isZh) "该曲目暂无可播放音频流" else "This catalog item has no playable audio stream")
            return
        }

        stopCatalogMusicPlayback(clearState = false)
        val myEpoch = catalogMusicPlaybackEpoch.incrementAndGet()
        state.update { cur ->
            cur.copy(
                contentHubState = cur.contentHubState.copy(
                    nowPlaying = NowPlayingTrackState(
                        itemId = meta.itemId,
                        title = meta.title,
                        artist = meta.artist,
                        isPlaying = false,
                        positionMs = 0L,
                        durationMs = meta.durationMs,
                        audioUrl = meta.audioUrl,
                        loading = true,
                        error = null,
                    ),
                ),
            )
        }

        val playerRes = runCatching {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build(),
            )
            mp.setDataSource(meta.audioUrl)
            mp.setOnPreparedListener { preparedMp ->
                val isCurrent = catalogMusicPlaybackEpoch.get() == myEpoch &&
                    synchronized(catalogMusicLock) { catalogMusicPlayer === preparedMp }
                if (!isCurrent) {
                    runCatching { preparedMp.release() }
                    return@setOnPreparedListener
                }
                synchronized(catalogMusicLock) { catalogMusicPrepared = true }
                val realDurMs = runCatching { preparedMp.duration.toLong() }
                    .getOrDefault(0L)
                    .takeIf { it > 0L }
                    ?: meta.durationMs
                val startRes = runCatching { preparedMp.start() }
                if (startRes.isFailure) {
                    stopCatalogMusicPlayback(clearState = true)
                    onBanner(
                        if (isZh) "音频播放启动失败：${startRes.exceptionOrNull()?.message.orEmpty()}"
                        else "Failed to start audio playback: ${startRes.exceptionOrNull()?.message.orEmpty()}",
                    )
                    return@setOnPreparedListener
                }
                state.update { cur ->
                    val np = cur.contentHubState.nowPlaying
                    if (np != null && np.itemId == meta.itemId) {
                        cur.copy(
                            contentHubState = cur.contentHubState.copy(
                                nowPlaying = np.copy(
                                    isPlaying = true,
                                    loading = false,
                                    durationMs = realDurMs,
                                    positionMs = 0L,
                                    error = null,
                                ),
                            ),
                        )
                    } else cur
                }
                updateCatalogItemState(item.id, null, null, true)
                launchCatalogMusicTicker(myEpoch)
            }
            mp.setOnCompletionListener { completedMp ->
                val isCurrent = catalogMusicPlaybackEpoch.get() == myEpoch &&
                    synchronized(catalogMusicLock) { catalogMusicPlayer === completedMp }
                if (!isCurrent) return@setOnCompletionListener
                catalogMusicTickerJob?.cancel()
                catalogMusicTickerJob = null
                state.update { cur ->
                    val np = cur.contentHubState.nowPlaying
                    if (np != null && np.itemId == meta.itemId) {
                        cur.copy(
                            contentHubState = cur.contentHubState.copy(
                                nowPlaying = np.copy(
                                    isPlaying = false,
                                    loading = false,
                                    positionMs = np.durationMs,
                                ),
                            ),
                        )
                    } else cur
                }
            }
            mp.setOnErrorListener { _, what, extra ->
                if (catalogMusicPlaybackEpoch.get() == myEpoch) {
                    stopCatalogMusicPlayback(clearState = true)
                    onBanner(
                        if (isZh) "音频流播放失败 ($what/$extra)"
                        else "Audio stream playback failed ($what/$extra)",
                    )
                }
                true
            }
            synchronized(catalogMusicLock) {
                catalogMusicPlayer = mp
                catalogMusicPrepared = false
            }
            mp.prepareAsync()
            mp
        }
        if (playerRes.isFailure) {
            stopCatalogMusicPlayback(clearState = true)
            val errMsg = playerRes.exceptionOrNull()?.message.orEmpty()
            onBanner(
                if (isZh) "无法加载音频流：$errMsg"
                else "Unable to load audio stream: $errMsg",
            )
        }
    }

    fun toggleNowPlayingPlayback() {
        val current = state.value.contentHubState.nowPlaying ?: return
        val isZh = !isEnglishLanguage(state.value.uiLanguage)
        val (mp, prepared) = synchronized(catalogMusicLock) { catalogMusicPlayer to catalogMusicPrepared }
        if (mp == null || !prepared) {
            stopCatalogMusicPlayback(clearState = true)
            onBanner(if (isZh) "该曲目暂无可播放音频流" else "This catalog item has no playable audio stream")
            return
        }
        val nextPlaying = !current.isPlaying
        val opRes = runCatching {
            if (nextPlaying) mp.start() else mp.pause()
        }
        if (opRes.isFailure) {
            stopCatalogMusicPlayback(clearState = true)
            onBanner(
                if (isZh) "切换播放状态失败：${opRes.exceptionOrNull()?.message.orEmpty()}"
                else "Audio playback control failed: ${opRes.exceptionOrNull()?.message.orEmpty()}",
            )
            return
        }
        val realPosMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(current.positionMs).coerceAtLeast(0L)
        state.update { cur ->
            val np = cur.contentHubState.nowPlaying ?: return@update cur
            cur.copy(
                contentHubState = cur.contentHubState.copy(
                    nowPlaying = np.copy(isPlaying = nextPlaying, positionMs = realPosMs, loading = false),
                ),
            )
        }
        if (nextPlaying) {
            launchCatalogMusicTicker(catalogMusicPlaybackEpoch.get())
        } else {
            catalogMusicTickerJob?.cancel()
            catalogMusicTickerJob = null
        }
    }

    fun stopCatalogMusicPlayback(clearState: Boolean = true) {
        catalogMusicPlaybackEpoch.incrementAndGet()
        catalogMusicTickerJob?.cancel()
        catalogMusicTickerJob = null
        val oldPlayer = synchronized(catalogMusicLock) {
            val prev = catalogMusicPlayer
            catalogMusicPlayer = null
            catalogMusicPrepared = false
            prev
        }
        if (oldPlayer != null) {
            runCatching {
                if (oldPlayer.isPlaying) oldPlayer.stop()
            }
            runCatching { oldPlayer.reset() }
            runCatching { oldPlayer.release() }
        }
        if (clearState) {
            state.update { cur -> cur.copy(contentHubState = cur.contentHubState.copy(nowPlaying = null)) }
        }
    }

    private fun launchCatalogMusicTicker(epoch: Long) {
        catalogMusicTickerJob?.cancel()
        catalogMusicTickerJob = scope.launch {
            while (isActive && catalogMusicPlaybackEpoch.get() == epoch) {
                val (mp, prepared) = synchronized(catalogMusicLock) { catalogMusicPlayer to catalogMusicPrepared }
                val np = state.value.contentHubState.nowPlaying
                if (mp == null || !prepared || np == null || !np.isPlaying) break
                val actuallyPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
                if (!actuallyPlaying) break
                val posMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(np.positionMs).coerceAtLeast(0L)
                val durMs = runCatching { mp.duration.toLong() }.getOrDefault(np.durationMs).takeIf { it > 0L } ?: np.durationMs
                state.update { cur ->
                    val live = cur.contentHubState.nowPlaying ?: return@update cur
                    if (live.itemId != np.itemId) return@update cur
                    cur.copy(
                        contentHubState = cur.contentHubState.copy(
                            nowPlaying = live.copy(
                                positionMs = posMs,
                                durationMs = durMs,
                            ),
                        ),
                    )
                }
                delay(250)
            }
        }
    }

    fun setNowPlayingTrack(track: NowPlayingTrackState?) {
        if (track == null) {
            stopCatalogMusicPlayback(clearState = true)
            return
        }
        val activeItemId = state.value.contentHubState.nowPlaying?.itemId
        if (activeItemId != null && activeItemId != track.itemId) {
            stopCatalogMusicPlayback(clearState = false)
        }
        state.update { it.copy(contentHubState = it.contentHubState.copy(nowPlaying = track)) }
    }

    fun refreshCreations() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("creations.list", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("creations") ?: resp.optJSONArray("items") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optNullableString("creationId") ?: continue
                        val status = o.optNullableString("status") ?: "draft"
                        val visibility = o.optNullableString("visibility")
                            ?: if (status.equals("published", ignoreCase = true)) "public" else "private"
                        add(
                            CreationItemModel(
                                id = id,
                                kind = o.optNullableString("kind") ?: "book",
                                title = o.optNullableString("title") ?: id,
                                summary = o.optNullableString("summary") ?: o.optNullableString("description") ?: "",
                                status = status,
                                revision = o.optInt("revision", 1),
                                updatedAtMs = o.optLong("updatedAtMs", o.optLong("updated_at_ms", 0L)),
                                visibility = visibility,
                            ),
                        )
                    }
                }
                state.update { it.copy(contentHubState = it.contentHubState.copy(creations = items)) }
            }.onFailure { err ->
                state.update { cur ->
                    cur.copy(contentHubState = cur.contentHubState.copy(error = cur.contentHubState.error ?: err.message))
                }
            }
        }
    }

    fun createCreation(kind: String, title: String, summary: String = "", payload: JSONObject = JSONObject()) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("kind", kind)
                .put("title", title)
                .put("summary", summary)
                .put("visibility", "private")
                .put("payload", payload)
            val res = withContext(Dispatchers.IO) { rpc("creations.create", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已保存私密创作草稿「$title」")
                refreshCreations()
            }.onFailure { err -> onBanner("创建失败：${err.message}") }
        }
    }

    fun updateCreation(
        creationId: String,
        title: String? = null,
        summary: String? = null,
        visibility: String? = null,
        expectedRevision: Int? = null,
        payload: JSONObject? = null,
    ) {
        val cleanId = creationId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("creationId", cleanId)
            title?.trim()?.takeIf { it.isNotEmpty() }?.let { params.put("title", it) }
            summary?.let { params.put("summary", it) }
            visibility?.trim()?.takeIf { it.isNotEmpty() }?.let { params.put("visibility", it) }
            expectedRevision?.let { params.put("expectedRevision", it) }
            payload?.let { params.put("payload", it) }
            val res = withContext(Dispatchers.IO) { rpc("creations.update", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已更新创作草稿")
                refreshCreations()
            }.onFailure { err -> onBanner("更新草稿失败：${err.message}") }
        }
    }

    fun submitCreationForReview(creationId: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("creations.submitReview", JSONObject().put("creationId", creationId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已提交审核")
                refreshCreations()
            }.onFailure { err -> onBanner("提交审核失败：${err.message}") }
        }
    }

    fun unpublishCreation(creationId: String) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("creations.unpublish", JSONObject().put("creationId", creationId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已下架作品")
                refreshCreations()
            }.onFailure { err -> onBanner("下架失败：${err.message}") }
        }
    }

    // ========================================================================
    // 4. Custom JSON Themes (4 `theme.*` RPCs)
    // ========================================================================

    fun validateCustomThemeJson(json: String): Result<JSONObject> =
        rpc("theme.validateCustomJson", JSONObject().put("json", json))

    fun saveCustomThemeJson(json: String, id: String? = null) {
        val capturedGen = generationFence.currentGeneration
        themesEpoch.incrementAndGet()
        scope.launch {
            val params = JSONObject().put("json", json)
            id?.takeIf { it.isNotBlank() }?.let { params.put("id", it) }
            val res = withContext(Dispatchers.IO) { rpc("theme.saveCustomJson", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("自定义 JSON 主题已验证并保存")
                refreshCustomThemes()
            }.onFailure { err -> onBanner("主题校验失败：${err.message}") }
        }
    }

    fun refreshCustomThemes() {
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = themesEpoch.get()
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("theme.listCustomThemes", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen) || themesEpoch.get() != capturedEpoch) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("themes") ?: JSONArray()
                val themes = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optNullableString("themeId") ?: continue
                        val palObj = o.optJSONObject("palette")
                        val palMap = buildMap<String, String> {
                            if (palObj != null) {
                                val keys = palObj.keys()
                                while (keys.hasNext()) {
                                    val k = keys.next()
                                    palObj.optNullableString(k)?.let { put(k, it) }
                                }
                            }
                        }
                        add(
                            CustomJsonThemeSummary(
                                id = id,
                                name = o.optNullableString("name") ?: id,
                                appearance = o.optNullableString("appearance") ?: "dark",
                                palette = palMap,
                                createdAtMs = o.optLong("createdAtMs", 0L),
                                updatedAtMs = o.optLong("updatedAtMs", 0L),
                            ),
                        )
                    }
                }
                state.update { it.copy(customThemes = themes) }
            }
        }
    }

    fun deleteCustomTheme(id: String) {
        val capturedGen = generationFence.currentGeneration
        themesEpoch.incrementAndGet()
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("theme.deleteCustomTheme", JSONObject().put("id", id)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur -> cur.copy(customThemes = cur.customThemes.filterNot { it.id == id }) }
            }.onFailure { err ->
                onBanner("删除自定义主题失败：${err.message}")
            }
        }
    }

    // ========================================================================
    // 5. IM Parity Hooks (Instant View, Scheduled Messages, Topics, Stories)
    // ========================================================================

    fun fetchInstantView(url: String) {
        val clean = url.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.fetchInstantView", JSONObject().put("url", clean)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val blocksArr = resp.optJSONArray("blocks")
                val blocks = buildList {
                    if (blocksArr != null) {
                        for (i in 0 until blocksArr.length()) {
                            val b = blocksArr.opt(i)
                            when (b) {
                                is String -> if (b.isNotBlank()) add(b)
                                is JSONObject -> (b.optNullableString("text") ?: b.optNullableString("html"))?.let(::add)
                            }
                        }
                    }
                }
                state.update {
                    it.copy(
                        activeInstantView = InstantViewArticle(
                            url = resp.optNullableString("url") ?: clean,
                            title = resp.optNullableString("title") ?: clean,
                            siteName = resp.optNullableString("siteName") ?: resp.optNullableString("site_name") ?: "",
                            author = resp.optNullableString("author").orEmpty(),
                            summary = resp.optNullableString("summary").orEmpty(),
                            blocks = blocks,
                        ),
                    )
                }
            }.onFailure { err -> onBanner("Instant View 加载失败：${err.message}") }
        }
    }

    fun closeInstantView() {
        state.update { it.copy(activeInstantView = null) }
    }

    fun refreshScheduledMessages(chatId: String) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.listScheduled", JSONObject().put("chatId", numericId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("messages") ?: resp.optJSONArray("scheduled") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optLong("id", 0L).takeIf { it > 0L }?.toString()
                            ?: o.optNullableString("id")
                            ?: continue
                        add(
                            ScheduledMessageItem(
                                id = id,
                                chatId = chatId,
                                text = o.optNonNullString("text"),
                                scheduledAtMs = parseScheduledTimestampMs(o),
                                status = o.optNullableString("status") ?: "scheduled",
                                sendWhenOnline = o.optBoolean("sendWhenOnline", o.optBoolean("send_when_online", false)),
                            ),
                        )
                    }
                }
                state.update { cur ->
                    cur.copy(scheduledMessagesByChat = cur.scheduledMessagesByChat + (chatId to items))
                }
            }
        }
    }

    fun sendScheduledMessage(chatId: String, text: String, scheduledAtMs: Long, sendWhenOnline: Boolean = false) {
        val chat = state.value.chats.firstOrNull { it.id == chatId }
        if (chat?.isSecretChat == true) {
            onBanner(
                if (chat.secretChatState == "destroyed") "Secret chat destroyed — messages scrubbed"
                else "E2EE_PLAINTEXT_FORBIDDEN: 加密聊天不支持明文定时发送",
            )
            return
        }
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("chatId", numericId)
                .put("text", text)
                .put("scheduledAtMs", scheduledAtMs)
                .put("sendWhenOnline", sendWhenOnline)
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.sendScheduled", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已排期定时发送消息")
                refreshScheduledMessages(chatId)
            }.onFailure { err -> onBanner("创建定时消息失败：${err.message}") }
        }
    }

    fun updateScheduledMessage(chatId: String, msgId: String, text: String?, scheduleAtMs: Long?) {
        val chat = state.value.chats.firstOrNull { it.id == chatId }
        if (chat?.isSecretChat == true) {
            onBanner("E2EE_PLAINTEXT_FORBIDDEN: 加密聊天不支持修改明文定时消息")
            return
        }
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("chatId", numericId)
                .put("messageId", msgId.toLongOrNull() ?: msgId)
            text?.let { params.put("text", it) }
            scheduleAtMs?.let {
                params.put("scheduled_at_ms", it)
                params.put("scheduledAtMs", it)
            }
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.updateScheduled", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已更新定时消息")
                refreshScheduledMessages(chatId)
            }.onFailure { err -> onBanner("更新定时消息失败：${err.message}") }
        }
    }

    fun deleteScheduledMessage(chatId: String, msgId: String) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("chatId", numericId)
                .put("messageId", msgId.toLongOrNull() ?: msgId)
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.deleteScheduled", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val remaining = cur.scheduledMessagesByChat[chatId].orEmpty().filterNot { it.id == msgId }
                    cur.copy(scheduledMessagesByChat = cur.scheduledMessagesByChat + (chatId to remaining))
                }
                onBanner("已取消定时消息")
            }.onFailure { err -> onBanner("取消定时消息失败：${err.message}") }
        }
    }

    fun sendScheduledMessageNow(chatId: String, messageId: String) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("chatId", numericId).put("messageId", messageId)
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.sendScheduledNow", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                onBanner("已立即发送排期消息")
                refreshScheduledMessages(chatId)
            }.onFailure { err -> onBanner("立即发送失败：${err.message}") }
        }
    }

    fun refreshServerTopics(chatId: String) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.listTopics", JSONObject().put("chatId", numericId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("topics") ?: JSONArray()
                val topics = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val tid = o.optLong("id", 0L).takeIf { it > 0L }?.toString() ?: o.optNullableString("id") ?: continue
                        add(
                            TelegramForumTopic(
                                id = tid,
                                conversationId = chatId,
                                title = o.optNullableString("title") ?: "Topic #$tid",
                                iconEmoji = o.optNullableString("icon_emoji") ?: o.optNullableString("iconEmoji") ?: "💡",
                                isPinned = o.optBoolean("is_pinned", false),
                                isClosed = o.optBoolean("is_closed", false),
                            ),
                        )
                    }
                }
                state.update { cur -> cur.copy(topicsByChat = cur.topicsByChat + (chatId to topics)) }
            }
        }
    }

    fun createServerTopic(chatId: String, title: String, iconEmoji: String = "💡", iconColor: Long? = null) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("chatId", numericId).put("title", title).put("iconEmoji", iconEmoji)
            iconColor?.let { params.put("iconColor", it) }
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.createTopic", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { refreshServerTopics(chatId) }
                .onFailure { err -> onBanner("创建话题失败：${err.message}") }
        }
    }

    fun refreshServerStories() {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.listStories", JSONObject()) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("stories") ?: JSONArray()
                val stories = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: o.optLong("id", 0L).takeIf { it > 0L }?.toString() ?: continue
                        add(
                            TelegramStoryItem(
                                id = id,
                                authorId = o.optNullableString("author_id") ?: o.optNullableString("authorId") ?: "",
                                authorName = o.optNullableString("author_name") ?: o.optNullableString("authorName") ?: "User",
                                avatarSeed = o.optNullableString("author_id") ?: id,
                                caption = o.optNullableString("caption").orEmpty(),
                                headline = o.optNullableString("headline").orEmpty(),
                                viewCount = o.optInt("view_count", 0),
                                reactionsCount = o.optInt("reactions_count", 0),
                            ),
                        )
                    }
                }
                state.update { it.copy(stories = stories) }
            }
        }
    }

    // ========================================================================
    // 6. Orca "Needs You" Priority-Folded Inbox (F27)
    // ========================================================================

    fun refreshOrcaInbox() {
        state.update { cur ->
            val needsYou = mutableListOf<OrcaInboxItem>()
            val fyi = mutableListOf<OrcaInboxItem>()

            // 1. Mika on-device pending confirmation / input prompts are ALWAYS pinned at top
            cur.mikaSnapshot.pendingConfirmationPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
                needsYou += OrcaInboxItem(
                    id = "mika-confirm-${cur.mikaSnapshot.pendingAskId ?: "active"}",
                    kind = "mika_confirmation",
                    title = "Mika Confirmation",
                    summary = prompt,
                    chatId = cur.mikaSnapshot.pendingAskThreadId,
                    botHandle = "mika",
                    priorityHigh = true,
                    status = "pending",
                    mikaThreadId = cur.mikaSnapshot.pendingAskThreadId,
                    mikaAskId = cur.mikaSnapshot.pendingAskId,
                )
            }
            cur.mikaSnapshot.pendingInputPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
                needsYou += OrcaInboxItem(
                    id = "mika-input-${cur.mikaSnapshot.pendingAskId ?: "active"}",
                    kind = "mika_input",
                    title = "Mika Input Needed",
                    summary = prompt,
                    chatId = cur.mikaSnapshot.pendingAskThreadId,
                    botHandle = "mika",
                    priorityHigh = true,
                    status = "pending",
                    mikaThreadId = cur.mikaSnapshot.pendingAskThreadId,
                    mikaAskId = cur.mikaSnapshot.pendingAskId,
                )
            }

            // 2. Pending server HITL approvals (Routines + Hermes Studio) are NEVER hidden below the fold
            cur.routinesTasks.approvals.filter { it.status.equals("pending", ignoreCase = true) }.forEach { appr ->
                needsYou += OrcaInboxItem(
                    id = "appr-${appr.id}",
                    kind = "approval",
                    title = appr.toolName,
                    summary = appr.summary,
                    priorityHigh = true,
                    status = appr.status,
                    approvalId = appr.id,
                )
            }
            cur.hermesStudio.approvals.filter { it.status.equals("pending", ignoreCase = true) }.forEach { appr ->
                if (needsYou.none { it.approvalId == appr.id }) {
                    needsYou += OrcaInboxItem(
                        id = "hermes-appr-${appr.id}",
                        kind = "approval",
                        title = appr.toolName,
                        summary = appr.summary.ifBlank { appr.riskTier.code },
                        priorityHigh = true,
                        status = appr.status,
                        approvalId = appr.id,
                    )
                }
            }

            // 3. Pending local connector reauth & browser takeover cards
            val seenReauthConnIds = mutableSetOf<String>()
            cur.localCardsByChat.forEach { (cid, cards) ->
                cards.filterNot { it.terminal }.forEach { card ->
                    val normCardKind = card.cardKind.trim().lowercase(Locale.ROOT)
                    val isConnectorAction = normCardKind == "connectoraction"
                    val payloadObj = runCatching { JSONObject(card.payloadJson) }.getOrNull()
                    val connId = payloadObj?.optNullableString("connectionId")
                        ?: payloadObj?.optNullableString("connection_id")
                    if (connId != null && isConnectorAction) {
                        seenReauthConnIds += connId.lowercase(Locale.ROOT)
                    }
                    val high = normCardKind in HIGH_PRIORITY_LOCAL_CARD_KINDS
                    val item = OrcaInboxItem(
                        id = "card-${card.cardId}",
                        kind = when {
                            isConnectorAction -> "connector_reauth"
                            high -> "takeover"
                            else -> "fyi"
                        },
                        title = payloadObj?.optNullableString("title") ?: card.cardKind,
                        summary = payloadObj?.optNullableString("reason")
                            ?: payloadObj?.optNullableString("instruction")
                            ?: card.status,
                        chatId = cid.toString(),
                        priorityHigh = high,
                        status = card.status,
                        createdAtMs = card.updatedAtMs,
                        connectionId = connId,
                        cardId = card.cardId,
                    )
                    if (high) needsYou += item else fyi += item
                }
            }

            // 4. Marketplace connections in needs_reauth status (even when no chat is open)
            cur.marketplace.connections
                .filter { it.status.equals("needs_reauth", ignoreCase = true) }
                .forEach { conn ->
                    if (conn.appId.lowercase(Locale.ROOT) !in seenReauthConnIds) {
                        needsYou += OrcaInboxItem(
                            id = "conn-reauth-${conn.appId}",
                            kind = "connector_reauth",
                            title = conn.accountLabel?.ifBlank { null } ?: conn.appId,
                            summary = conn.lastError ?: "Needs re-authorization",
                            priorityHigh = true,
                            status = conn.status,
                            connectionId = conn.appId,
                        )
                    }
                }

            // 5. Background tasks (Mika or Hermes): WAITING/ANOMALY pinned to Needs You with dedicated
            // `task_attention` kind (deduplicated against active Mika confirmation/input prompts).
            val activeMikaPrompt = !cur.mikaSnapshot.pendingConfirmationPrompt.isNullOrBlank() ||
                !cur.mikaSnapshot.pendingInputPrompt.isNullOrBlank()
            val mikaAskThreadId = cur.mikaSnapshot.pendingAskThreadId?.trim()?.takeIf { it.isNotEmpty() }

            cur.backgroundTasks.forEach { task ->
                if (!task.status.isActive) return@forEach
                val isMikaTask = task.kind == BackgroundTaskKind.MIKA_PHONE || task.id.startsWith("mika-")
                if (isMikaTask && activeMikaPrompt) {
                    val taskThread = task.chatId?.trim()?.takeIf { it.isNotEmpty() }
                        ?: task.id.removePrefix("mika-").takeIf { it.isNotBlank() }
                    if (mikaAskThreadId == null || taskThread == null || taskThread == mikaAskThreadId) {
                        return@forEach
                    }
                }
                val needsAction = task.status == BackgroundTaskStatus.WAITING ||
                    task.status == BackgroundTaskStatus.ANOMALY_DETECTED
                val item = OrcaInboxItem(
                    id = "task-${task.id}",
                    kind = if (needsAction) "task_attention" else "fyi",
                    title = task.title,
                    summary = task.detail,
                    chatId = task.chatId,
                    priorityHigh = needsAction,
                    status = task.status.wire,
                    createdAtMs = task.startedAtMs,
                    taskId = task.id,
                )
                if (item.priorityHigh) needsYou += item else fyi += item
            }

            cur.copy(
                orcaInboxState = cur.orcaInboxState.copy(
                    loading = false,
                    needsYouItems = needsYou.distinctBy { it.id },
                    fyiItems = fyi.distinctBy { it.id },
                    lastSyncedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun toggleOrcaFyiCollapsed() {
        state.update { cur ->
            cur.copy(orcaInboxState = cur.orcaInboxState.copy(fyiCollapsed = !cur.orcaInboxState.fyiCollapsed))
        }
    }

    // ========================================================================
    // Parsers (ArtEmulatingJSONObject-safe)
    // ========================================================================

    private fun parseBillingPlans(resp: JSONObject): List<BillingPlanItem> {
        val arr = resp.optJSONArray("plans") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val rawEl = arr.opt(i)
                if (rawEl is String) {
                    val pid = rawEl.trim().ifBlank { continue }
                    add(
                        BillingPlanItem(
                            id = pid,
                            name = defaultPlanName(pid),
                            description = "",
                            priceMonthlyCents = 0L,
                            currency = resp.optNullableString("currency") ?: "USD",
                        ),
                    )
                    continue
                }
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNullableString("id")
                    ?: o.optNullableString("planId")
                    ?: o.optNullableString("plan_id")
                    ?: o.optNullableString("planTier")
                    ?: o.optNullableString("plan_tier")
                    ?: continue
                val featuresArr = o.optJSONArray("features")
                val features = buildList {
                    if (featuresArr != null) {
                        for (j in 0 until featuresArr.length()) {
                            featuresArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                add(
                    BillingPlanItem(
                        id = id,
                        name = o.optNullableString("name") ?: defaultPlanName(id),
                        description = o.optNullableString("description").orEmpty(),
                        priceMonthlyCents = parseCentsOrMicros(
                            obj = o,
                            centKeys = listOf("priceMonthlyCents", "price_monthly_cents", "monthlyPriceCents", "priceCents"),
                            microKeys = listOf("price_monthly_micros", "monthly_price_micros", "price_usd_micros", "priceMonthlyMicros"),
                            fallback = 0L,
                        ),
                        currency = o.optNullableString("currency") ?: "USD",
                        features = features,
                        badge = o.optNullableString("badge"),
                    ),
                )
            }
        }
    }

    private fun defaultPlanName(planId: String): String = when (planId.lowercase()) {
        "free" -> "Free"
        "go" -> "Go"
        "go_plus", "goplus" -> "Go Plus"
        "go_team", "go_teams", "team", "teams" -> "Go Teams"
        "credits", "credit" -> "Pay-As-You-Go Credits"
        else -> planId
    }

    private fun parseAllowanceWindowObj(label: String, o: JSONObject): BillingAllowanceWindow {
        val hasExplicitPpm = (o.has("usedPpm") && !o.isNull("usedPpm")) ||
            (o.has("used_ppm") && !o.isNull("used_ppm"))
        val usedPpm = if (hasExplicitPpm) {
            o.optLong("usedPpm", o.optLong("used_ppm", 0L)).coerceAtLeast(0L)
        } else if (o.has("percent") && !o.isNull("percent")) {
            val pct = o.optDouble("percent", 0.0).takeIf { !it.isNaN() && !it.isInfinite() } ?: 0.0
            (pct.coerceIn(0.0, 100.0) * 10_000.0).toLong()
        } else if (o.has("used_pct") && !o.isNull("used_pct")) {
            val pct = o.optDouble("used_pct", 0.0).takeIf { !it.isNaN() && !it.isInfinite() } ?: 0.0
            (pct.coerceIn(0.0, 100.0) * 10_000.0).toLong()
        } else {
            0L
        }
        val limitPpm = when {
            o.has("limitPpm") && !o.isNull("limitPpm") -> o.optLong("limitPpm", 0L).coerceAtLeast(0L)
            o.has("limit_ppm") && !o.isNull("limit_ppm") -> o.optLong("limit_ppm", 0L).coerceAtLeast(0L)
            else -> 1_000_000L
        }
        val resetsAt = o.optNullableString("resetsAt") ?: o.optNullableString("resets_at") ?: ""
        return BillingAllowanceWindow(
            windowName = label,
            usedPpm = usedPpm,
            limitPpm = limitPpm,
            resetsAt = resetsAt,
        )
    }

    private fun parseAllowanceWindows(resp: JSONObject): List<BillingAllowanceWindow> {
        val arr = resp.optJSONArray("windows")
            ?: resp.optJSONArray("allowanceWindows")
            ?: resp.optJSONArray("allowance_windows")
        if (arr != null) {
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optNullableString("window") ?: o.optNullableString("name") ?: continue
                    add(parseAllowanceWindowObj(name, o))
                }
            }
        }
        val out = mutableListOf<BillingAllowanceWindow>()
        val sourceObjs = listOfNotNull(resp.optJSONObject("go"), resp)
        val keyPairs = listOf(
            "rolling" to "5h",
            "fiveHour" to "5h",
            "five_hour" to "5h",
            "5h" to "5h",
            "weekly" to "weekly",
            "monthly" to "monthly",
        )
        sourceObjs.forEach { src ->
            keyPairs.forEach { (key, label) ->
                val o = src.optJSONObject(key) ?: return@forEach
                if (out.none { it.windowName == label }) {
                    out += parseAllowanceWindowObj(label, o)
                }
            }
        }
        return out
    }

    private fun parseScheduledTimestampMs(o: JSONObject): Long {
        val raw = when {
            o.has("scheduledAtMs") && !o.isNull("scheduledAtMs") -> o.optLong("scheduledAtMs", 0L)
            o.has("scheduled_at_ms") && !o.isNull("scheduled_at_ms") -> o.optLong("scheduled_at_ms", 0L)
            o.has("scheduleDate") && !o.isNull("scheduleDate") -> o.optLong("scheduleDate", 0L)
            o.has("schedule_date") && !o.isNull("schedule_date") -> o.optLong("schedule_date", 0L)
            else -> 0L
        }
        return if (raw in 1L until 10_000_000_000L) raw * 1000L else raw.coerceAtLeast(0L)
    }

    private fun parseOptionalCentsOrMicros(
        obj: JSONObject,
        centKeys: List<String>,
        microKeys: List<String>,
    ): Long? {
        for (k in centKeys) {
            if (obj.has(k) && !obj.isNull(k)) return obj.optLong(k, 0L)
        }
        for (k in microKeys) {
            if (obj.has(k) && !obj.isNull(k)) return obj.optLong(k, 0L) / 10_000L
        }
        return null
    }

    private fun parseCentsOrMicros(
        obj: JSONObject,
        centKeys: List<String>,
        microKeys: List<String>,
        fallback: Long,
    ): Long = parseOptionalCentsOrMicros(obj, centKeys, microKeys) ?: fallback

    private fun parseCommunityPosts(arr: JSONArray?): List<CommunityPostItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseCommunityPost(o)?.let(::add)
            }
        }
    }

    private fun parseCommunityThreadReplies(arr: JSONArray?, remainingDepth: Int = 8): List<CommunityPostItem> {
        if (arr == null || remainingDepth <= 0) return emptyList()
        val out = mutableListOf<CommunityPostItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            parseCommunityPost(o)?.let(out::add)
            val nested = o.optJSONArray("replies") ?: o.optJSONArray("comments")
            if (nested != null) {
                out += parseCommunityThreadReplies(nested, remainingDepth - 1)
            }
        }
        return out
    }

    private fun parseCommunityPost(o: JSONObject): CommunityPostItem? {
        val postObj = o.optJSONObject("post") ?: o
        val id = postObj.optNullableString("id")
            ?: postObj.optNullableString("post_id")
            ?: postObj.optNullableString("postId")
            ?: postObj.optNullableString("uri")
            ?: return null
        val uri = postObj.optNullableString("uri") ?: id
        val author = postObj.optJSONObject("author")
        val record = postObj.optJSONObject("record")
        val valueObj = postObj.optJSONObject("value")
        val viewer = postObj.optJSONObject("viewer")
        val hiderObj = postObj.optJSONObject("contentHider") ?: postObj.optJSONObject("moderation")
        val hasBotLabel = buildList {
            listOf(postObj.optJSONArray("labels"), author?.optJSONArray("labels")).forEach { rawLabelsArr ->
                if (rawLabelsArr != null) {
                    for (j in 0 until rawLabelsArr.length()) {
                        val el = rawLabelsArr.opt(j)
                        when (el) {
                            is String -> add(el)
                            is JSONObject -> el.optNullableString("val")?.let(::add)
                        }
                    }
                }
            }
        }.any { it.trim().equals("bot", ignoreCase = true) }

        val contentHider = buildNormalizedContentHider(
            hiderObj = hiderObj,
            postObj.opt("labels"),
            author?.opt("labels"),
            record?.opt("labels"),
            valueObj?.opt("labels"),
        )

        val embedsArr = postObj.optJSONArray("embeds")
        val embedObj = postObj.optJSONObject("embed")
            ?: record?.optJSONObject("embed")
            ?: valueObj?.optJSONObject("embed")
            ?: embedsArr?.optJSONObject(0)
        val embedTruncated = postObj.optBoolean("embedTruncated", false) ||
            postObj.optBoolean("embedDepthCapped", false) ||
            (embedObj?.optBoolean("embedTruncated", false) == true) ||
            (embedObj?.optBoolean("depthCapped", false) == true)

        val facetsArr = record?.optJSONArray("facets")
            ?: valueObj?.optJSONArray("facets")
            ?: postObj.optJSONArray("facets")

        val liked = postObj.optBoolean("liked", viewer?.optNullableString("like") != null)
        val reposted = postObj.optBoolean("reposted", viewer?.optNullableString("repost") != null)
        val bookmarked = postObj.optBoolean("bookmarked", viewer?.optBoolean("bookmarked", false) == true)

        val pwiRestricted = postObj.optBoolean("pwiRestricted", postObj.optBoolean("pwi_restricted", false))
        val pwiHidden = postObj.optBoolean("pwiHidden", postObj.optBoolean("pwi_hidden", false))
        val allowCopy = postObj.optBoolean("allowCopy", !pwiHidden)
        val allowEmbed = postObj.optBoolean("allowEmbed", !pwiHidden)
        val allowTranslate = postObj.optBoolean("allowTranslate", !pwiHidden)

        val authorDid = author?.optNullableString("did") ?: postObj.optNullableString("authorDid") ?: ""
        val rawAuthorId = author?.optNullableString("id")
            ?: postObj.optNullableString("author_id")
            ?: postObj.optNullableString("authorId")
            ?: postObj.optNullableString("attribution")
            ?: ""
        val explicitBotId = author?.optLong("bot_user_id", 0L)?.takeIf { it > 0L }
            ?: postObj.optLong("bot_user_id", 0L).takeIf { it > 0L }
            ?: postObj.optLong("botUserId", 0L).takeIf { it > 0L }
        val prefixedBotMatch = listOf(rawAuthorId, authorDid, postObj.optNullableString("actor_id").orEmpty())
            .firstNotNullOfOrNull { candidate ->
                val clean = candidate.trim()
                if (clean.startsWith("b:") && clean.length > 2) {
                    clean.removePrefix("b:").toLongOrNull()
                } else null
            }
        val resolvedBotUserId = explicitBotId ?: prefixedBotMatch
        val resolvedBotAttrTag = resolvedBotUserId?.let { "b:$it" }
            ?: rawAuthorId.trim().takeIf { it.startsWith("b:") && it.length > 2 }
        val isBotAuthor = author?.optBoolean("isBot", author.optBoolean("is_bot", false)) == true ||
            hasBotLabel ||
            resolvedBotUserId != null ||
            resolvedBotAttrTag != null

        return CommunityPostItem(
            id = id,
            uri = uri,
            authorHandle = author?.optNullableString("handle") ?: postObj.optNullableString("authorHandle") ?: "",
            authorDisplayName = author?.optNullableString("displayName") ?: postObj.optNullableString("authorDisplayName") ?: "",
            authorAvatarUrl = author?.optNullableString("avatar"),
            text = record?.optNullableString("text")
                ?: valueObj?.optNullableString("text")
                ?: postObj.optNullableString("text")
                ?: postObj.optNullableString("body")
                ?: "",
            createdAt = record?.optNullableString("createdAt")
                ?: valueObj?.optNullableString("createdAt")
                ?: postObj.optNullableString("createdAt")
                ?: "",
            likeCount = postObj.optInt("likeCount", postObj.optInt("like_count", 0)),
            repostCount = postObj.optInt("repostCount", postObj.optInt("repost_count", 0)),
            replyCount = postObj.optInt("replyCount", postObj.optInt("reply_count", 0)),
            liked = liked,
            reposted = reposted,
            bookmarked = bookmarked,
            embedJson = embedObj?.toString(),
            embedTruncated = embedTruncated,
            pwiRestricted = pwiRestricted,
            contentHider = contentHider,
            facetsJson = facetsArr?.toString(),
            pwiHidden = pwiHidden,
            allowCopy = allowCopy,
            allowEmbed = allowEmbed,
            allowTranslate = allowTranslate,
            authorDid = authorDid,
            authorIsBot = isBotAuthor,
            botUserId = resolvedBotUserId,
            botAttributionTag = resolvedBotAttrTag,
        )
    }
}
