package com.ombhrum.fabushi.telegram

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.ombhrum.fabushi.FabushiPayBilling
import com.ombhrum.fabushi.FabushiPlayProducts
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ============================================================================
// Pure-JVM V51 Billing Helpers (`F28`, `R16`, `E19`, `AC-13`)
// ============================================================================

@Immutable
data class AllowanceRingSpec(
    val windowName: String,
    val labelEn: String,
    val labelZh: String,
    val clampedFraction: Float,
    val percentInt: Int,
    val severity: String, // "normal" | "warning" | "danger"
    val resetsAt: String,
)

/**
 * Pure-JVM Go Allowance ring calculator guarding `limitPpm <= 0L`, `NaN`, and `±Infinity`,
 * clamping progress strictly to `[0f, 1f]`.
 */
fun resolveAllowanceRingSpec(window: BillingAllowanceWindow): AllowanceRingSpec {
    val safeUsed = window.usedPpm.coerceAtLeast(0L)
    val rawFraction = if (window.limitPpm <= 0L) {
        0.0
    } else {
        safeUsed.toDouble() / window.limitPpm.toDouble()
    }
    val clamped = if (rawFraction.isNaN() || rawFraction.isInfinite()) {
        0f
    } else {
        rawFraction.toFloat().coerceIn(0f, 1f)
    }
    val pct = (clamped * 100f).roundToInt().coerceIn(0, 100)
    val severity = when {
        pct >= 95 -> "danger"
        pct >= 80 -> "warning"
        else -> "normal"
    }
    val norm = window.windowName.trim().lowercase(Locale.ROOT)
    val (en, zh) = when (norm) {
        "5h", "five_hour", "fivehour", "rolling" -> "5-Hour" to "5 小时"
        "weekly", "week", "7d" -> "Weekly" to "每周"
        "monthly", "month", "30d" -> "Monthly" to "每月"
        else -> window.windowName.ifBlank { "Quota" } to window.windowName.ifBlank { "额度" }
    }
    return AllowanceRingSpec(
        windowName = window.windowName,
        labelEn = en,
        labelZh = zh,
        clampedFraction = clamped,
        percentInt = pct,
        severity = severity,
        resetsAt = window.resetsAt,
    )
}

fun isZeroOrNegativeBalance(creditBalanceCents: Long): Boolean = creditBalanceCents <= 0L

fun formatBillingCents(cents: Long, currency: String = "USD"): String {
    val symbol = when (currency.trim().uppercase(Locale.ROOT)) {
        "CNY", "RMB" -> "¥"
        "EUR" -> "€"
        "GBP" -> "£"
        else -> "$"
    }
    val neg = cents < 0L
    val major = abs(cents / 100L)
    val minor = abs(cents % 100L)
    return "${if (neg) "-" else ""}$symbol$major.${minor.toString().padStart(2, '0')}"
}

fun sanitizeCsvExportFilename(raw: String?): String {
    val cleaned = raw
        ?.trim()
        ?.replace('\\', '/')
        ?.substringAfterLast('/')
        ?.replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
        ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
        .orEmpty()
    val rawStem = if (cleaned.lowercase(Locale.ROOT).endsWith(".csv")) {
        cleaned.dropLast(4)
    } else {
        cleaned
    }
    val stem = rawStem
        .replace(Regex("\\.{2,}"), "_")
        .take(92)
        .replace(Regex("\\.{2,}"), "_")
        .trim('.', '_')
        .ifBlank { "fabushi-usage" }
    return "$stem.csv"
}

/**
 * Mirrors Rust `billing.rs:216-221` fail-closed rule: negative amounts or thresholds are always
 * rejected, and enabling auto-recharge requires a strictly positive top-up amount (`amountCents > 0L`).
 */
fun validateAutoRechargeSave(enabled: Boolean, thresholdCents: Long, amountCents: Long): Result<Unit> {
    if (thresholdCents < 0L) {
        return Result.failure(IllegalArgumentException("Threshold cannot be negative"))
    }
    if (amountCents < 0L) {
        return Result.failure(IllegalArgumentException("Auto-recharge amount cannot be negative"))
    }
    if (enabled && amountCents <= 0L) {
        return Result.failure(IllegalArgumentException("Auto-recharge amount must be greater than zero"))
    }
    return Result.success(Unit)
}

fun formatCentsToDollarInput(cents: Long): String {
    val safe = cents.coerceAtLeast(0L)
    val major = safe / 100L
    val minor = safe % 100L
    return if (minor == 0L) major.toString() else "$major.${minor.toString().padStart(2, '0')}"
}

fun parseDollarInputToCents(raw: String): Long? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val parts = clean.split('.')
    if (parts.size > 2) return null
    val wholeStr = parts[0].ifEmpty { "0" }
    val fracStr = parts.getOrNull(1).orEmpty()
    if (!wholeStr.all(Char::isDigit) || !fracStr.all(Char::isDigit) || fracStr.length > 2) return null
    val whole = wholeStr.toLongOrNull() ?: return null
    val fracCents = when (fracStr.length) {
        0 -> 0L
        1 -> (fracStr[0] - '0') * 10L
        else -> fracStr.toLong()
    }
    if (whole > (Long.MAX_VALUE - fracCents) / 100L) return null
    return whole * 100L + fracCents
}

private fun filterDecimalDollarInput(raw: String): String {
    val sb = StringBuilder(raw.length)
    var seenDot = false
    var fracDigits = 0
    for (ch in raw) {
        when {
            ch.isDigit() -> if (!seenDot) sb.append(ch) else if (fracDigits < 2) {
                sb.append(ch)
                fracDigits++
            }
            ch == '.' && !seenDot -> {
                sb.append(ch)
                seenDot = true
            }
        }
    }
    return sb.toString()
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext?.findHostActivity()
    else -> null
}

fun writeExportedCsvToCache(cacheDir: File, filename: String?, csvContent: String): Result<File> = runCatching {
    val safeName = sanitizeCsvExportFilename(filename)
    val exportDir = File(cacheDir, "exports").apply { mkdirs() }
    val outFile = File(exportDir, safeName)
    val canonicalParent = exportDir.canonicalFile
    val canonicalTarget = outFile.canonicalFile
    require(canonicalTarget.parentFile == canonicalParent) { "Refused path traversal outside exports cache" }
    outFile.writeText(csvContent, Charsets.UTF_8)
    outFile
}

private enum class BillingHubTab(val labelZh: String, val labelEn: String) {
    PLANS("套餐与额度", "Plans & Usage"),
    BUDGETS("月度预算", "Budgets"),
    API_KEYS("API Keys", "API Keys"),
    BYOK_EXPORT("BYOK 与导出", "BYOK & CSV"),
}

private val DEFAULT_API_KEY_SCOPES = listOf(
    "chat:write",
    "models:read",
    "billing:read",
    "bots:manage",
    "community:write",
)

// ============================================================================
// V51 Paid Subscriptions & Multi-Rail Billing Hub UI (`F28`, `R16`, `E19`)
// ============================================================================

@Composable
fun BillingSubscriptionHubScreen(
    state: TelegramUiState,
    palette: TelegramPalette,
    isZh: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onCheckoutSubscription: (planId: String, rail: String, seats: Int) -> Unit,
    onCheckoutCredits: (amountCents: Long, rail: String) -> Unit,
    onVerifyGooglePlayIap: suspend (productId: String, purchaseToken: String, orderId: String?) -> Result<JSONObject>,
    onPayWithCredit: (planId: String, seats: Int) -> Unit,
    onCancelSubscription: (reason: String?, immediate: Boolean) -> Unit,
    onUpdateExtraUsage: (enabled: Boolean, monthlyCapCents: Long?) -> Unit,
    onUpdateAutoRecharge: (enabled: Boolean, thresholdCents: Long?, amountCents: Long?) -> Unit,
    onRedeemCode: (String) -> Unit,
    onUpsertBudget: (name: String, monthlyLimitCents: Long, policyId: String?, alertThresholdPct: Int) -> Unit,
    onDeleteBudget: (String) -> Unit,
    onCreateApiKey: (name: String, scopes: List<String>, expiresInDays: Int?) -> Unit,
    onRevokeApiKey: (String) -> Unit,
    onUpsertByok: (slug: String, protocol: String, baseUrl: String, apiKey: String?, displayName: String?, models: List<String>) -> Unit,
    onDeleteByok: (String) -> Unit,
    onExportCsv: (Int) -> Unit,
    onClearLastCreatedApiKeySecret: () -> Unit,
    onClearLastCheckoutUrl: () -> Unit,
    onClearLastExportedCsv: () -> Unit,
    onOpenInChatBrowser: (String) -> Unit,
    onOpenUsageAnalytics: () -> Unit = {},
    onShowToast: (String) -> Unit = {},
    onOpenBillingPortal: () -> Unit = {},
    onRefreshGoUsage: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val bs = state.billingState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reducedMotion = state.themeSettings.chatDetails.reducedMotion

    var activeTab by remember { mutableStateOf(BillingHubTab.PLANS) }
    var selectedRail by remember { mutableStateOf("google_play") }
    var teamSeats by remember { mutableIntStateOf(bs.seats.coerceAtLeast(2)) }
    var selectedCreditsCents by remember { mutableStateOf(500L) }
    var showRedeemDialog by remember { mutableStateOf(false) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var editingBudget by remember { mutableStateOf<BillingBudgetItem?>(null) }
    var showCreateApiKeyDialog by remember { mutableStateOf(false) }
    var showByokDialog by remember { mutableStateOf(false) }
    var extraCapDraft by remember(bs.extraUsageMonthlyCapCents) {
        mutableStateOf(formatCentsToDollarInput(bs.extraUsageMonthlyCapCents ?: 2000L))
    }
    var autoThresholdDraft by remember(bs.autoRechargeThresholdCents) {
        mutableStateOf(formatCentsToDollarInput(bs.autoRechargeThresholdCents))
    }
    var autoAmountDraft by remember(bs.autoRechargeAmountCents) {
        mutableStateOf(formatCentsToDollarInput(bs.autoRechargeAmountCents.takeIf { it > 0L } ?: 1000L))
    }
    var autoValidationError by remember { mutableStateOf<String?>(null) }

    // Google Play Billing 9.1.0 adapter wired directly to `billing.verifyIap` strictly before acknowledge/consume
    val hostActivity = remember(context) { context.findHostActivity() }
    val latestIsZh by rememberUpdatedState(isZh)
    val latestVerifyIap by rememberUpdatedState(onVerifyGooglePlayIap)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestOnShowToast by rememberUpdatedState(onShowToast)

    val playBilling = remember(hostActivity) {
        hostActivity?.let { act ->
            FabushiPayBilling(
                activity = act,
                verifyGooglePlayIap = { pid, tok, oid -> latestVerifyIap(pid, tok, oid) },
                onOutcome = { res ->
                    res.onSuccess {
                        latestOnShowToast(
                            if (latestIsZh) "Google Play 验单成功并已激活" else "Google Play purchase verified & activated",
                        )
                        latestOnRefresh()
                    }.onFailure { err ->
                        latestOnShowToast(
                            if (latestIsZh) "Google Play 验单失败（未确认扣款）：${err.message}"
                            else "Google Play verification failed: ${err.message}",
                        )
                    }
                },
                onPendingPurchase = { sku ->
                    latestOnShowToast(
                        if (latestIsZh) "Google Play 订单待处理 ($sku)，支付完成后将自动验证"
                        else "Google Play purchase pending ($sku); will verify upon completion",
                    )
                },
            )
        }
    }
    LaunchedEffect(playBilling) {
        playBilling?.let { billing ->
            runCatching { billing.queryAndVerifyPendingPurchases() }
        }
    }
    DisposableEffect(playBilling) {
        onDispose { playBilling?.close() }
    }

    // Launch Billing Portal URL safely via Custom Tabs or InChatBrowserSheet (`R12`)
    LaunchedEffect(bs.billingPortalUrl) {
        val url = bs.billingPortalUrl?.trim()
        if (!url.isNullOrBlank()) {
            if (isSafeInChatBrowserUrl(url)) {
                val openedCustomTab = runCatching {
                    CustomTabsIntent.Builder()
                        .setShowTitle(true)
                        .build()
                        .launchUrl(context, Uri.parse(url))
                }.isSuccess
                if (!openedCustomTab) {
                    onOpenInChatBrowser(url)
                }
            } else {
                onShowToast(if (isZh) "已拦截不安全的账单门户链接" else "Blocked unsafe billing portal URL")
            }
        }
    }

    // Launch external checkout URLs via Custom Tabs (http(s)-only) or fallback InChatBrowserSheet
    LaunchedEffect(bs.lastCheckoutUrl) {
        val url = bs.lastCheckoutUrl?.trim()
        if (!url.isNullOrBlank()) {
            onClearLastCheckoutUrl()
            if (isSafeInChatBrowserUrl(url)) {
                val openedCustomTab = runCatching {
                    CustomTabsIntent.Builder()
                        .setShowTitle(true)
                        .build()
                        .launchUrl(context, Uri.parse(url))
                }.isSuccess
                if (!openedCustomTab) {
                    onOpenInChatBrowser(url)
                }
            } else {
                onShowToast(if (isZh) "已拦截不安全的支付跳转链接" else "Blocked unsafe checkout URL")
            }
        }
    }

    // Share exported CSV via FileProvider (`${packageName}.media` covering `cacheDir`)
    LaunchedEffect(bs.lastExportedCsv) {
        val csv = bs.lastExportedCsv
        if (csv != null) {
            val filename = bs.lastExportedCsvFilename
            onClearLastExportedCsv()
            val fileRes = withContext(Dispatchers.IO) {
                writeExportedCsvToCache(context.cacheDir, filename, csv)
            }
            fileRes.onSuccess { file ->
                runCatching {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.media", file)
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, file.name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(
                        Intent.createChooser(
                            sendIntent,
                            if (isZh) "导出用量 CSV" else "Share Usage CSV",
                        ),
                    )
                }.onFailure { err ->
                    onShowToast(if (isZh) "CSV 已保存至缓存：${file.name} (${err.message})" else "Saved CSV: ${file.name}")
                }
            }.onFailure { err ->
                onShowToast(if (isZh) "写入 CSV 失败：${err.message}" else "CSV export failed: ${err.message}")
            }
        }
    }

    val launchPlayPurchase: (String, Long?) -> Unit = { planOrCredits, amountCents ->
        val billing = playBilling
        val spec = if (planOrCredits == "credits") {
            FabushiPlayProducts.resolveCreditPack(amountCents ?: 500L)
        } else {
            FabushiPlayProducts.resolveSubscriptionForPlan(planOrCredits)
        }
        if (billing == null || spec == null) {
            onShowToast(
                if (isZh) "当前环境不支持 Google Play 结算，请改用 Stripe / 支付宝 / 微信"
                else "Google Play Billing unavailable here; choose Stripe, Alipay, or WeChat Pay",
            )
        } else {
            scope.launch {
                runCatching {
                    billing.launchProductPurchase(spec, state.activeAccountId)
                }.onFailure { err ->
                    onShowToast(
                        if (isZh) "无法启动 Google Play 支付：${err.message}"
                        else "Unable to launch Google Play Billing: ${err.message}",
                    )
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.sheetBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("billing-subscription-hub-screen"),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                TelegramIcon(TelegramGlyph.BACK, tint = palette.primaryText, size = 20.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isZh) "订阅套餐与多通道计费" else "Subscriptions & Billing",
                    color = palette.primaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (bs.lastSyncedAtMs > 0L) {
                        "${bs.activePlanId.uppercase(Locale.ROOT)} · ${bs.subscriptionStatus}"
                    } else {
                        if (isZh) "等待从服务器同步真实计费状态" else "Awaiting live billing sync"
                    },
                    color = palette.groupedSecondaryText,
                    fontSize = 11.sp,
                )
            }
            IconButton(onClick = onRefresh) {
                TelegramIcon(TelegramGlyph.RETRY_REFRESH, tint = palette.primaryAccent, size = 20.dp)
            }
        }

        // Section Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BillingHubTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) palette.primaryAccent else palette.groupedRowBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { activeTab = tab }
                        .testTag("billing-tab-${tab.name.lowercase(Locale.ROOT)}"),
                ) {
                    Text(
                        text = if (isZh) tab.labelZh else tab.labelEn,
                        color = if (selected) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        if (bs.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
        }
        HorizontalDivider(color = palette.groupedBorder, thickness = 0.6.dp)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!bs.error.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.destructiveRed.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = bs.error,
                                color = palette.destructiveRed,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onRefresh) {
                                Text(if (isZh) "重试" else "Retry", color = palette.destructiveRed)
                            }
                        }
                    }
                }
            }

            when (activeTab) {
                BillingHubTab.PLANS -> {
                    // 1. Honest Active Plan & Balance Summary Card
                    item {
                        val zeroOrNeg = isZeroOrNegativeBalance(bs.creditBalanceCents)
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.7.dp, palette.groupedBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text(
                                            text = if (isZh) "当前方案" else "Current Plan",
                                            color = palette.groupedSecondaryText,
                                            fontSize = 11.sp,
                                        )
                                        Text(
                                            text = bs.plans.firstOrNull { it.id == bs.activePlanId }?.name
                                                ?: bs.activePlanId.uppercase(Locale.ROOT),
                                            color = palette.primaryText,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = if (isZh) "可用积分余额" else "Credit Balance",
                                            color = palette.groupedSecondaryText,
                                            fontSize = 11.sp,
                                        )
                                        Text(
                                            text = formatBillingCents(bs.creditBalanceCents, bs.currency),
                                            color = if (zeroOrNeg) palette.warningTextColor else palette.statusGreenText,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }

                                // Zero / Negative Balance Indicator (`E19`)
                                if (zeroOrNeg) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.warningSoftBg,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("billing-zero-balance-banner"),
                                    ) {
                                        Text(
                                            text = if (bs.extraUsageEnabled) {
                                                if (isZh) "积分余额为 ${formatBillingCents(bs.creditBalanceCents, bs.currency)} · 已开启超额用量，超出套餐额度后需先充值。"
                                                else "Balance is ${formatBillingCents(bs.creditBalanceCents, bs.currency)} · Extra usage enabled, top up credits to avoid overflow interruption."
                                            } else {
                                                if (isZh) "积分余额不足 (${formatBillingCents(bs.creditBalanceCents, bs.currency)}) · 超出套餐额度时请求将被拦截。"
                                                else "Zero/negative credit balance (${formatBillingCents(bs.creditBalanceCents, bs.currency)}) · Requests stop once included allowance is exhausted."
                                            },
                                            color = palette.warningTextColor,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(10.dp),
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { showRedeemDialog = true },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(if (isZh) "兑换码" else "Redeem", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onOpenBillingPortal,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("billing-portal-button"),
                                    ) {
                                        Text(if (isZh) "账单门户" else "Portal", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onOpenUsageAnalytics,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(if (isZh) "用量" else "Usage", fontSize = 12.sp)
                                    }
                                }
                                if (bs.activePlanId != "free" && bs.subscriptionStatus.equals("active", ignoreCase = true)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = { showCancelDialog = true }) {
                                            Text(if (isZh) "取消订阅" else "Cancel Subscription", color = palette.destructiveRed, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2. Live Go Usage & Quotas + 5h / Weekly / Monthly Allowance Rings (`R12`)
                    item {
                        val effectiveWindows = bs.goUsageWindows.ifEmpty { bs.allowanceWindows }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.7.dp, palette.groupedBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("billing-live-go-usage-card"),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isZh) "实时 Go 额度与配额" else "Live Go Usage & Quotas",
                                            color = palette.primaryText,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (!bs.goUsageSummary.isNullOrBlank()) {
                                            Text(
                                                text = bs.goUsageSummary,
                                                color = palette.groupedSecondaryText,
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = onRefreshGoUsage,
                                        modifier = Modifier.testTag("billing-refresh-go-usage"),
                                    ) {
                                        Text(
                                            text = if (bs.goUsageLoading) (if (isZh) "刷新中…" else "Syncing…") else (if (isZh) "刷新配额" else "Refresh"),
                                            color = palette.primaryAccent,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                                if (bs.goUsageLoading) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.primaryAccent)
                                }
                                if (!bs.goUsageError.isNullOrBlank()) {
                                    Text(
                                        text = bs.goUsageError,
                                        color = palette.warningTextColor,
                                        fontSize = 11.sp,
                                    )
                                }
                                if (effectiveWindows.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                    ) {
                                        effectiveWindows.take(3).forEach { w ->
                                            val spec = resolveAllowanceRingSpec(w)
                                            GoAllowanceRingTile(
                                                spec = spec,
                                                palette = palette,
                                                isZh = isZh,
                                                reducedMotion = reducedMotion,
                                            )
                                        }
                                    }
                                } else if (!bs.goUsageLoading) {
                                    Text(
                                        text = if (isZh) "点击“刷新配额”查询服务端实时 5h / 周 / 月 Go 推理额度。" else "Tap Refresh to query live 5h / Weekly / Monthly Go inference quotas.",
                                        color = palette.groupedSecondaryText,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }

                    // 3. Payment Rail Selector
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isZh) "支付通道" else "Payment Rail",
                                color = palette.groupedSecondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    "google_play" to (if (isZh) "Google Play IAP" else "Google Play"),
                                    "stripe" to "Stripe",
                                    "alipay" to (if (isZh) "支付宝" else "Alipay"),
                                    "wechat" to (if (isZh) "微信支付" else "WeChat Pay"),
                                    "credit" to (if (isZh) "余额支付" else "Credits"),
                                ).forEach { (rail, label) ->
                                    val active = selectedRail == rail
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (active) palette.primaryAccent else palette.groupedRowBg,
                                        border = BorderStroke(0.6.dp, if (active) palette.primaryAccent else palette.groupedBorder),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { selectedRail = rail },
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (active) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Server-Hydrated 5 Plans (Zero fabricated plans when offline!)
                    if (bs.plans.isEmpty() && !bs.loading) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.groupedRowBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = if (isZh) "尚未同步到服务端套餐目录" else "No billing plans loaded from server",
                                        color = palette.primaryText,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                    )
                                    Text(
                                        text = if (isZh) "点击重试从 /api/v1/billing/plans 拉取真实套餐价格与权益。" else "Tap Retry to load live plans from /api/v1/billing/plans.",
                                        color = palette.groupedSecondaryText,
                                        fontSize = 12.sp,
                                    )
                                    OutlinedButton(onClick = onRefresh) {
                                        Text(if (isZh) "重新加载套餐" else "Reload Plans")
                                    }
                                }
                            }
                        }
                    } else {
                        items(bs.plans, key = { "plan-${it.id}" }) { plan ->
                            val isCurrent = bs.activePlanId.equals(plan.id, ignoreCase = true)
                            val isTeam = plan.id.equals("go_team", ignoreCase = true) || plan.id.equals("go_teams", ignoreCase = true)
                            val isCredits = plan.id.equals("credits", ignoreCase = true)
                            val isFree = plan.id.equals("free", ignoreCase = true)

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(
                                    width = if (isCurrent) 1.4.dp else 0.6.dp,
                                    color = if (isCurrent) palette.primaryAccent else palette.groupedBorder,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(text = plan.name, color = palette.primaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                            if (!plan.badge.isNullOrBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = palette.primaryAccent.copy(alpha = 0.16f),
                                                ) {
                                                    Text(
                                                        text = plan.badge,
                                                        color = palette.primaryAccent,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = if (isCredits) {
                                                if (isZh) "按量充值" else "Top-up"
                                            } else if (plan.priceMonthlyCents == 0L) {
                                                if (isZh) "免费" else "Free"
                                            } else {
                                                "${formatBillingCents(plan.priceMonthlyCents, plan.currency)}/${if (isZh) "月" else "mo"}"
                                            },
                                            color = palette.primaryAccent,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }

                                    if (plan.description.isNotBlank()) {
                                        Text(text = plan.description, color = palette.groupedSecondaryText, fontSize = 12.sp)
                                    }

                                    if (plan.features.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            plan.features.forEach { feat ->
                                                Text(text = "• $feat", color = palette.primaryText, fontSize = 12.sp)
                                            }
                                        }
                                    }

                                    if (isTeam) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                text = if (isZh) "团队席位数 (至少 2 席):" else "Team Seats (min 2):",
                                                color = palette.groupedSecondaryText,
                                                fontSize = 12.sp,
                                            )
                                            OutlinedButton(
                                                onClick = { if (teamSeats > 2) teamSeats-- },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            ) { Text("-") }
                                            Text(text = "$teamSeats", color = palette.primaryText, fontWeight = FontWeight.Bold)
                                            OutlinedButton(
                                                onClick = { teamSeats = (teamSeats + 1).coerceAtMost(200) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            ) { Text("+") }
                                        }
                                    }

                                    if (isCredits) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(500L, 2000L, 5000L).forEach { amt ->
                                                val sel = selectedCreditsCents == amt
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (sel) palette.primaryAccent else palette.inputBg,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .clickable { selectedCreditsCents = amt },
                                                ) {
                                                    Text(
                                                        text = formatBillingCents(amt, plan.currency),
                                                        color = if (sel) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (!isFree) {
                                        Button(
                                            onClick = {
                                                when {
                                                    isCredits && selectedRail == "google_play" -> launchPlayPurchase("credits", selectedCreditsCents)
                                                    isCredits -> onCheckoutCredits(selectedCreditsCents, if (selectedRail == "credit") "stripe" else selectedRail)
                                                    selectedRail == "google_play" -> launchPlayPurchase(plan.id, null)
                                                    selectedRail == "credit" -> onPayWithCredit(plan.id, if (isTeam) teamSeats else 1)
                                                    else -> onCheckoutSubscription(plan.id, selectedRail, if (isTeam) teamSeats else 1)
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.primaryAccent,
                                                contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = when {
                                                    isCredits -> if (isZh) "立即充值 ${formatBillingCents(selectedCreditsCents, plan.currency)}" else "Buy ${formatBillingCents(selectedCreditsCents, plan.currency)} Credits"
                                                    isCurrent -> if (isZh) "当前方案 · 续费/调整" else "Current Plan · Renew / Update"
                                                    else -> if (isZh) "订阅 ${plan.name}" else "Choose ${plan.name}"
                                                },
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5. Extra Usage & Auto-Recharge Preferences
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = if (isZh) "超额用量与自动充值" else "Extra Usage & Auto-Recharge",
                                    color = palette.primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(if (isZh) "允许超出额度后扣除余额" else "Allow Extra Usage Overflow", color = palette.primaryText, fontSize = 13.sp)
                                        Text(
                                            text = if (isZh) "设置每月上限（美元）" else "Optional monthly cap (USD)",
                                            color = palette.groupedSecondaryText,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    Switch(
                                        checked = bs.extraUsageEnabled,
                                        onCheckedChange = { enabled ->
                                            val capCents = parseDollarInputToCents(extraCapDraft) ?: 2000L
                                            onUpdateExtraUsage(enabled, capCents)
                                        },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = extraCapDraft,
                                        onValueChange = { extraCapDraft = filterDecimalDollarInput(it) },
                                        label = { Text(if (isZh) "超额月上限 ($)" else "Monthly Cap ($)") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            val capCents = parseDollarInputToCents(extraCapDraft) ?: 0L
                                            onUpdateExtraUsage(bs.extraUsageEnabled, capCents)
                                        },
                                    ) {
                                        Text(if (isZh) "保存上限" else "Save")
                                    }
                                }

                                HorizontalDivider(color = palette.groupedBorder, thickness = 0.5.dp)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(if (isZh) "低余额自动充值" else "Auto-Recharge", color = palette.primaryText, fontSize = 13.sp)
                                        Text(
                                            text = if (isZh) "充值金额必须大于 0" else "Top-up amount must be > 0",
                                            color = palette.groupedSecondaryText,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    Switch(
                                        checked = bs.autoRechargeEnabled,
                                        onCheckedChange = { enabled ->
                                            val threshCents = parseDollarInputToCents(autoThresholdDraft) ?: 500L
                                            val amtCents = parseDollarInputToCents(autoAmountDraft) ?: 0L
                                            val safeAmt = if (enabled && amtCents <= 0L) 500L else amtCents
                                            val check = validateAutoRechargeSave(enabled, threshCents, safeAmt)
                                            check.onSuccess {
                                                autoValidationError = null
                                                if (enabled && amtCents <= 0L) autoAmountDraft = "5"
                                                onUpdateAutoRecharge(enabled, threshCents, safeAmt)
                                            }.onFailure { err ->
                                                autoValidationError = err.message
                                            }
                                        },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedTextField(
                                        value = autoThresholdDraft,
                                        onValueChange = { autoThresholdDraft = filterDecimalDollarInput(it) },
                                        label = { Text(if (isZh) "触发阈值 ($)" else "Trigger ($)") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = autoAmountDraft,
                                        onValueChange = { autoAmountDraft = filterDecimalDollarInput(it) },
                                        label = { Text(if (isZh) "单次充值 ($)" else "Top-Up ($)") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (autoValidationError != null) {
                                    Text(text = autoValidationError!!, color = palette.destructiveRed, fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val threshCents = parseDollarInputToCents(autoThresholdDraft) ?: 0L
                                        val amtCents = parseDollarInputToCents(autoAmountDraft) ?: 0L
                                        val check = validateAutoRechargeSave(bs.autoRechargeEnabled, threshCents, amtCents)
                                        check.onSuccess {
                                            autoValidationError = null
                                            onUpdateAutoRecharge(bs.autoRechargeEnabled, threshCents, amtCents)
                                        }.onFailure { err ->
                                            autoValidationError = err.message
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (isZh) "保存自动充值设置" else "Save Auto-Recharge")
                                }
                            }
                        }
                    }
                }

                BillingHubTab.BUDGETS -> {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "工作区月度预算 (${bs.budgets.size})" else "Workspace Monthly Budgets (${bs.budgets.size})",
                                color = palette.primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Button(
                                onClick = {
                                    editingBudget = null
                                    showBudgetDialog = true
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                            ) {
                                Text(if (isZh) "+ 新建预算" else "+ New Budget", fontSize = 12.sp)
                            }
                        }
                    }
                    if (bs.budgets.isEmpty()) {
                        item {
                            Text(
                                text = if (isZh) "尚未配置月度预算上限" else "No workspace budgets configured",
                                color = palette.groupedSecondaryText,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        items(bs.budgets, key = { "bud-${it.id}" }) { budget ->
                            val frac = if (budget.monthlyLimitCents <= 0L) 0f
                            else (budget.spentCents.toFloat() / budget.monthlyLimitCents.toFloat()).coerceIn(0f, 1f)
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(0.6.dp, palette.groupedBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(text = budget.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        Text(
                                            text = "${formatBillingCents(budget.spentCents, bs.currency)} / ${formatBillingCents(budget.monthlyLimitCents, bs.currency)}",
                                            color = palette.primaryAccent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = if (frac >= budget.alertThresholdPct / 100f) palette.warningColor else palette.primaryAccent,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            onClick = {
                                                editingBudget = budget
                                                showBudgetDialog = true
                                            },
                                        ) { Text(if (isZh) "编辑" else "Edit") }
                                        TextButton(onClick = { onDeleteBudget(budget.id) }) {
                                            Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                BillingHubTab.API_KEYS -> {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "受限 API Keys (fb_sk_*)" else "Scoped API Keys (fb_sk_*)",
                                color = palette.primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Button(
                                onClick = { showCreateApiKeyDialog = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                            ) {
                                Text(if (isZh) "+ 创建 Key" else "+ Create Key", fontSize = 12.sp)
                            }
                        }
                    }
                    if (bs.apiKeys.isEmpty()) {
                        item {
                            Text(
                                text = if (isZh) "暂无已创建的 API Key" else "No scoped API keys yet",
                                color = palette.groupedSecondaryText,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        items(bs.apiKeys, key = { "key-${it.id}" }) { key ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.groupedRowBg,
                                border = BorderStroke(0.6.dp, palette.groupedBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(text = key.name, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        Text(
                                            text = "${key.prefix}••••••",
                                            color = palette.primaryAccent,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                        if (key.scopes.isNotEmpty()) {
                                            Text(
                                                text = key.scopes.joinToString(" · "),
                                                color = palette.groupedSecondaryText,
                                                fontSize = 11.sp,
                                                maxLines = 2,
                                            )
                                        }
                                    }
                                    TextButton(onClick = { onRevokeApiKey(key.id) }) {
                                        Text(if (isZh) "吊销" else "Revoke", color = palette.destructiveRed, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                BillingHubTab.BYOK_EXPORT -> {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "共享 BYOK 供应商 (${bs.byokProviders.size})" else "Shared BYOK Providers (${bs.byokProviders.size})",
                                color = palette.primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Button(
                                onClick = { showByokDialog = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                                ),
                            ) {
                                Text(if (isZh) "+ 添加 BYOK" else "+ Add BYOK", fontSize = 12.sp)
                            }
                        }
                    }
                    items(bs.byokProviders, key = { "byok-${it.slug}" }) { prov ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(text = prov.displayName, color = palette.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(text = "${prov.slug} · ${prov.protocol}", color = palette.primaryAccent, fontSize = 11.sp)
                                    if (prov.baseUrl.isNotBlank()) {
                                        Text(text = prov.baseUrl, color = palette.groupedSecondaryText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                TextButton(onClick = { onDeleteByok(prov.slug) }) {
                                    Text(if (isZh) "删除" else "Delete", color = palette.destructiveRed, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // CSV Usage Export Card
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.groupedRowBg,
                            border = BorderStroke(0.6.dp, palette.groupedBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = if (isZh) "用量账单 CSV 导出" else "CSV Usage Export",
                                    color = palette.primaryText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (isZh) "导出最近 7 / 30 / 90 天用量账单并通过系统分享面板发送或保存。" else "Export metered usage CSV for 7, 30, or 90 days via Android Share Sheet.",
                                    color = palette.groupedSecondaryText,
                                    fontSize = 12.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(7, 30, 90).forEach { days ->
                                        OutlinedButton(
                                            onClick = { onExportCsv(days) },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("${days}D CSV", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // One-Time API Key Secret Modal (`fb_sk_*`, cleared immediately on dismiss!)
    bs.lastCreatedApiKeySecret?.takeIf { it.isNotBlank() }?.let { secret ->
        AlertDialog(
            onDismissRequest = onClearLastCreatedApiKeySecret,
            containerColor = palette.modalBg,
            titleContentColor = palette.primaryText,
            textContentColor = palette.primaryText,
            title = { Text(if (isZh) "仅此一次显示 API Key" else "Save Your New API Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isZh) "请立即复制保存，关闭弹窗后将无法再次查看完整密钥。" else "Copy and store this secret now. You will not be able to view it again.",
                        color = palette.warningTextColor,
                        fontSize = 12.sp,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.codeBackground,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = secret,
                            color = palette.codeForeground,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("api_key", secret))
                        }
                        onShowToast(if (isZh) "已复制 API Key" else "API Key copied")
                        onClearLastCreatedApiKeySecret()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryAccent,
                        contentColor = wcagOnAccentTextColor(palette.primaryAccent),
                    ),
                ) {
                    Text(if (isZh) "复制并关闭" else "Copy & Close")
                }
            },
            dismissButton = {
                TextButton(onClick = onClearLastCreatedApiKeySecret) {
                    Text(if (isZh) "关闭" else "Dismiss")
                }
            },
        )
    }

    // Redeem Code Dialog
    if (showRedeemDialog) {
        var codeDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRedeemDialog = false },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "使用兑换码" else "Redeem Code", color = palette.primaryText) },
            text = {
                OutlinedTextField(
                    value = codeDraft,
                    onValueChange = { codeDraft = it },
                    label = { Text(if (isZh) "输入兑换码" else "Enter code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = codeDraft.isNotBlank(),
                    onClick = {
                        onRedeemCode(codeDraft.trim())
                        showRedeemDialog = false
                    },
                ) { Text(if (isZh) "激活" else "Redeem") }
            },
            dismissButton = {
                TextButton(onClick = { showRedeemDialog = false }) { Text(if (isZh) "取消" else "Cancel") }
            },
        )
    }

    // Cancel Subscription Confirmation Dialog
    if (showCancelDialog) {
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "确认取消订阅？" else "Cancel Subscription?", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isZh) "取消后将在当前计费周期结束时降级为 Free 方案。" else "Your subscription will remain active until the end of the current billing period.",
                        color = palette.secondaryText,
                        fontSize = 13.sp,
                    )
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text(if (isZh) "取消原因（可选）" else "Reason (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCancelSubscription(reason.trim().ifBlank { null }, false)
                        showCancelDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.destructiveRed, contentColor = Color.White),
                ) { Text(if (isZh) "确认取消" else "Cancel Plan") }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) { Text(if (isZh) "保留订阅" else "Keep Plan") }
            },
        )
    }

    // Budget Upsert Dialog
    if (showBudgetDialog) {
        var name by remember(editingBudget) { mutableStateOf(editingBudget?.name ?: "") }
        var limitDollars by remember(editingBudget) {
            mutableStateOf(formatCentsToDollarInput(editingBudget?.monthlyLimitCents ?: 5000L))
        }
        var alertPct by remember(editingBudget) { mutableStateOf((editingBudget?.alertThresholdPct ?: 80).toString()) }
        AlertDialog(
            onDismissRequest = { showBudgetDialog = false },
            containerColor = palette.modalBg,
            title = { Text(if (editingBudget == null) (if (isZh) "新建月度预算" else "New Budget") else (if (isZh) "编辑预算" else "Edit Budget"), color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(if (isZh) "名称" else "Name") }, singleLine = true)
                    OutlinedTextField(value = limitDollars, onValueChange = { limitDollars = filterDecimalDollarInput(it) }, label = { Text(if (isZh) "月度限额 ($)" else "Monthly Limit ($)") }, singleLine = true)
                    OutlinedTextField(value = alertPct, onValueChange = { alertPct = it.filter(Char::isDigit) }, label = { Text(if (isZh) "预警比例 (%)" else "Alert Threshold (%)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && (parseDollarInputToCents(limitDollars) ?: 0L) > 0L,
                    onClick = {
                        val cents = (parseDollarInputToCents(limitDollars) ?: 1000L).coerceAtLeast(100L)
                        val pct = (alertPct.toIntOrNull() ?: 80).coerceIn(10, 100)
                        onUpsertBudget(name.trim(), cents, editingBudget?.id, pct)
                        showBudgetDialog = false
                    },
                ) { Text(if (isZh) "保存" else "Save") }
            },
            dismissButton = { TextButton(onClick = { showBudgetDialog = false }) { Text(if (isZh) "取消" else "Cancel") } },
        )
    }

    // Create Scoped API Key Dialog
    if (showCreateApiKeyDialog) {
        var keyName by remember { mutableStateOf("") }
        val chosenScopes = remember { mutableStateListOf("chat:write", "models:read") }
        AlertDialog(
            onDismissRequest = { showCreateApiKeyDialog = false },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "创建受限 API Key" else "Create Scoped API Key", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = keyName, onValueChange = { keyName = it }, label = { Text(if (isZh) "密钥名称" else "Key Name") }, singleLine = true)
                    Text(if (isZh) "权限作用域:" else "Scopes:", color = palette.secondaryText, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DEFAULT_API_KEY_SCOPES.forEach { sc ->
                            val sel = sc in chosenScopes
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) palette.primaryAccent else palette.inputBg,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { if (sel) chosenScopes.remove(sc) else chosenScopes.add(sc) },
                            ) {
                                Text(
                                    text = sc,
                                    color = if (sel) wcagOnAccentTextColor(palette.primaryAccent) else palette.primaryText,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = keyName.isNotBlank() && chosenScopes.isNotEmpty(),
                    onClick = {
                        onCreateApiKey(keyName.trim(), chosenScopes.toList(), 90)
                        showCreateApiKeyDialog = false
                    },
                ) { Text(if (isZh) "创建" else "Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateApiKeyDialog = false }) { Text(if (isZh) "取消" else "Cancel") } },
        )
    }

    // Upsert Shared BYOK Provider Dialog (Masked API Key input)
    if (showByokDialog) {
        var slug by remember { mutableStateOf("") }
        var displayName by remember { mutableStateOf("") }
        var protocol by remember { mutableStateOf("openai_compat") }
        var baseUrl by remember { mutableStateOf("https://api.openai.com/v1") }
        var apiKey by remember { mutableStateOf("") }
        var modelsCsv by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showByokDialog = false },
            containerColor = palette.modalBg,
            title = { Text(if (isZh) "添加共享 BYOK 供应商" else "Add Shared BYOK Provider", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = slug, onValueChange = { slug = it }, label = { Text("Slug (e.g. openai-team)") }, singleLine = true)
                    OutlinedTextField(value = displayName, onValueChange = { displayName = it }, label = { Text(if (isZh) "显示名称" else "Display Name") }, singleLine = true)
                    OutlinedTextField(value = protocol, onValueChange = { protocol = it }, label = { Text(if (isZh) "协议" else "Protocol") }, singleLine = true)
                    OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("Base URL") }, singleLine = true)
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    OutlinedTextField(value = modelsCsv, onValueChange = { modelsCsv = it }, label = { Text(if (isZh) "模型列表 (逗号分隔)" else "Models (comma-separated)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = slug.isNotBlank() && isSafeInChatBrowserUrl(baseUrl),
                    onClick = {
                        val models = modelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        onUpsertByok(
                            slug.trim(),
                            protocol.trim().ifBlank { "openai_compat" },
                            baseUrl.trim(),
                            apiKey.trim().ifBlank { null },
                            displayName.trim().ifBlank { null },
                            models,
                        )
                        showByokDialog = false
                    },
                ) { Text(if (isZh) "保存" else "Save") }
            },
            dismissButton = { TextButton(onClick = { showByokDialog = false }) { Text(if (isZh) "取消" else "Cancel") } },
        )
    }
}

@Composable
private fun GoAllowanceRingTile(
    spec: AllowanceRingSpec,
    palette: TelegramPalette,
    isZh: Boolean,
    reducedMotion: Boolean,
) {
    val animatedFraction by animateFloatAsState(
        targetValue = spec.clampedFraction,
        animationSpec = if (reducedMotion) snap(0) else tween(durationMillis = 520),
        label = "goAllowanceRing-${spec.windowName}",
    )
    val arcColor = when (spec.severity) {
        "danger" -> palette.destructiveRed
        "warning" -> palette.warningColor
        else -> palette.primaryAccent
    }
    val trackColor = palette.groupedBorder

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.testTag("billing-ring-${spec.windowName}"),
    ) {
        Box(modifier = Modifier.size(72.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 7.dp.toPx()
                val pad = strokeWidth / 2f
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedFraction,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
            }
            Text(
                text = "${spec.percentInt}%",
                color = palette.primaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = if (isZh) spec.labelZh else spec.labelEn,
            color = palette.primaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (spec.resetsAt.isNotBlank()) {
            Text(
                text = spec.resetsAt.take(10),
                color = palette.groupedSecondaryText,
                fontSize = 10.sp,
            )
        }
    }
}
