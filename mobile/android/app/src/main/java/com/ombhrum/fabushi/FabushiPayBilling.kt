package com.ombhrum.fabushi

import android.app.Activity
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.ombhrum.fabushi.telegram.optNullableString
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class FabushiPayReceipt(
    val paymentId: String,
    val sku: String,
    val rail: String,
    val amount: Long,
    val currency: String,
    val status: String,
)

internal data class FabushiPlayProductSpec(
    val planOrPackId: String,
    val productId: String,
    val subscription: Boolean,
    val consumable: Boolean,
    val amountCents: Long = 0L,
)

/**
 * Canonical V51 Google Play Billing SKU catalog mapping plans (`go`, `go_plus`, `go_team`)
 * and consumable pay-as-you-go credit packs (`500`, `2000`, `5000` cents) to Play product IDs.
 */
internal object FabushiPlayProducts {
    const val SUB_GO_MONTHLY = "fabushi_go_monthly"
    const val SUB_GO_PLUS_MONTHLY = "fabushi_go_plus_monthly"
    const val SUB_GO_TEAM_MONTHLY = "fabushi_go_team_monthly"

    const val PACK_CREDITS_500 = "fabushi_credits_500"
    const val PACK_CREDITS_2000 = "fabushi_credits_2000"
    const val PACK_CREDITS_5000 = "fabushi_credits_5000"

    val SUBSCRIPTIONS: List<FabushiPlayProductSpec> = listOf(
        FabushiPlayProductSpec("go", SUB_GO_MONTHLY, subscription = true, consumable = false),
        FabushiPlayProductSpec("go_plus", SUB_GO_PLUS_MONTHLY, subscription = true, consumable = false),
        FabushiPlayProductSpec("go_team", SUB_GO_TEAM_MONTHLY, subscription = true, consumable = false),
    )

    val CREDIT_PACKS: List<FabushiPlayProductSpec> = listOf(
        FabushiPlayProductSpec("credits_500", PACK_CREDITS_500, subscription = false, consumable = true, amountCents = 500L),
        FabushiPlayProductSpec("credits_2000", PACK_CREDITS_2000, subscription = false, consumable = true, amountCents = 2000L),
        FabushiPlayProductSpec("credits_5000", PACK_CREDITS_5000, subscription = false, consumable = true, amountCents = 5000L),
    )

    fun resolveSubscriptionForPlan(planId: String): FabushiPlayProductSpec? {
        val norm = planId.trim().lowercase(Locale.ROOT)
        return when (norm) {
            "go" -> SUBSCRIPTIONS[0]
            "go_plus", "goplus" -> SUBSCRIPTIONS[1]
            "go_team", "go_teams", "goteam", "goteams", "team", "teams" -> SUBSCRIPTIONS[2]
            else -> null
        }
    }

    fun resolveCreditPack(amountCents: Long): FabushiPlayProductSpec {
        if (amountCents <= CREDIT_PACKS.first().amountCents) return CREDIT_PACKS.first()
        if (amountCents >= CREDIT_PACKS.last().amountCents) return CREDIT_PACKS.last()
        return CREDIT_PACKS.firstOrNull { it.amountCents == amountCents }
            ?: CREDIT_PACKS.minByOrNull { kotlin.math.abs(it.amountCents.toDouble() - amountCents.toDouble()) }
            ?: CREDIT_PACKS.first()
    }

    fun isConsumableProductId(productId: String): Boolean {
        val norm = productId.trim().lowercase(Locale.ROOT)
        return CREDIT_PACKS.any { it.productId == norm } || norm.startsWith("fabushi_credits_")
    }
}

/**
 * Pure-JVM snapshot of a Google Play `Purchase`, free of Android framework dependencies so the
 * strict verify-before-acknowledge/consume ordering invariant (`R16`, `E19`) is deterministically
 * verifiable in JVM unit and JNI integration tests.
 */
internal data class GooglePlayPurchaseSnapshot(
    val productId: String,
    val purchaseToken: String,
    val orderId: String? = null,
    val isPurchased: Boolean = true,
    val isAcknowledged: Boolean = false,
    val consumable: Boolean = false,
    val obfuscatedAccountId: String? = null,
)

internal data class GooglePlayIapOutcome(
    val productId: String,
    val purchaseToken: String,
    val orderId: String?,
    val verified: Boolean,
    val acknowledgedOrConsumed: Boolean,
    val serverPayload: JSONObject,
)

internal interface GooglePlayPurchaseFinalizer {
    suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit>
    suspend fun consumePurchase(purchaseToken: String): Result<Unit>
}

private val POSITIVE_IAP_STATUSES = setOf(
    "verified",
    "active",
    "completed",
    "ok",
    "succeeded",
    "paid",
)

/**
 * Shared fail-closed server IAP payload verifier (`R16`, `E19`, `AC-13`):
 * Rejects any payload containing an `error` field, any non-true/non-boolean `verified`/`ok`,
 * any status outside [POSITIVE_IAP_STATUSES], and any empty/ambiguous object lacking explicit
 * affirmative proof (`verified == true`, `ok == true`, or positive `status`).
 */
internal fun isIapServerPayloadVerified(payload: JSONObject): Boolean {
    if (payload.has("error") && !payload.isNull("error")) return false

    val hasVerified = payload.has("verified")
    val verifiedTrue = hasVerified && (payload.opt("verified") as? Boolean) == true
    if (hasVerified && !verifiedTrue) return false

    val hasOk = payload.has("ok")
    val okTrue = hasOk && (payload.opt("ok") as? Boolean) == true
    if (hasOk && !okTrue) return false

    val hasNonNullStatus = payload.has("status") && !payload.isNull("status")
    val statusPositive = if (hasNonNullStatus) {
        val st = (payload.opt("status") as? String)?.trim()?.lowercase(Locale.ROOT)
        if (st == null || st !in POSITIVE_IAP_STATUSES) return false
        true
    } else {
        false
    }

    return verifiedTrue || (!hasVerified && okTrue) || (!hasVerified && !hasOk && statusPositive)
}

internal fun iapServerRejectionReason(payload: JSONObject): String {
    val errField = if (payload.has("error") && !payload.isNull("error")) {
        when (val raw = payload.opt("error")) {
            is String -> raw.trim().takeIf { it.isNotEmpty() }
            is JSONObject -> raw.optNullableString("message")
                ?: raw.optNullableString("reason")
                ?: raw.optNullableString("code")
            else -> raw?.toString()?.takeIf { it.isNotBlank() }
        }
    } else {
        null
    }
    return errField
        ?: payload.optNullableString("message")
        ?: payload.optNullableString("reason")
        ?: "Server rejected Google Play purchase receipt"
}

/**
 * Pure-JVM Google Play IAP Verification Coordinator (`R16`, `E19`, `AC-13`):
 * Enforces the fail-closed ordering guarantee:
 * 1. Rejects non-PURCHASED (e.g. PENDING) or blank token/product snapshots with ZERO network or Play calls.
 * 2. Invokes `verifyOnServer(productId, purchaseToken, orderId)` (`POST /api/v1/billing/iap/verify` via Rust) FIRST.
 * 3. Inspects BOTH `Result.isSuccess` AND fail-closed affirmative server proof via [isIapServerPayloadVerified].
 * 4. ONLY AFTER verified server confirmation succeeds does it call `consumePurchase` (consumables) or
 *    `acknowledgePurchase` (non-consumables not yet acknowledged), catching finalizer failures cleanly.
 */
internal class GooglePlayIapVerifierCoordinator(
    private val verifyOnServer: suspend (productId: String, purchaseToken: String, orderId: String?) -> Result<JSONObject>,
    private val finalizer: GooglePlayPurchaseFinalizer,
) {
    suspend fun verifyThenFinalize(purchase: GooglePlayPurchaseSnapshot): Result<GooglePlayIapOutcome> {
        if (!purchase.isPurchased) {
            return Result.failure(IllegalStateException("Google Play purchase is pending or incomplete"))
        }
        val cleanProductId = purchase.productId.trim()
        val cleanToken = purchase.purchaseToken.trim()
        if (cleanProductId.isEmpty() || cleanToken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Missing Google Play productId or purchaseToken"))
        }

        // Step 1: Verify strictly on self-hosted backend BEFORE any acknowledge/consume call.
        val verifyRes = runCatching {
            verifyOnServer(cleanProductId, cleanToken, purchase.orderId?.trim()?.takeIf { it.isNotEmpty() })
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            Result.failure(err)
        }

        if (verifyRes.isFailure) {
            return Result.failure(
                verifyRes.exceptionOrNull()
                    ?: IllegalStateException("Server IAP verification failed"),
            )
        }

        val payload = verifyRes.getOrThrow()
        if (!isIapServerPayloadVerified(payload)) {
            return Result.failure(IllegalStateException(iapServerRejectionReason(payload)))
        }

        // Step 2: ONLY AFTER verified confirmation succeeds, consume or acknowledge on Google Play.
        val finalized = when {
            purchase.consumable -> {
                val consumeRes = runCatching { finalizer.consumePurchase(cleanToken) }
                    .getOrElse { err ->
                        if (err is CancellationException) throw err
                        Result.failure(err)
                    }
                if (consumeRes.isFailure) {
                    return Result.failure(
                        consumeRes.exceptionOrNull()
                            ?: IllegalStateException("Failed to consume verified Google Play purchase"),
                    )
                }
                true
            }
            !purchase.isAcknowledged -> {
                val ackRes = runCatching { finalizer.acknowledgePurchase(cleanToken) }
                    .getOrElse { err ->
                        if (err is CancellationException) throw err
                        Result.failure(err)
                    }
                if (ackRes.isFailure) {
                    return Result.failure(
                        ackRes.exceptionOrNull()
                            ?: IllegalStateException("Failed to acknowledge verified Google Play purchase"),
                    )
                }
                true
            }
            else -> true
        }

        return Result.success(
            GooglePlayIapOutcome(
                productId = cleanProductId,
                purchaseToken = cleanToken,
                orderId = purchase.orderId,
                verified = true,
                acknowledgedOrConsumed = finalized,
                serverPayload = payload,
            ),
        )
    }

    /**
     * Pure-JVM batch recovery helper for interrupted/unacknowledged subscriptions and unconsumed
     * credit packs returned by Play `queryPurchasesAsync`.
     */
    suspend fun recoverPendingPurchases(
        purchases: List<GooglePlayPurchaseSnapshot>,
    ): List<Result<GooglePlayIapOutcome>> =
        purchases
            .filter { it.isPurchased && (!it.isAcknowledged || it.consumable) }
            .map { verifyThenFinalize(it) }
}

/**
 * Android Google Play Billing 9.1.0 adapter wired directly to V51 `billing.verifyIap`
 * (`TelegramViewModel.verifyGooglePlayIap` -> Rust `POST /api/v1/billing/iap/verify`).
 * Constructs `BillingClient` lazily so pure-JVM unit tests never crash on Android framework init.
 */
internal class FabushiPayBilling(
    private val activity: Activity,
    private val verifyGooglePlayIap: suspend (productId: String, purchaseToken: String, orderId: String?) -> Result<JSONObject>,
    private val onOutcome: (Result<GooglePlayIapOutcome>) -> Unit = {},
    private val onPendingPurchase: (String) -> Unit = {},
) : PurchasesUpdatedListener {
    private data class PendingLaunch(
        val productId: String,
        val consumable: Boolean,
        val obfuscatedAccountId: String?,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingByProductId = ConcurrentHashMap<String, PendingLaunch>()
    private val inFlightPurchaseTokens = ConcurrentHashMap.newKeySet<String>()
    private val connectMutex = Mutex()
    @Volatile
    private var clientInitialized = false
    @Volatile
    private var closed = false

    private val billingClient: BillingClient by lazy {
        clientInitialized = true
        BillingClient.newBuilder(activity)
            .setListener(this)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build(),
            )
            .enableAutoServiceReconnection()
            .build()
    }

    private val finalizer = object : GooglePlayPurchaseFinalizer {
        override suspend fun acknowledgePurchase(purchaseToken: String): Result<Unit> =
            suspendCancellableCoroutine { continuation ->
                val params = AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchaseToken)
                    .build()
                billingClient.acknowledgePurchase(params) { result ->
                    if (!continuation.isActive) return@acknowledgePurchase
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        continuation.resume(Result.success(Unit))
                    } else {
                        continuation.resume(
                            Result.failure(
                                IllegalStateException("Play acknowledge failed (${result.responseCode}): ${result.debugMessage}"),
                            ),
                        )
                    }
                }
            }

        override suspend fun consumePurchase(purchaseToken: String): Result<Unit> =
            suspendCancellableCoroutine { continuation ->
                val params = ConsumeParams.newBuilder()
                    .setPurchaseToken(purchaseToken)
                    .build()
                billingClient.consumeAsync(params) { result, _ ->
                    if (!continuation.isActive) return@consumeAsync
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        continuation.resume(Result.success(Unit))
                    } else {
                        continuation.resume(
                            Result.failure(
                                IllegalStateException("Play consume failed (${result.responseCode}): ${result.debugMessage}"),
                            ),
                        )
                    }
                }
            }
    }

    private val coordinator = GooglePlayIapVerifierCoordinator(
        verifyOnServer = verifyGooglePlayIap,
        finalizer = finalizer,
    )

    private fun dispatchOutcome(outcome: Result<GooglePlayIapOutcome>) {
        if (closed) return
        scope.launch(Dispatchers.Main.immediate) {
            if (!closed) onOutcome(outcome)
        }
    }

    private fun dispatchPendingPurchase(sku: String) {
        if (closed) return
        scope.launch(Dispatchers.Main.immediate) {
            if (!closed) onPendingPurchase(sku)
        }
    }

    suspend fun connect() {
        connectMutex.withLock {
            if (closed) throw IllegalStateException("Play Billing client is closed")
            if (billingClient.isReady) return
            suspendCancellableCoroutine<Unit> { continuation ->
                val resumed = AtomicBoolean(false)
                billingClient.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (!continuation.isActive || !resumed.compareAndSet(false, true)) return
                        if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(
                                IllegalStateException("Play Billing setup failed: ${result.debugMessage}"),
                            )
                        }
                    }

                    override fun onBillingServiceDisconnected() {
                        // Auto-reconnection is enabled in Billing 8+/9+.
                    }
                })
            }
        }
    }

    suspend fun launchProductPurchase(
        spec: FabushiPlayProductSpec,
        accountIdHint: String? = null,
    ): BillingResult {
        connect()
        val productType = if (spec.subscription) BillingClient.ProductType.SUBS else BillingClient.ProductType.INAPP
        val details = queryProduct(spec.productId, productType)
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .apply {
                if (spec.subscription) {
                    val offerToken = details.subscriptionOfferDetails
                        ?.firstOrNull()
                        ?.offerToken
                        ?: error("No purchasable Google Play subscription offer for ${spec.productId}")
                    setOfferToken(offerToken)
                }
            }
            .build()
        val safeAccountId = accountIdHint?.trim()?.takeIf { it.length in 1..64 }
        pendingByProductId[spec.productId] = PendingLaunch(
            productId = spec.productId,
            consumable = spec.consumable,
            obfuscatedAccountId = safeAccountId,
        )
        val flowBuilder = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
        if (safeAccountId != null) {
            flowBuilder.setObfuscatedAccountId(safeAccountId)
        }
        val result = billingClient.launchBillingFlow(activity, flowBuilder.build())
        if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            pendingByProductId.remove(spec.productId)
            scope.launch {
                runCatching { queryAndVerifyPendingPurchases() }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        dispatchOutcome(Result.failure(err))
                    }
            }
        } else if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            pendingByProductId.remove(spec.productId)
        }
        return result
    }

    suspend fun queryAndVerifyPendingPurchases() {
        if (closed) return
        connect()
        listOf(BillingClient.ProductType.SUBS, BillingClient.ProductType.INAPP).forEach { productType ->
            val params = QueryPurchasesParams.newBuilder().setProductType(productType).build()
            val purchases = suspendCancellableCoroutine<List<Purchase>> { continuation ->
                billingClient.queryPurchasesAsync(params) { result, list ->
                    if (!continuation.isActive) return@queryPurchasesAsync
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        continuation.resume(list)
                    } else {
                        continuation.resume(emptyList())
                    }
                }
            }
            purchases.forEach { purchase ->
                val sku = purchase.products.firstOrNull().orEmpty()
                val isConsumable = FabushiPlayProducts.isConsumableProductId(sku)
                when (purchase.purchaseState) {
                    Purchase.PurchaseState.PURCHASED -> {
                        if (!purchase.isAcknowledged || isConsumable) {
                            verifyPurchaseAsync(purchase)
                        }
                    }
                    Purchase.PurchaseState.PENDING -> dispatchPendingPurchase(sku)
                    else -> Unit
                }
            }
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        if (result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED) {
            return
        }
        if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            scope.launch {
                runCatching { queryAndVerifyPendingPurchases() }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        dispatchOutcome(Result.failure(err))
                    }
            }
            return
        }
        if (result.responseCode != BillingClient.BillingResponseCode.OK || purchases == null) {
            dispatchOutcome(Result.failure(IllegalStateException("Play Billing failed: ${result.debugMessage}")))
            return
        }
        purchases.forEach { purchase ->
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PENDING -> {
                    val sku = purchase.products.firstOrNull().orEmpty()
                    dispatchPendingPurchase(sku)
                }
                Purchase.PurchaseState.PURCHASED -> verifyPurchaseAsync(purchase)
                else -> Unit
            }
        }
    }

    private fun verifyPurchaseAsync(purchase: Purchase) {
        if (closed) return
        val token = purchase.purchaseToken.trim()
        if (token.isEmpty() || !inFlightPurchaseTokens.add(token)) return
        val productId = purchase.products.firstOrNull().orEmpty()
        val pending = pendingByProductId[productId]
        val consumable = pending?.consumable ?: FabushiPlayProducts.isConsumableProductId(productId)
        val snapshot = GooglePlayPurchaseSnapshot(
            productId = productId,
            purchaseToken = token,
            orderId = purchase.orderId,
            isPurchased = purchase.purchaseState == Purchase.PurchaseState.PURCHASED,
            isAcknowledged = purchase.isAcknowledged,
            consumable = consumable,
            obfuscatedAccountId = purchase.accountIdentifiers?.obfuscatedAccountId,
        )
        scope.launch {
            try {
                val outcome = coordinator.verifyThenFinalize(snapshot)
                if (outcome.isSuccess) {
                    pendingByProductId.remove(productId)
                }
                withContext(Dispatchers.Main.immediate) {
                    if (!closed) onOutcome(outcome)
                }
            } finally {
                inFlightPurchaseTokens.remove(token)
            }
        }
    }

    fun close() {
        closed = true
        pendingByProductId.clear()
        inFlightPurchaseTokens.clear()
        scope.cancel()
        if (clientInitialized) {
            runCatching { billingClient.endConnection() }
        }
    }

    private suspend fun queryProduct(productId: String, productType: String): ProductDetails =
        suspendCancellableCoroutine { continuation ->
            val product = QueryProductDetailsParams.Product.newBuilder()
                .setProductId(productId)
                .setProductType(productType)
                .build()
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(listOf(product))
                .build()
            billingClient.queryProductDetailsAsync(params) { result, queryResult ->
                if (!continuation.isActive) return@queryProductDetailsAsync
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    continuation.resumeWithException(
                        IllegalStateException("Unable to query Play product: ${result.debugMessage}"),
                    )
                    return@queryProductDetailsAsync
                }
                val details = queryResult.productDetailsList.firstOrNull()
                if (details == null) {
                    continuation.resumeWithException(IllegalStateException("Google Play product $productId is unavailable"))
                } else {
                    continuation.resume(details)
                }
            }
        }
}
