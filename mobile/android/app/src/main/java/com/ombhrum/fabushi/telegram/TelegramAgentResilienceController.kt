package com.ombhrum.fabushi.telegram

import com.ombhrum.fabushi.ConversationKind
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure, ART-null-safe parsers & validators for desktop v2.2.6+ non-simulated payloads:
 * - ChatPlan (`v2.1.26` single-active-plan >= 3 milestones)
 * - TurnTrace (real server spans only, zero latency fabrication)
 * - ask_ui (`confirm` 400..3000ms hold, `quick_replies`, `choice`, `form`, Vault secret stripping)
 * - SQLite `local_chat_messages` (`v2.1.25`)
 */
internal object AgentPayloadParsers {
    private val RESERVED_ASK_UI_IDS = setOf(
        "__proto__",
        "constructor",
        "prototype",
        "system",
        "internal",
    )

    internal val UI_VAULT_SECRET_FIELDS: Set<String> = setOf(
        "password",
        "passwd",
        "passphrase",
        "secret",
        "secrets",
        "token",
        "tokens",
        "pin",
        "passcode",
        "otp",
        "totp",
        "cvv",
        "cvc",
        "cvv2",
        "cvc2",
        "securitycode",
        "apikey",
        "privatekey",
        "secretkey",
        "signingkey",
        "accesstoken",
        "refreshtoken",
        "sessiontoken",
        "clientsecret",
        "credential",
        "credentials",
        "authorization",
        "creditcard",
        "cardnumber",
        "pan",
        "purchasetoken",
        "authcode",
        "totpcode",
        "otpcode",
        "pincode",
        "mfacode",
        "recoverycode",
        "backupcode",
        "passwordconfirm",
        "passphraseconfirm",
        "tokenvalue",
        "secretvalue",
        "apikeyvalue",
    )

    private val EXACT_SECRET_WORDS: Set<String> = setOf(
        "pin",
        "otp",
        "totp",
        "cvv",
        "cvv2",
        "cvc",
        "cvc2",
        "pan",
        "secret",
        "secrets",
        "password",
        "passwd",
        "passphrase",
        "passcode",
        "token",
        "tokens",
        "credential",
        "credentials",
        "authorization",
        "apikey",
        "privatekey",
        "secretkey",
        "signingkey",
        "creditcard",
        "cardnumber",
        "securitycode",
        "authcode",
        "mfacode",
        "pincode",
        "otpcode",
        "totpcode",
        "recoverycode",
        "backupcode",
    )

    private val SECRET_WORD_PAIRS: Set<Pair<String, String>> = setOf(
        "api" to "key",
        "private" to "key",
        "secret" to "key",
        "signing" to "key",
        "credit" to "card",
        "card" to "number",
        "security" to "code",
        "auth" to "code",
        "mfa" to "code",
        "pin" to "code",
        "otp" to "code",
        "totp" to "code",
        "recovery" to "code",
        "backup" to "code",
        "purchase" to "token",
        "access" to "token",
        "refresh" to "token",
        "session" to "token",
        "client" to "secret",
    )

    private val SAFE_META_SUFFIX_WORDS: Set<String> = setOf(
        "preserved",
        "enabled",
        "disabled",
        "configured",
        "required",
        "present",
        "exists",
        "count",
        "length",
        "hint",
        "status",
        "state",
        "expires",
        "expiry",
        "expiration",
        "ttl",
        "at",
        "ms",
        "ts",
        "timestamp",
        "alg",
        "algorithm",
        "version",
    )

    internal fun splitIdentifierWords(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val words = mutableListOf<String>()
        val cur = StringBuilder()
        fun flush() {
            if (cur.isNotEmpty()) {
                words += cur.toString().lowercase(Locale.ROOT)
                cur.setLength(0)
            }
        }
        for (i in trimmed.indices) {
            val ch = trimmed[i]
            if (!ch.isLetterOrDigit()) {
                flush()
                continue
            }
            if (cur.isNotEmpty()) {
                val prev = trimmed[i - 1]
                val next = trimmed.getOrNull(i + 1)
                val camelBoundary = (prev.isLowerCase() && ch.isUpperCase()) ||
                    (prev.isUpperCase() && ch.isUpperCase() && next != null && next.isLowerCase())
                if (camelBoundary) {
                    flush()
                }
            }
            cur.append(ch)
        }
        flush()
        return words
    }

    fun isSecretFieldName(rawName: String): Boolean {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return false
        val compact = trimmed.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
        if (compact.isEmpty()) return false
        if (compact in UI_VAULT_SECRET_FIELDS) return true

        val words = splitIdentifierWords(trimmed)
        if (words.size >= 2 && words.last() in SAFE_META_SUFFIX_WORDS) {
            return false
        }
        if (words.any { it in EXACT_SECRET_WORDS }) return true
        for (i in 0 until words.size - 1) {
            if ((words[i] to words[i + 1]) in SECRET_WORD_PAIRS) return true
        }
        return compact.endsWith("password") ||
            compact.endsWith("passwd") ||
            compact.endsWith("passphrase") ||
            compact.endsWith("secret") ||
            compact.endsWith("secrets") ||
            compact.endsWith("token") ||
            compact.endsWith("tokens") ||
            compact.endsWith("apikey") ||
            compact.endsWith("privatekey") ||
            compact.endsWith("secretkey") ||
            compact.endsWith("passcode") ||
            compact.endsWith("credential") ||
            compact.endsWith("credentials") ||
            compact.endsWith("securitycode") ||
            compact.endsWith("totpcode") ||
            compact.endsWith("recoverycode") ||
            compact.endsWith("backupcode") ||
            compact.endsWith("passwordconfirm") ||
            compact.endsWith("passphraseconfirm") ||
            compact.endsWith("tokenvalue") ||
            compact.endsWith("secretvalue") ||
            compact.endsWith("apikeyvalue") ||
            compact.endsWith("cvv") ||
            compact.endsWith("cvv2") ||
            compact.endsWith("cvc") ||
            compact.endsWith("cvc2")
    }

    fun isSecretField(fieldName: String, fields: List<AskUiFormField> = emptyList()): Boolean {
        val cleanKey = fieldName.trim()
        if (isSecretFieldName(cleanKey)) return true
        val matched = fields.firstOrNull {
            it.id.trim().equals(cleanKey, ignoreCase = true) ||
                it.name.trim().equals(cleanKey, ignoreCase = true)
        }
        return matched != null && (matched.isSecret || matched.fieldType.trim().equals("password", ignoreCase = true))
    }

    fun stripSecretFields(
        values: Map<String, String>,
        fields: List<AskUiFormField> = emptyList(),
    ): Map<String, String> = values.filterKeys { key -> !isSecretField(key, fields) }

    fun maskSecretFields(
        values: Map<String, String>,
        fields: List<AskUiFormField> = emptyList(),
    ): Map<String, String> = values.mapValues { (key, value) ->
        if (isSecretField(key, fields)) "••••••••" else value
    }

    fun stripSecretsFromJson(
        obj: JSONObject,
        extraSecretKeys: Set<String> = emptySet(),
    ): JSONObject {
        val normalizedExtras = if (extraSecretKeys.isEmpty()) {
            emptySet()
        } else {
            extraSecretKeys.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        }
        return stripSecretsFromJsonInternal(obj, normalizedExtras)
    }

    fun stripSecretsFromJsonArray(
        arr: JSONArray,
        extraSecretKeys: Set<String> = emptySet(),
    ): JSONArray {
        val normalizedExtras = if (extraSecretKeys.isEmpty()) {
            emptySet()
        } else {
            extraSecretKeys.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        }
        return stripSecretsFromJsonArrayInternal(arr, normalizedExtras)
    }

    private fun stripSecretsFromJsonInternal(
        obj: JSONObject,
        normalizedExtras: Set<String>,
    ): JSONObject {
        val out = JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val cleanLower = key.trim().lowercase(Locale.ROOT)
            if (isSecretFieldName(key) || cleanLower in normalizedExtras) continue
            val value = obj.opt(key)
            when (value) {
                is JSONObject -> out.put(key, stripSecretsFromJsonInternal(value, normalizedExtras))
                is JSONArray -> out.put(key, stripSecretsFromJsonArrayInternal(value, normalizedExtras))
                else -> out.put(key, value)
            }
        }
        return out
    }

    private fun stripSecretsFromJsonArrayInternal(
        arr: JSONArray,
        normalizedExtras: Set<String>,
    ): JSONArray {
        val cleanArr = JSONArray()
        for (i in 0 until arr.length()) {
            val el = arr.opt(i)
            when (el) {
                is JSONObject -> cleanArr.put(stripSecretsFromJsonInternal(el, normalizedExtras))
                is JSONArray -> cleanArr.put(stripSecretsFromJsonArrayInternal(el, normalizedExtras))
                else -> cleanArr.put(el)
            }
        }
        return cleanArr
    }

    internal fun isValidAskUiIdentifier(rawId: String): Boolean {
        val trimmed = rawId.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("_")) return false
        if (trimmed.lowercase(Locale.ROOT) in RESERVED_ASK_UI_IDS) return false
        return true
    }

    fun validateAskUiBlock(block: AskUiBlockModel): Result<AskUiBlockModel> {
        if (!isValidAskUiIdentifier(block.id)) {
            return Result.failure(IllegalArgumentException("INVALID_ASK_UI_ID: '${block.id}'"))
        }
        val optionIds = HashSet<String>()
        for (opt in block.options) {
            if (!isValidAskUiIdentifier(opt.id)) {
                return Result.failure(IllegalArgumentException("INVALID_ASK_UI_OPTION_ID: '${opt.id}'"))
            }
            if (!optionIds.add(opt.id.trim().lowercase(Locale.ROOT))) {
                return Result.failure(IllegalArgumentException("DUPLICATE_ASK_UI_OPTION_ID: '${opt.id}'"))
            }
        }
        val fieldIds = HashSet<String>()
        val fieldNames = HashSet<String>()
        for (field in block.fields) {
            if (!isValidAskUiIdentifier(field.id)) {
                return Result.failure(IllegalArgumentException("INVALID_ASK_UI_FIELD_ID: '${field.id}'"))
            }
            if (!fieldIds.add(field.id.trim().lowercase(Locale.ROOT))) {
                return Result.failure(IllegalArgumentException("DUPLICATE_ASK_UI_FIELD_ID: '${field.id}'"))
            }
            val cleanName = field.name.trim()
            if (cleanName.isNotEmpty()) {
                if (!isValidAskUiIdentifier(cleanName)) {
                    return Result.failure(IllegalArgumentException("INVALID_ASK_UI_FIELD_NAME: '$cleanName'"))
                }
                if (!fieldNames.add(cleanName.lowercase(Locale.ROOT))) {
                    return Result.failure(IllegalArgumentException("DUPLICATE_ASK_UI_FIELD_NAME: '$cleanName'"))
                }
            }
        }
        block.confirmHoldMs?.let { hold ->
            if (block.kind != AskUiBlockKind.CONFIRM) {
                return Result.failure(IllegalArgumentException("CONFIRM_HOLD_NOT_ALLOWED_FOR_${block.kind.name}"))
            }
            if (hold !in 400..3000) {
                return Result.failure(IllegalArgumentException("INVALID_ASK_UI_CONFIRM_HOLD_MS: $hold (expected 400..3000)"))
            }
        }
        if ((block.kind == AskUiBlockKind.CHOICE || block.kind == AskUiBlockKind.QUICK_REPLIES) && block.options.isEmpty()) {
            return Result.failure(IllegalArgumentException("EMPTY_ASK_UI_OPTIONS_FOR_${block.kind.name}"))
        }
        if (block.kind == AskUiBlockKind.FORM && block.fields.isEmpty() && block.options.isEmpty()) {
            return Result.failure(IllegalArgumentException("EMPTY_ASK_UI_FORM"))
        }
        return Result.success(block)
    }

    fun parseChatPlanJson(obj: JSONObject?, chatId: String): ChatPlanCardModel? {
        if (obj == null) return null
        val stepsArr = obj.optJSONArray("steps") ?: obj.optJSONArray("milestones") ?: return null
        val steps = buildList {
            for (i in 0 until stepsArr.length()) {
                val s = stepsArr.optJSONObject(i) ?: continue
                val text = s.optNullableString("text")
                    ?: s.optNullableString("title")
                    ?: s.optNullableString("label")
                    ?: continue
                val id = s.optNullableString("id") ?: "step-$i"
                val status = ChatPlanStepStatus.fromWire(s.optNullableString("status"))
                add(ChatPlanStepItem(id = id, text = text, status = status))
            }
        }
        if (steps.isEmpty()) return null
        val planId = obj.optNullableString("plan_id")
            ?: obj.optNullableString("planId")
            ?: obj.optNullableString("id")
            ?: "plan-$chatId"
        val title = obj.optNullableString("title")
        val explanation = obj.optNullableString("explanation")
        val stopped = obj.optBoolean("stopped", false)
        val collapsed = obj.optBoolean("collapsed", false)
        return ChatPlanCardModel(
            planId = planId,
            chatId = chatId,
            title = title,
            explanation = explanation,
            steps = steps,
            collapsed = collapsed,
            stopped = stopped,
        )
    }

    fun parseTurnTraceJson(
        obj: JSONObject?,
        messageId: String,
        fallbackAgentName: String = "",
    ): TurnTraceWaterfallModel? {
        if (obj == null) return null
        val stepsArr = obj.optJSONArray("steps")
        val spansArr = obj.optJSONArray("spans")

        val steps = buildList {
            if (stepsArr != null) {
                for (i in 0 until stepsArr.length()) {
                    val s = stepsArr.optJSONObject(i) ?: continue
                    val label = s.optNullableString("label")
                        ?: s.optNullableString("title")
                        ?: s.optNullableString("text")
                        ?: continue
                    val dur = when {
                        s.has("duration_ms") && !s.isNull("duration_ms") -> s.optLong("duration_ms", -1L).takeIf { it >= 0L }
                        s.has("durationMs") && !s.isNull("durationMs") -> s.optLong("durationMs", -1L).takeIf { it >= 0L }
                        else -> null
                    }
                    add(
                        TurnStepItem(
                            id = s.optNullableString("id") ?: "step-$messageId-$i",
                            kind = TurnStepKind.fromWire(s.optNullableString("kind")),
                            label = label,
                            detail = s.optNullableString("detail"),
                            failed = s.optBoolean("failed", false),
                            stderr = s.optNullableString("stderr"),
                            memoryOp = s.optNullableString("memory_op") ?: s.optNullableString("memoryOp"),
                            previousText = s.optNullableString("previous_text") ?: s.optNullableString("previousText"),
                            durationMs = dur,
                        ),
                    )
                }
            }
        }

        var seqCursorMs = 0L
        val spans = buildList {
            if (spansArr != null) {
                for (i in 0 until spansArr.length()) {
                    val sp = spansArr.optJSONObject(i) ?: continue
                    val label = sp.optNullableString("label")
                        ?: sp.optNullableString("name")
                        ?: sp.optNullableString("tool")
                        ?: continue
                    val kindWire = (sp.optNullableString("kind") ?: sp.optNullableString("type") ?: "tool")
                        .lowercase(Locale.ROOT)
                    val kind = when (kindWire) {
                        "model", "llm", "inference" -> TraceSpanKind.MODEL
                        "waiting", "sleep", "approval" -> TraceSpanKind.WAITING
                        "handoff", "delegate" -> TraceSpanKind.HANDOFF
                        else -> TraceSpanKind.TOOL
                    }
                    val hasStart = (sp.has("start_ms") && !sp.isNull("start_ms")) || (sp.has("startMs") && !sp.isNull("startMs"))
                    val hasEnd = (sp.has("end_ms") && !sp.isNull("end_ms")) || (sp.has("endMs") && !sp.isNull("endMs"))
                    val rawDuration = when {
                        sp.has("duration_ms") && !sp.isNull("duration_ms") -> sp.optLong("duration_ms", 0L).coerceAtLeast(0L)
                        sp.has("durationMs") && !sp.isNull("durationMs") -> sp.optLong("durationMs", 0L).coerceAtLeast(0L)
                        else -> null
                    }
                    val startMs: Long
                    val endMs: Long
                    if (hasStart && hasEnd) {
                        startMs = if (sp.has("start_ms") && !sp.isNull("start_ms")) sp.optLong("start_ms", 0L) else sp.optLong("startMs", 0L)
                        endMs = if (sp.has("end_ms") && !sp.isNull("end_ms")) sp.optLong("end_ms", startMs) else sp.optLong("endMs", startMs)
                        seqCursorMs = maxOf(seqCursorMs, endMs)
                    } else if (hasStart && rawDuration != null) {
                        startMs = if (sp.has("start_ms") && !sp.isNull("start_ms")) sp.optLong("start_ms", 0L) else sp.optLong("startMs", 0L)
                        endMs = startMs + rawDuration
                        seqCursorMs = maxOf(seqCursorMs, endMs)
                    } else if (rawDuration != null) {
                        startMs = seqCursorMs
                        endMs = startMs + rawDuration
                        seqCursorMs = endMs
                    } else {
                        startMs = seqCursorMs
                        endMs = seqCursorMs
                    }
                    val tokens = when {
                        sp.has("tokens") && !sp.isNull("tokens") -> sp.optLong("tokens", 0L).takeIf { it > 0L }
                        else -> null
                    }
                    val cachedInput = when {
                        sp.has("cached_input") && !sp.isNull("cached_input") -> sp.optLong("cached_input", 0L).takeIf { it > 0L }
                        sp.has("cachedInput") && !sp.isNull("cachedInput") -> sp.optLong("cachedInput", 0L).takeIf { it > 0L }
                        else -> null
                    }
                    val costUsd = when {
                        sp.has("cost_usd") && !sp.isNull("cost_usd") -> sp.optDouble("cost_usd").takeIf { !it.isNaN() }
                        sp.has("costUsd") && !sp.isNull("costUsd") -> sp.optDouble("costUsd").takeIf { !it.isNaN() }
                        else -> null
                    }
                    add(
                        TraceSpanItem(
                            id = sp.optNullableString("id") ?: "span-$messageId-$i",
                            parentId = sp.optNullableString("parent_id") ?: sp.optNullableString("parentId"),
                            depth = sp.optInt("depth", if (kind == TraceSpanKind.MODEL) 0 else 1).coerceAtLeast(0),
                            kind = kind,
                            label = label,
                            detail = sp.optNullableString("detail"),
                            startMs = startMs,
                            endMs = endMs.coerceAtLeast(startMs),
                            failed = sp.optBoolean("failed", false),
                            tokens = tokens,
                            cachedInput = cachedInput,
                            costUsd = costUsd,
                        ),
                    )
                }
            }
        }

        if (steps.isEmpty() && spans.isEmpty()) return null

        val explicitTotalDur = when {
            obj.has("total_duration_ms") && !obj.isNull("total_duration_ms") -> obj.optLong("total_duration_ms", 0L).takeIf { it > 0L }
            obj.has("totalDurationMs") && !obj.isNull("totalDurationMs") -> obj.optLong("totalDurationMs", 0L).takeIf { it > 0L }
            else -> null
        }
        val totalTokens = obj.optLong("total_tokens", obj.optLong("totalTokens", 0L)).coerceAtLeast(0L)
        val cachedInputTokens = obj.optLong("cached_input_tokens", obj.optLong("cachedInputTokens", 0L)).coerceAtLeast(0L)
        val totalCostUsd = when {
            obj.has("total_cost_usd") && !obj.isNull("total_cost_usd") -> obj.optDouble("total_cost_usd", 0.0).takeIf { !it.isNaN() } ?: 0.0
            obj.has("totalCostUsd") && !obj.isNull("totalCostUsd") -> obj.optDouble("totalCostUsd", 0.0).takeIf { !it.isNaN() } ?: 0.0
            else -> 0.0
        }
        val llmCalls = obj.optInt("llm_calls", obj.optInt("llmCalls", 0)).coerceAtLeast(0)
        val toolCalls = obj.optInt("tool_calls", obj.optInt("toolCalls", 0)).coerceAtLeast(0)
        val errorCount = obj.optInt("error_count", obj.optInt("errorCount", 0)).coerceAtLeast(0)

        return TurnTraceWaterfallModel(
            messageId = messageId,
            title = obj.optNullableString("title") ?: "执行追踪",
            agentName = obj.optNullableString("agent_name")
                ?: obj.optNullableString("agentName")
                ?: fallbackAgentName,
            steps = steps,
            spans = spans,
            totalTokens = totalTokens,
            cachedInputTokens = cachedInputTokens,
            totalCostUsd = totalCostUsd,
            llmCalls = llmCalls,
            toolCalls = toolCalls,
            errorCount = errorCount,
            totalDurationMsOverride = explicitTotalDur,
            unavailable = false,
        )
    }

    fun parseAskUiBlockJson(obj: JSONObject?): AskUiBlockModel? {
        if (obj == null) return null
        val id = obj.optNullableString("id") ?: obj.optNullableString("block_id") ?: return null
        val rawKind = (obj.optNullableString("kind") ?: obj.optNullableString("type") ?: "choice")
            .lowercase(Locale.ROOT)
        val kind = when (rawKind) {
            "confirm", "confirmation" -> AskUiBlockKind.CONFIRM
            "quick_replies", "quickreplies", "quick_reply" -> AskUiBlockKind.QUICK_REPLIES
            "form", "input_form", "inputs" -> AskUiBlockKind.FORM
            "choice", "select", "options" -> AskUiBlockKind.CHOICE
            else -> return null
        }
        val title = obj.optNullableString("title") ?: obj.optNullableString("label") ?: ""
        val prompt = obj.optNullableString("prompt")
            ?: obj.optNullableString("message")
            ?: obj.optNullableString("description")
            ?: ""
        val confirmHoldMs = when {
            obj.has("confirm_hold_ms") && !obj.isNull("confirm_hold_ms") -> obj.optInt("confirm_hold_ms", -1)
            obj.has("confirmHoldMs") && !obj.isNull("confirmHoldMs") -> obj.optInt("confirmHoldMs", -1)
            obj.has("confirmHold") && !obj.isNull("confirmHold") -> obj.optInt("confirmHold", -1)
            obj.has("confirm_hold") && !obj.isNull("confirm_hold") -> obj.optInt("confirm_hold", -1)
            else -> null
        }
        val optionsArr = obj.optJSONArray("options") ?: obj.optJSONArray("buttons")
        val options = buildList {
            if (optionsArr != null) {
                for (i in 0 until optionsArr.length()) {
                    val o = optionsArr.optJSONObject(i) ?: continue
                    val oid = o.optNullableString("id") ?: o.optNullableString("value") ?: ""
                    val label = o.optNullableString("label") ?: o.optNullableString("text") ?: oid
                    add(
                        AskUiOption(
                            id = oid,
                            label = label,
                            description = o.optNullableString("description").orEmpty(),
                            isDestructive = o.optBoolean("is_destructive", o.optBoolean("destructive", false)),
                        ),
                    )
                }
            }
        }
        val fieldsArr = obj.optJSONArray("fields") ?: obj.optJSONArray("inputs")
        val fields = buildList {
            if (fieldsArr != null) {
                for (i in 0 until fieldsArr.length()) {
                    val f = fieldsArr.optJSONObject(i) ?: continue
                    val fid = f.optNullableString("id") ?: f.optNullableString("name") ?: ""
                    val fname = f.optNullableString("name") ?: fid
                    val flabel = f.optNullableString("label") ?: fname
                    val ftype = (f.optNullableString("field_type") ?: f.optNullableString("fieldType") ?: f.optNullableString("type") ?: "text")
                        .lowercase(Locale.ROOT)
                    val explicitSecret = f.optBoolean("secret", f.optBoolean("is_secret", f.optBoolean("isSecret", false)))
                    add(
                        AskUiFormField(
                            id = fid,
                            name = fname,
                            label = flabel,
                            fieldType = ftype,
                            placeholder = f.optNullableString("placeholder").orEmpty(),
                            required = f.optBoolean("required", false),
                            isSecret = explicitSecret || ftype == "password" || isSecretFieldName(fname) || isSecretFieldName(fid),
                        ),
                    )
                }
            }
        }
        val candidate = AskUiBlockModel(
            id = id,
            kind = kind,
            title = title,
            prompt = prompt,
            options = options,
            resolvedSelection = obj.optNullableString("resolved_selection") ?: obj.optNullableString("resolvedSelection"),
            confirmHoldMs = confirmHoldMs,
            fields = fields,
            status = obj.optNullableString("status") ?: "pending",
        )
        return validateAskUiBlock(candidate).getOrNull()
    }

    fun parseLocalAssistCardJson(obj: JSONObject): LocalAssistCardModel? {
        val cardId = obj.optNullableString("cardId") ?: obj.optNullableString("card_id") ?: return null
        val accountId = obj.optNullableString("accountId") ?: obj.optNullableString("account_id") ?: "default"
        val chatId = obj.optLong("chatId", obj.optLong("chat_id", 0L))
        val cardKind = obj.optNullableString("cardKind") ?: obj.optNullableString("card_kind") ?: "ErrorCard"
        val anchor = obj.optLong("anchorRemoteMsgId", obj.optLong("anchor_remote_msg_id", 0L))
        val payloadJson = obj.optNullableString("payloadJson")
            ?: obj.optJSONObject("payload")?.toString()
            ?: "{}"
        val status = obj.optNullableString("status") ?: "AwaitingUser"
        val terminal = obj.optBoolean("terminal", false)
        val createdAtMs = obj.optLong("createdAtMs", obj.optLong("created_at_ms", 0L))
        val updatedAtMs = obj.optLong("updatedAtMs", obj.optLong("updated_at_ms", createdAtMs))
        return LocalAssistCardModel(
            cardId = cardId,
            accountId = accountId,
            chatId = chatId,
            cardKind = cardKind,
            anchorRemoteMsgId = anchor,
            payloadJson = payloadJson,
            status = status,
            terminal = terminal,
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
        )
    }
}

/**
 * Modular controller owning M3 Zero-Simulation Agent & Resilience workflows:
 * - Real server `POST /api/v1/chats/{id}/compact` (no fake delay, no 0.24 ratio)
 * - Single-Active-Plan `ChatPlan` (`>= 3` milestones, in-place reuse, `userCollapsedOverride`, auto-collapse)
 * - Real server/Mika `TurnTrace` (no latency fabrication)
 * - Validated `ask_ui` with secret stripping & masking
 * - SQLite `local_chat_messages` (`localCards.*`) + Connector Diagnose/Reconnect cards
 * - Rust `opencode_core` resilience helpers (`sanitizeError`, `nextAttempt`, `checkAttempt`, `bumpEpoch`, `draft*`)
 * - Routine-run steer refusal guard (`E08`)
 * - Non-destructive `InChatSearchState`
 * - Honest server-backed E2EE prekey/secret chat hooks (`ZS-7`)
 */
internal class TelegramAgentResilienceController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<TelegramUiState>,
    private val rpc: (method: String, params: JSONObject) -> Result<JSONObject>,
    private val httpClientProvider: () -> OkHttpClient,
    private val generationFence: GenerationFence,
    private val resolveContextUsage: (chatId: String) -> ContextUsageState,
    private val appendMessage: (chatId: String, msg: TelegramMessageItem, clearDraft: Boolean) -> Unit,
    private val updateMessage: (chatId: String, msgId: String, transform: (TelegramMessageItem) -> TelegramMessageItem) -> Unit,
    private val sendMessage: (chatId: String, text: String) -> Unit,
    private val onUnauthorized: (String, Long?) -> Unit,
    private val onBanner: (String) -> Unit,
    private val nowTimeLabel: (Long) -> String,
) {
    private val inFlightCompactions = ConcurrentHashMap<String, Long>()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun onAccountReset() {
        inFlightCompactions.clear()
    }

    // ------------------------------------------------------------------------
    // Resilience Kernel Helpers (opencode_core)
    // ------------------------------------------------------------------------

    fun sanitizeError(raw: String, maxChars: Int = 1000): String {
        if (raw.isBlank()) return ""
        val res = rpc(
            "resilience.sanitizeError",
            JSONObject().put("message", raw).put("maxChars", maxChars),
        ).getOrNull()
        val sanitized = res?.optNullableString("sanitized")
        return sanitized ?: raw.take(maxChars)
    }

    fun nextAttempt(scopeKey: String): Pair<Long, Long>? {
        val res = rpc("resilience.nextAttempt", JSONObject().put("scopeKey", scopeKey)).getOrNull() ?: return null
        return res.optLong("attemptId", 0L) to res.optLong("epoch", 0L)
    }

    fun checkAttempt(scopeKey: String, attemptId: Long, epoch: Long? = null): Boolean {
        val payload = JSONObject().put("scopeKey", scopeKey).put("attemptId", attemptId)
        epoch?.let { payload.put("epoch", it) }
        return rpc("resilience.checkAttempt", payload).getOrNull()?.optBoolean("valid", false) == true
    }

    fun bumpEpochAsync(scopeKey: String? = null) {
        scope.launch(Dispatchers.IO) {
            val payload = JSONObject()
            scopeKey?.takeIf { it.isNotBlank() }?.let { payload.put("scopeKey", it) }
            rpc("resilience.bumpEpoch", payload)
        }
    }

    fun persistLocalDraft(accountId: String, chatId: String, text: String, replyToId: String? = null) {
        val cleanAccount = accountId.ifBlank { "default" }
        scope.launch(Dispatchers.IO) {
            if (text.isBlank()) {
                rpc("resilience.draftDelete", JSONObject().put("accountId", cleanAccount).put("chatId", chatId))
            } else {
                val payload = JSONObject()
                    .put("accountId", cleanAccount)
                    .put("chatId", chatId)
                    .put("text", text)
                replyToId?.takeIf { it.isNotBlank() }?.let { payload.put("replyToId", it) }
                rpc("resilience.draftSave", payload)
            }
        }
    }

    fun hydrateLocalDraft(
        accountId: String,
        chatId: String,
        capturedDraftEpoch: Long,
        currentDraftEpoch: () -> Long,
    ) {
        val cleanAccount = accountId.ifBlank { "default" }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("resilience.draftLoad", JSONObject().put("accountId", cleanAccount).put("chatId", chatId)).getOrNull()
            } ?: return@launch
            if (!generationFence.isCurrent(capturedGen)) return@launch
            if (!res.optBoolean("found", false)) return@launch
            val text = res.optNonNullString("text", "")
            if (text.isBlank()) return@launch
            state.update { cur ->
                if (currentDraftEpoch() != capturedDraftEpoch) {
                    return@update cur
                }
                cur.copy(
                    chats = cur.chats.map { c ->
                        if (c.id == chatId && c.draftText.isEmpty()) c.copy(draftText = text) else c
                    },
                )
            }
        }
    }

    fun clearAccountDrafts(accountId: String) {
        val cleanAccount = accountId.ifBlank { return }
        scope.launch(Dispatchers.IO) {
            rpc("resilience.draftClearAccount", JSONObject().put("accountId", cleanAccount))
        }
    }

    fun clearAccountLocalCardsAndDraftsSync(accountId: String) {
        val wipeAccountId = accountId.ifBlank { "default" }
        rpc("localCards.clearAccount", JSONObject().put("accountId", wipeAccountId))
        rpc("resilience.draftClearAccount", JSONObject().put("accountId", wipeAccountId))
        if (wipeAccountId != "default") {
            rpc("localCards.clearAccount", JSONObject().put("accountId", "default"))
            rpc("resilience.draftClearAccount", JSONObject().put("accountId", "default"))
        }
    }

    // ------------------------------------------------------------------------
    // Real Server `/compact` Compaction (ZS-4, F17, STATIC-NOFAKE-COMPACT-01)
    // ------------------------------------------------------------------------

    fun compactChatContext(chatId: String, reason: ContextCompactionReason = ContextCompactionReason.MANUAL) {
        val before = resolveContextUsage(chatId)
        val existingMessages = state.value.messagesByChat[chatId].orEmpty()
        val hasCompactableContent = before.usedTokens > 0L && (
            existingMessages.any { it.contentType != "service" && it.contentType != "context_compaction" } ||
                state.value.contextUsageByChat[chatId]?.let { !it.estimated && it.usedTokens > 0L } == true
            )
        // Guard empty chat (0 HTTP calls) and in-flight single-flight compaction
        if (before.compacting || !hasCompactableContent) {
            if (!hasCompactableContent && !before.compacting) {
                val isZh = !isEnglishLanguage(state.value.uiLanguage)
                val msg = if (isZh) "当前会话暂无可压缩上下文" else "No context tokens to compact"
                state.update { cur ->
                    cur.copy(
                        contextUsageByChat = cur.contextUsageByChat + (chatId to before.copy(
                            compacting = false,
                            manualError = msg,
                        )),
                        toastBanner = msg,
                    )
                }
            }
            return
        }
        val capturedGen = generationFence.currentGeneration
        if (inFlightCompactions.putIfAbsent(chatId, capturedGen) != null) return

        val numericChatId = chatId.toLongOrNull()
        val isZh = !isEnglishLanguage(state.value.uiLanguage)
        if (!state.value.isAuthenticated || numericChatId == null) {
            inFlightCompactions.remove(chatId, capturedGen)
            val errMsg = if (isZh) {
                "无法执行上下文压缩：需连接在线服务器会话"
            } else {
                "Compaction unavailable: server authentication required"
            }
            state.update { cur ->
                cur.copy(
                    contextUsageByChat = cur.contextUsageByChat + (chatId to before.copy(
                        compacting = false,
                        compactionStatus = ContextCompactionStatus.FAILED,
                        manualError = errMsg,
                    )),
                    activeContextSheetChatId = null,
                    toastBanner = errMsg,
                )
            }
            return
        }

        val startedMs = System.currentTimeMillis()
        val runningState = before.copy(
            compacting = true,
            compactionStartedAtMs = startedMs,
            compactionFinishedAtMs = null,
            compactionStatus = ContextCompactionStatus.RUNNING,
            compactionReason = reason,
            manualError = null,
        )
        state.update { cur ->
            cur.copy(
                contextUsageByChat = cur.contextUsageByChat + (chatId to runningState),
                activeContextSheetChatId = null,
            )
        }

        scope.launch {
            try {
                val httpOutcome = withContext(Dispatchers.IO) {
                    val session = rpc("telegram.server.session", JSONObject()).getOrNull()
                    val endpoint = session?.optNonNullString("endpoint")?.trim()?.trimEnd('/')
                        ?.takeIf { it.isNotBlank() }
                        ?: state.value.serverEndpoint.trim().trimEnd('/')
                    val token = session?.optNonNullString("token")?.trim().orEmpty()
                    if (token.isBlank()) {
                        return@withContext Result.failure<Pair<Int, String>>(IllegalStateException("HTTP 401: missing bearer token"))
                    }
                    val reqJson = JSONObject()
                        .put("reason", reason.wire)
                        .put("beforeTokens", before.usedTokens)
                        .put("preserveToolCalls", true)
                    val request = Request.Builder()
                        .url("$endpoint/api/v1/chats/$numericChatId/compact")
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "application/json")
                        .post(reqJson.toString().toRequestBody(jsonMediaType))
                        .build()
                    runCatching {
                        httpClientProvider().newCall(request).execute().use { resp ->
                            resp.code to resp.body.string()
                        }
                    }
                }

                if (!generationFence.isCurrent(capturedGen)) return@launch

                val (statusCode, responseBody) = httpOutcome.getOrElse { err ->
                    val safeErr = sanitizeError(err.message ?: err.javaClass.simpleName)
                    failCompactionClosed(chatId, before, startedMs, reason, safeErr)
                    return@launch
                }

                if (statusCode == 401) {
                    onUnauthorized("HTTP 401 during /compact", capturedGen)
                    return@launch
                }
                if (statusCode == 404 || statusCode == 501) {
                    val fallbackNonce = (System.currentTimeMillis() * 1000L + (System.nanoTime() and 0x3FFL))
                        .coerceAtLeast(1L)
                    val slashRes = withContext(Dispatchers.IO) {
                        rpc(
                            "telegram.server.sendMessage",
                            JSONObject()
                                .put("chatId", numericChatId)
                                .put("text", "/compact")
                                .put("clientNonce", fallbackNonce.toString()),
                        )
                    }
                    if (!generationFence.isCurrent(capturedGen)) return@launch
                    val slashErr = slashRes.exceptionOrNull()
                    if (slashErr != null) {
                        val msg = slashErr.message.orEmpty()
                        if (msg.contains("HTTP 401") || (msg.contains("401") && msg.contains("Unauthorized", ignoreCase = true))) {
                            onUnauthorized(msg, capturedGen)
                            return@launch
                        }
                        val safeErr = withContext(Dispatchers.IO) {
                            sanitizeError("Compaction fallback (/compact) failed: ${slashErr.message ?: "network error"}")
                        }
                        failCompactionClosed(chatId, before, startedMs, reason, safeErr)
                        return@launch
                    }
                    val finishedMs = System.currentTimeMillis()
                    state.update { cur ->
                        cur.copy(
                            contextUsageByChat = cur.contextUsageByChat + (
                                chatId to before.copy(
                                    compacting = false,
                                    compactionStartedAtMs = startedMs,
                                    compactionFinishedAtMs = finishedMs,
                                    compactionStatus = ContextCompactionStatus.COMPLETED,
                                    compactionReason = reason,
                                    manualError = null,
                                )
                                ),
                            toastBanner = if (isZh) "已向机器人发送 /compact 压缩上下文指令" else "Sent /compact command to bot",
                        )
                    }
                    return@launch
                }
                if (statusCode !in 200..299) {
                    val parsedErr = runCatching {
                        val errJson = JSONObject(responseBody)
                        errJson.optNullableString("error")
                            ?: errJson.optNullableString("message")
                            ?: "HTTP $statusCode"
                    }.getOrDefault("HTTP $statusCode")
                    val safeErr = withContext(Dispatchers.IO) { sanitizeError("Compaction failed ($statusCode): $parsedErr") }
                    failCompactionClosed(chatId, before, startedMs, reason, safeErr)
                    return@launch
                }

                val parsedJson = runCatching { JSONObject(responseBody) }.getOrNull()
                val compactionObj = parsedJson?.optJSONObject("compaction")
                    ?: parsedJson?.optJSONObject("context_compaction")
                    ?: parsedJson
                val serverAfterTokens = if (compactionObj != null) {
                    when {
                        compactionObj.has("afterTokens") && !compactionObj.isNull("afterTokens") ->
                            compactionObj.optLong("afterTokens", -1L)
                        compactionObj.has("after_tokens") && !compactionObj.isNull("after_tokens") ->
                            compactionObj.optLong("after_tokens", -1L)
                        else -> -1L
                    }
                } else -1L

                if (compactionObj == null || serverAfterTokens < 0L) {
                    val safeErr = withContext(Dispatchers.IO) {
                        sanitizeError("Compaction response missing authoritative afterTokens")
                    }
                    failCompactionClosed(chatId, before, startedMs, reason, safeErr)
                    return@launch
                }

                val serverBeforeTokens = when {
                    compactionObj.has("beforeTokens") && !compactionObj.isNull("beforeTokens") ->
                        compactionObj.optLong("beforeTokens", before.usedTokens)
                    compactionObj.has("before_tokens") && !compactionObj.isNull("before_tokens") ->
                        compactionObj.optLong("before_tokens", before.usedTokens)
                    else -> before.usedTokens
                }.coerceAtLeast(0L)

                val compactionId = compactionObj.optNullableString("compactionId")
                    ?: compactionObj.optNullableString("compaction_id")
                    ?: "srv-cmp-${UUID.randomUUID().toString().take(8)}"
                val reportedByServer = when {
                    compactionObj.has("reportedByServer") && !compactionObj.isNull("reportedByServer") ->
                        compactionObj.optBoolean("reportedByServer", true)
                    compactionObj.has("reported_by_server") && !compactionObj.isNull("reported_by_server") ->
                        compactionObj.optBoolean("reported_by_server", true)
                    else -> true
                }
                val summaryText = compactionObj.optNullableString("summaryMessage")
                    ?: compactionObj.optNullableString("summary_message")

                val finishedMs = System.currentTimeMillis()
                val marker = ContextCompactionMarkerModel(
                    compactionId = compactionId,
                    status = ContextCompactionStatus.COMPLETED,
                    beforeTokens = serverBeforeTokens,
                    afterTokens = serverAfterTokens,
                    reason = reason,
                )
                val markerMsg = TelegramMessageItem(
                    id = "cmp-srv-$compactionId",
                    conversationId = chatId,
                    senderId = "system",
                    senderName = if (isZh) "上下文引擎" else "Context",
                    text = summaryText ?: marker.summaryText(isZh),
                    contentType = "context_compaction",
                    outgoing = false,
                    time = nowTimeLabel(finishedMs),
                    timestampMs = finishedMs,
                    deliveryState = "sent",
                    contextCompaction = marker,
                )
                appendMessage(chatId, markerMsg, false)

                state.update { cur ->
                    val updatedUsage = before.copy(
                        compacting = false,
                        compactionId = compactionId,
                        compactionStartedAtMs = startedMs,
                        compactionFinishedAtMs = finishedMs,
                        compactionStatus = ContextCompactionStatus.COMPLETED,
                        compactionReason = reason,
                        lastCompactionBeforeTokens = serverBeforeTokens,
                        lastCompactionAfterTokens = serverAfterTokens,
                        usedTokens = serverAfterTokens.coerceAtMost(before.windowTokens),
                        estimated = !reportedByServer,
                        manualError = null,
                    )
                    cur.copy(
                        contextUsageByChat = cur.contextUsageByChat + (chatId to updatedUsage),
                        toastBanner = marker.summaryText(isZh),
                    )
                }
            } finally {
                inFlightCompactions.remove(chatId, capturedGen)
                // R8: Guarantee compacting spinner ALWAYS clears on timeout/cancel/401/disconnect
                state.update { cur ->
                    val existing = cur.contextUsageByChat[chatId]
                    if (existing != null && existing.compacting) {
                        cur.copy(
                            contextUsageByChat = cur.contextUsageByChat + (
                                chatId to existing.copy(
                                    compacting = false,
                                    compactionFinishedAtMs = existing.compactionFinishedAtMs ?: System.currentTimeMillis(),
                                    compactionStatus = existing.compactionStatus?.takeUnless { it == ContextCompactionStatus.RUNNING }
                                        ?: ContextCompactionStatus.FAILED,
                                )
                                ),
                        )
                    } else cur
                }
            }
        }
    }

    private fun failCompactionClosed(
        chatId: String,
        before: ContextUsageState,
        startedMs: Long,
        reason: ContextCompactionReason,
        safeError: String,
    ) {
        val finishedMs = System.currentTimeMillis()
        state.update { cur ->
            cur.copy(
                contextUsageByChat = cur.contextUsageByChat + (chatId to before.copy(
                    compacting = false,
                    compactionStartedAtMs = startedMs,
                    compactionFinishedAtMs = finishedMs,
                    compactionStatus = ContextCompactionStatus.FAILED,
                    compactionReason = reason,
                    usedTokens = before.usedTokens,
                    manualError = safeError,
                )),
                toastBanner = safeError,
            )
        }
    }

    // ------------------------------------------------------------------------
    // Single-Active-Plan `ChatPlan` (ZS-1, v2.1.26, E10)
    // ------------------------------------------------------------------------

    fun upsertChatPlan(chatId: String, plan: ChatPlanCardModel) {
        // v2.1.26 Single-Active-Plan rule: require >= 3 milestones to emit a checklist card
        if (plan.steps.size < 3) return
        val numericId = chatId.toLongOrNull()
        state.update { cur ->
            val existing = cur.planCardByChat[chatId]
            val allDone = plan.steps.all { it.status == ChatPlanStepStatus.COMPLETED }
            val resolvedOverride = if (existing != null && existing.planId == plan.planId) {
                existing.userCollapsedOverride
            } else {
                null
            }
            val effectiveCollapsed = when {
                resolvedOverride != null -> resolvedOverride
                allDone -> true
                else -> plan.collapsed
            }
            val resolvedPlan = plan.copy(
                planId = plan.planId.ifBlank { existing?.planId ?: "plan-$chatId" },
                chatId = chatId,
                collapsed = effectiveCollapsed,
                userCollapsedOverride = resolvedOverride,
            )
            val nextByLong = if (numericId != null) {
                cur.chatPlansByChat + (numericId to resolvedPlan)
            } else {
                cur.chatPlansByChat
            }
            cur.copy(
                planCardByChat = cur.planCardByChat + (chatId to resolvedPlan),
                chatPlansByChat = nextByLong,
            )
        }
    }

    fun toggleChatPlanCollapsed(chatId: String) {
        val numericId = chatId.toLongOrNull()
        state.update { cur ->
            val existing = cur.planCardByChat[chatId] ?: return@update cur
            val nextCollapsed = !existing.collapsed
            val updated = existing.copy(
                collapsed = nextCollapsed,
                userCollapsedOverride = nextCollapsed,
            )
            val nextByLong = if (numericId != null) {
                cur.chatPlansByChat + (numericId to updated)
            } else {
                cur.chatPlansByChat
            }
            cur.copy(
                planCardByChat = cur.planCardByChat + (chatId to updated),
                chatPlansByChat = nextByLong,
            )
        }
    }

    fun clearChatPlan(chatId: String) {
        val numericId = chatId.toLongOrNull()
        state.update { cur ->
            cur.copy(
                planCardByChat = cur.planCardByChat - chatId,
                chatPlansByChat = if (numericId != null) cur.chatPlansByChat - numericId else cur.chatPlansByChat,
            )
        }
    }

    // ------------------------------------------------------------------------
    // Real `TurnTrace` (ZS-2, STATIC-NOFAKE-TRACE-01)
    // ------------------------------------------------------------------------

    fun recordTurnTrace(messageId: String, trace: TurnTraceWaterfallModel) {
        if (trace.unavailable) return
        state.update { cur ->
            cur.copy(turnTracesByMessage = cur.turnTracesByMessage + (messageId to trace))
        }
    }

    fun openTurnTraceSheet(message: TelegramMessageItem) {
        val realTrace = message.turnTrace ?: state.value.turnTracesByMessage[message.id]
        if (realTrace != null) {
            state.update { it.copy(activeTraceModal = realTrace) }
            return
        }
        val isZh = !isEnglishLanguage(state.value.uiLanguage)
        if (message.mikaStepLogs.isNotEmpty()) {
            // Honest untimed step list for Mika logs without fabricated latencies
            val untimedSteps = message.mikaStepLogs.mapIndexed { idx, log ->
                val failed = log.contains("error", ignoreCase = true) || log.contains("失败")
                TurnStepItem(
                    id = "mika-step-${message.id}-$idx",
                    kind = if (idx == 0) TurnStepKind.THINKING else TurnStepKind.PROGRESS,
                    label = log.take(80),
                    detail = log,
                    failed = failed,
                    stderr = if (failed) log else null,
                    durationMs = null,
                )
            }
            state.update {
                it.copy(
                    activeTraceModal = TurnTraceWaterfallModel(
                        messageId = message.id,
                        title = if (isZh) "执行步骤" else "Execution Steps",
                        agentName = message.senderName,
                        steps = untimedSteps,
                        spans = emptyList(),
                        unavailable = false,
                        unavailableReason = if (isZh) "未上报毫秒耗时，仅展示真实执行步骤" else "Timing telemetry unavailable; showing raw steps only",
                    ),
                )
            }
            return
        }
        state.update {
            it.copy(
                activeTraceModal = TurnTraceWaterfallModel(
                    messageId = message.id,
                    title = if (isZh) "追踪不可用" else "Trace Unavailable",
                    agentName = message.senderName,
                    steps = emptyList(),
                    spans = emptyList(),
                    unavailable = true,
                    unavailableReason = if (isZh) "服务器未返回该消息的执行追踪数据" else "No server trace telemetry available for this message",
                ),
            )
        }
    }

    fun openTurnTraceSheetById(messageId: String) {
        val existingMsg = state.value.messagesByChat.values.asSequence().flatten().firstOrNull { it.id == messageId }
        if (existingMsg != null) {
            openTurnTraceSheet(existingMsg)
            return
        }
        val realTrace = state.value.turnTracesByMessage[messageId]
        if (realTrace != null) {
            state.update { it.copy(activeTraceModal = realTrace) }
            return
        }
        val isZh = !isEnglishLanguage(state.value.uiLanguage)
        state.update {
            it.copy(
                activeTraceModal = TurnTraceWaterfallModel(
                    messageId = messageId,
                    title = if (isZh) "追踪不可用" else "Trace Unavailable",
                    steps = emptyList(),
                    spans = emptyList(),
                    unavailable = true,
                    unavailableReason = if (isZh) "服务器未返回该消息的执行追踪数据" else "No server trace telemetry available for this message",
                ),
            )
        }
    }

    // ------------------------------------------------------------------------
    // Server-Parsed `ask_ui` Validation & Secret Stripping (ZS-3, F19, E12)
    // ------------------------------------------------------------------------

    fun recordAskUiBlock(messageId: String, block: AskUiBlockModel): Boolean {
        val validated = AgentPayloadParsers.validateAskUiBlock(block).getOrNull() ?: return false
        state.update { cur ->
            cur.copy(askUiBlocksByMessage = cur.askUiBlocksByMessage + (messageId to validated))
        }
        return true
    }

    fun submitAskUiResponse(
        conversationId: String,
        messageId: String,
        optionId: String? = null,
        formValues: Map<String, String> = emptyMap(),
    ): Boolean {
        val curMsg = state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId }
        val block = state.value.askUiBlocksByMessage[messageId] ?: curMsg?.askUiBlock ?: return false
        if (AgentPayloadParsers.validateAskUiBlock(block).isFailure) return false

        val matchedOption = optionId?.let { oid -> block.options.firstOrNull { it.id == oid } }
        val maskedValues = AgentPayloadParsers.maskSecretFields(formValues, block.fields)
        val strippedValues = AgentPayloadParsers.stripSecretFields(formValues, block.fields)
        val selectionLabel = matchedOption?.label
            ?: optionId?.takeIf { it.isNotBlank() }
            ?: if (strippedValues.isNotEmpty()) strippedValues.entries.joinToString(", ") { "${it.key}=${it.value}" } else "已提交"

        val updatedBlock = block.copy(
            status = "submitted",
            resolvedSelection = selectionLabel,
            resolvedValues = maskedValues,
        )

        updateMessage(conversationId, messageId) { msg ->
            msg.copy(askUiBlock = updatedBlock)
        }
        state.update { cur ->
            cur.copy(askUiBlocksByMessage = cur.askUiBlocksByMessage + (messageId to updatedBlock))
        }

        val numericChatId = conversationId.toLongOrNull()
        val numericMsgId = messageId.toLongOrNull()
        if (state.value.isAuthenticated && numericChatId != null && numericMsgId != null) {
            val safePayload = JSONObject()
                .put("askUiId", block.id)
                .put("optionId", matchedOption?.id ?: optionId ?: JSONObject.NULL)
                .put("values", JSONObject(strippedValues))
            scope.launch(Dispatchers.IO) {
                rpc(
                    "telegram.server.sendCallbackQuery",
                    JSONObject()
                        .put("chatId", numericChatId)
                        .put("messageId", numericMsgId)
                        .put("data", safePayload.toString()),
                )
            }
        } else if (matchedOption != null && strippedValues.isEmpty() && formValues.isEmpty()) {
            // Only send plain non-secret option text when no form secrets were submitted
            sendMessage(conversationId, matchedOption.label)
        }
        return true
    }

    fun resolveAskUiBlock(conversationId: String, messageId: String, option: AskUiOption) {
        submitAskUiResponse(
            conversationId = conversationId,
            messageId = messageId,
            optionId = option.id,
            formValues = emptyMap(),
        )
    }

    // ------------------------------------------------------------------------
    // SQLite `local_chat_messages` & Connector Reconnect Cards (F19, F23, E11, E15)
    // ------------------------------------------------------------------------

    private fun resolveAccountId(): String =
        state.value.activeAccountId.ifBlank { "default" }

    fun hydrateLocalCards(chatId: Long, accountId: String = resolveAccountId()) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc(
                    "localCards.list",
                    JSONObject()
                        .put("accountId", accountId)
                        .put("chatId", chatId),
                ).getOrNull()
            } ?: return@launch
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val cardsArr = res.optJSONArray("cards") ?: JSONArray()
            val parsed = buildList {
                for (i in 0 until cardsArr.length()) {
                    val obj = cardsArr.optJSONObject(i) ?: continue
                    AgentPayloadParsers.parseLocalAssistCardJson(obj)?.let(::add)
                }
            }
            state.update { cur ->
                val existing = cur.localCardsByChat[chatId].orEmpty()
                val parsedIds = parsed.map { it.cardId }.toSet()
                val merged = (parsed + existing.filterNot { it.cardId in parsedIds })
                    .sortedByDescending { it.updatedAtMs }
                cur.copy(localCardsByChat = cur.localCardsByChat + (chatId to merged))
            }
        }
    }

    fun upsertLocalCard(
        chatId: Long,
        cardKind: String,
        payloadJson: JSONObject,
        cardId: String? = null,
        anchorRemoteMsgId: Long = 0L,
        status: String = "AwaitingUser",
        accountId: String = resolveAccountId(),
        allowOverwriteTerminal: Boolean = false,
    ) {
        val capturedGen = generationFence.currentGeneration
        val scrubbed = AgentPayloadParsers.stripSecretsFromJson(payloadJson)
        scope.launch {
            val params = JSONObject()
                .put("accountId", accountId)
                .put("chatId", chatId)
                .put("cardKind", cardKind)
                .put("anchorRemoteMsgId", anchorRemoteMsgId.coerceAtLeast(0L))
                .put("payloadJson", scrubbed.toString())
                .put("status", status)
                .put("allowOverwriteTerminal", allowOverwriteTerminal)
            cardId?.takeIf { it.isNotBlank() }?.let { params.put("cardId", it) }

            val res = withContext(Dispatchers.IO) {
                rpc("localCards.upsert", params)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val cardObj = resp.optJSONObject("card")
                val parsed = cardObj?.let(AgentPayloadParsers::parseLocalAssistCardJson)
                if (parsed != null) {
                    state.update { cur ->
                        val existing = cur.localCardsByChat[chatId].orEmpty().filterNot { it.cardId == parsed.cardId }
                        cur.copy(localCardsByChat = cur.localCardsByChat + (chatId to (existing + parsed)))
                    }
                } else {
                    hydrateLocalCards(chatId, accountId)
                }
            }
        }
    }

    fun updateLocalCardStatus(
        chatId: Long,
        cardId: String,
        status: String,
        payloadJson: JSONObject? = null,
        accountId: String = resolveAccountId(),
    ) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject()
                .put("accountId", accountId)
                .put("cardId", cardId)
                .put("status", status)
            payloadJson?.let { params.put("payloadJson", AgentPayloadParsers.stripSecretsFromJson(it).toString()) }
            val res = withContext(Dispatchers.IO) {
                rpc("localCards.updateStatus", params)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val cardObj = resp.optJSONObject("card")
                val parsed = cardObj?.let(AgentPayloadParsers::parseLocalAssistCardJson)
                if (parsed != null) {
                    state.update { cur ->
                        val updated = cur.localCardsByChat[chatId].orEmpty().map {
                            if (it.cardId == parsed.cardId) parsed else it
                        }
                        cur.copy(localCardsByChat = cur.localCardsByChat + (chatId to updated))
                    }
                }
            }.onFailure { err ->
                onBanner(sanitizeError(err.message ?: "更新本地卡片状态失败"))
            }
        }
    }

    fun deleteLocalCard(chatId: Long, cardId: String, accountId: String = resolveAccountId()) {
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("localCards.delete", JSONObject().put("accountId", accountId).put("cardId", cardId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                state.update { cur ->
                    val remaining = cur.localCardsByChat[chatId].orEmpty().filterNot { it.cardId == cardId }
                    cur.copy(localCardsByChat = cur.localCardsByChat + (chatId to remaining))
                }
            }
        }
    }

    fun clearAccountLocalCards(accountId: String) {
        val cleanAccount = accountId.ifBlank { return }
        scope.launch(Dispatchers.IO) {
            rpc("localCards.clearAccount", JSONObject().put("accountId", cleanAccount))
        }
    }

    fun diagnoseMarketplaceConnection(connectionId: String, targetChatId: Long? = null) {
        val cleanId = connectionId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("marketplace.diagnoseConnection", JSONObject().put("connectionId", cleanId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val needsReauth = resp.optBoolean("needsReauth", false) ||
                    resp.optNonNullString("status").equals("needs_reauth", ignoreCase = true)
                val statusStr = resp.optNonNullString("status").ifBlank {
                    if (needsReauth) "needs_reauth" else if (resp.optBoolean("healthy", true)) "connected" else "error"
                }
                val errorText = resp.optNullableString("error") ?: resp.optNullableString("reason")
                state.update { cur ->
                    val updatedConns = cur.marketplace.connections.map { conn ->
                        if (conn.appId == cleanId) conn.copy(status = statusStr, lastError = errorText) else conn
                    }
                    cur.copy(
                        marketplace = cur.marketplace.copy(connections = updatedConns),
                        toastBanner = if (needsReauth) "连接器 $cleanId 需要重新授权" else "连接器 $cleanId 状态：$statusStr",
                    )
                }
                val chatIdForCard = targetChatId ?: state.value.activeChatId?.toLongOrNull() ?: 0L
                if (needsReauth && chatIdForCard > 0L) {
                    val cardPayload = JSONObject()
                        .put("connectionId", cleanId)
                        .put("status", statusStr)
                        .put("needsReauth", true)
                        .put("refreshTokenPreserved", resp.optBoolean("refreshTokenPreserved", true))
                    resp.optNullableString("reauthUrl")?.let { cardPayload.put("reauthUrl", it) }
                    resp.optNullableString("reauth_url")?.let { cardPayload.put("reauthUrl", it) }
                    errorText?.let { cardPayload.put("reason", it) }
                    upsertLocalCard(
                        chatId = chatIdForCard,
                        cardKind = "ConnectorAction",
                        payloadJson = cardPayload,
                        cardId = "connector-reauth-$cleanId",
                        status = "AwaitingUser",
                    )
                }
            }.onFailure { err ->
                onBanner(sanitizeError("诊断连接器失败：${err.message ?: "未知错误"}"))
            }
        }
    }

    fun reconnectMarketplaceConnection(
        connectionId: String,
        authCode: String? = null,
        credential: String? = null,
        targetChatId: Long? = null,
    ) {
        val cleanId = connectionId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("connectionId", cleanId)
            authCode?.takeIf { it.isNotBlank() }?.let { params.put("authCode", it) }
            credential?.takeIf { it.isNotBlank() }?.let { params.put("credential", it) }
            val res = withContext(Dispatchers.IO) {
                rpc("marketplace.reconnectConnection", params)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val statusStr = resp.optNonNullString("status").ifBlank { "connected" }
                val healthy = resp.optBoolean("healthy", statusStr == "connected")
                state.update { cur ->
                    val updatedConns = cur.marketplace.connections.map { conn ->
                        if (conn.appId == cleanId) conn.copy(status = statusStr, lastError = null) else conn
                    }
                    cur.copy(
                        marketplace = cur.marketplace.copy(connections = updatedConns),
                        toastBanner = if (healthy) "连接器 $cleanId 已重新连接" else "连接器 $cleanId 状态：$statusStr",
                    )
                }
                val chatIdForCard = targetChatId ?: state.value.activeChatId?.toLongOrNull() ?: 0L
                if (healthy && chatIdForCard > 0L) {
                    val accountId = resolveAccountId()
                    val listResp = withContext(Dispatchers.IO) {
                        rpc(
                            "localCards.list",
                            JSONObject().put("accountId", accountId).put("chatId", chatIdForCard),
                        ).getOrNull()
                    }
                    if (!generationFence.isCurrent(capturedGen)) return@onSuccess
                    val persistedCards = buildList {
                        val arr = listResp?.optJSONArray("cards") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            AgentPayloadParsers.parseLocalAssistCardJson(obj)?.let(::add)
                        }
                    }
                    if (persistedCards.isNotEmpty()) {
                        state.update { cur ->
                            cur.copy(localCardsByChat = cur.localCardsByChat + (chatIdForCard to persistedCards))
                        }
                    }
                    val cardsToInspect = if (persistedCards.isNotEmpty()) {
                        persistedCards
                    } else {
                        state.value.localCardsByChat[chatIdForCard].orEmpty()
                    }
                    val activeConnectorCards = cardsToInspect.filter { card ->
                        if (card.terminal) return@filter false
                        val matchesId = card.cardId == "connector-reauth-$cleanId" ||
                            card.cardId.startsWith("connector-reauth-${cleanId}_takeover_")
                        val matchesPayload = card.cardKind.equals("ConnectorAction", ignoreCase = true) && runCatching {
                            val p = JSONObject(card.payloadJson)
                            p.optNullableString("connectionId").equals(cleanId, ignoreCase = true) ||
                                p.optNullableString("connection_id").equals(cleanId, ignoreCase = true)
                        }.getOrDefault(false)
                        matchesId || matchesPayload
                    }
                    activeConnectorCards.forEach { card ->
                        updateLocalCardStatus(
                            chatId = chatIdForCard,
                            cardId = card.cardId,
                            status = "completed",
                            accountId = accountId,
                        )
                    }
                }
            }.onFailure { err ->
                onBanner(sanitizeError("重连连接器失败：${err.message ?: "未知错误"}"))
            }
        }
    }

    // ------------------------------------------------------------------------
    // Routine-Run Steer Refusal Guard (E08)
    // ------------------------------------------------------------------------

    fun steerQueuedMessage(chatId: String, queuedId: String): Boolean {
        val cur = state.value
        val list = cur.queuedMessagesByChat[chatId].orEmpty()
        val item = list.firstOrNull { it.id == queuedId } ?: return false
        val chat = cur.chats.firstOrNull { it.id == chatId }
        val turnKind = chat?.activeTurnKind?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val isRoutineRun = turnKind == "routine-run" || turnKind == "routine" ||
            chat?.botExecutionState?.trim()?.lowercase(Locale.ROOT) == "routine_running"
        if (isRoutineRun) {
            val isZh = !isEnglishLanguage(cur.uiLanguage)
            state.update { st ->
                val updated = st.queuedMessagesByChat[chatId].orEmpty().map { q ->
                    if (q.id == queuedId) {
                        q.copy(steerRefused = true, steerRefusedReason = "routine-run")
                    } else q
                }
                st.copy(
                    queuedMessagesByChat = st.queuedMessagesByChat + (chatId to updated),
                    toastBanner = if (isZh) "未插入 · 定时任务执行中 (Routine run)" else "Not steered · Routine run",
                )
            }
            return false
        }
        state.update { st ->
            val remaining = st.queuedMessagesByChat[chatId].orEmpty().filterNot { it.id == queuedId }
            val nextMap = if (remaining.isEmpty()) st.queuedMessagesByChat - chatId else st.queuedMessagesByChat + (chatId to remaining)
            st.copy(queuedMessagesByChat = nextMap)
        }
        sendMessage(chatId, item.text)
        return true
    }

    fun moveQueuedMessageUp(chatId: String, itemId: String) {
        state.update { cur ->
            val list = cur.queuedMessagesByChat[chatId].orEmpty().toMutableList()
            val idx = list.indexOfFirst { it.id == itemId }
            if (idx <= 0) return@update cur
            val item = list.removeAt(idx)
            list.add(idx - 1, item)
            cur.copy(queuedMessagesByChat = cur.queuedMessagesByChat + (chatId to list))
        }
    }

    fun clearQueuedMessages(chatId: String) {
        state.update { cur ->
            if (!cur.queuedMessagesByChat.containsKey(chatId)) return@update cur
            val isZh = !isEnglishLanguage(cur.uiLanguage)
            cur.copy(
                queuedMessagesByChat = cur.queuedMessagesByChat - chatId,
                toastBanner = if (isZh) "已清空待发送队列" else "Cleared message queue",
            )
        }
    }

    fun runQueuedMessageNow(chatId: String, itemId: String): Boolean {
        val cur = state.value
        val item = cur.queuedMessagesByChat[chatId]?.firstOrNull { it.id == itemId } ?: return false
        val chat = cur.chats.firstOrNull { it.id == chatId }
        val exec = chat?.botExecutionState?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val isIdle = exec.isEmpty() || exec in setOf("idle", "sleeping", "active_sleep", "waiting", "watching")
        if (isIdle) {
            state.update { st ->
                val remaining = st.queuedMessagesByChat[chatId].orEmpty().filterNot { it.id == itemId }
                val nextMap = if (remaining.isEmpty()) st.queuedMessagesByChat - chatId else st.queuedMessagesByChat + (chatId to remaining)
                st.copy(queuedMessagesByChat = nextMap)
            }
            sendMessage(chatId, item.text)
            return true
        }
        return steerQueuedMessage(chatId, itemId)
    }

    // ------------------------------------------------------------------------
    // Non-Destructive In-Chat Search (R9, F11, STATIC-INCHAT-SEARCH-01)
    // ------------------------------------------------------------------------

    fun setInChatSearch(active: Boolean, query: String = "") {
        val convId = state.value.activeChatId
        val matches = if (active && query.isNotBlank() && convId != null) {
            computeInChatMatches(state.value.messagesByChat[convId].orEmpty(), query)
        } else {
            emptyList()
        }
        val nextSearch = InChatSearchState(
            active = active,
            query = if (active) query else "",
            matchedMessageIds = matches,
            activeMatchIndex = if (matches.isNotEmpty()) matches.lastIndex else 0,
        )
        state.update {
            it.copy(
                inChatSearchActive = nextSearch.active,
                inChatSearchQuery = nextSearch.query,
                inChatSearchState = nextSearch,
            )
        }
    }

    fun nextInChatSearchMatch() {
        state.update { cur ->
            val next = cur.inChatSearchState.nextMatch()
            cur.copy(inChatSearchState = next)
        }
    }

    fun prevInChatSearchMatch() {
        state.update { cur ->
            val prev = cur.inChatSearchState.prevMatch()
            cur.copy(inChatSearchState = prev)
        }
    }

    fun computeInChatMatches(messages: List<TelegramMessageItem>, query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return messages.filter { msg ->
            msg.text.contains(q, ignoreCase = true) ||
                msg.senderName.contains(q, ignoreCase = true) ||
                (msg.mediaFileName?.contains(q, ignoreCase = true) == true) ||
                (msg.mediaCaption?.contains(q, ignoreCase = true) == true)
        }.map { it.id }
    }

    // ------------------------------------------------------------------------
    // Honest Server-Backed E2EE Prekeys & Full Secret Chat Lifecycle (R3, ZS-7)
    // ------------------------------------------------------------------------

    fun isSecretChatCleartextBlocked(chatId: String): String? {
        val chat = state.value.chats.firstOrNull { it.id == chatId } ?: return null
        if (!chat.isSecretChat && chat.kind != ConversationKind.SECRET) return null
        if (chat.secretChatState.equals("destroyed", ignoreCase = true)) {
            return "Secret chat destroyed — messages scrubbed"
        }
        return "E2EE_PLAINTEXT_FORBIDDEN"
    }

    fun isSecretChatDestroyed(chatId: String): Boolean {
        val chat = state.value.chats.firstOrNull { it.id == chatId }
        if (chat?.secretChatState.equals("destroyed", ignoreCase = true)) return true
        val res = rpc("e2ee.isDestroyed", JSONObject().put("chatId", chatId)).getOrNull()
        return res?.optBoolean("destroyed", false) == true
    }

    fun refreshE2eeStatus() {
        val capturedGen = generationFence.currentGeneration
        if (!state.value.isAuthenticated) {
            state.update {
                it.copy(
                    e2eeStatus = E2eeCapabilityState(
                        checked = true,
                        supported = false,
                        available = false,
                        serverBacked = false,
                        status = "unauthenticated",
                        reason = "需登录支持 E2EE 预密钥的服务器",
                    ),
                )
            }
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("telegram.server.e2eeStatus", JSONObject())
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val supported = resp.optBoolean("supported", false) && resp.optBoolean("serverBacked", false)
                val available = resp.optBoolean("available", supported)
                state.update {
                    it.copy(
                        e2eeStatus = E2eeCapabilityState(
                            checked = true,
                            supported = supported,
                            available = available,
                            serverBacked = resp.optBoolean("serverBacked", false),
                            localDeviceInitialized = resp.optBoolean("localDeviceInitialized", false),
                            status = resp.optNonNullString("status", if (supported) "supported" else "unsupported_by_server"),
                            reason = resp.optNullableString("reason"),
                        ),
                    )
                }
            }.onFailure { err ->
                state.update {
                    it.copy(
                        e2eeStatus = E2eeCapabilityState(
                            checked = true,
                            supported = false,
                            available = false,
                            serverBacked = false,
                            status = "error",
                            reason = sanitizeError(err.message ?: "E2EE status check failed"),
                        ),
                    )
                }
            }
        }
    }

    fun publishE2eePrekeys() {
        val capturedGen = generationFence.currentGeneration
        if (!state.value.isAuthenticated) {
            onBanner("E2EE_UNAVAILABLE：需登录服务器后发布设备预密钥")
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                rpc("telegram.server.publishPrekeys", JSONObject())
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                refreshE2eeStatus()
                onBanner("已向服务器发布 E2EE 设备预密钥包")
            }.onFailure { err ->
                onBanner(sanitizeError("发布 E2EE 预密钥失败：${err.message ?: "E2EE_UNSUPPORTED_BY_SERVER"}"))
            }
        }
    }

    fun createSecretChat(peerName: String) {
        val cleanPeer = peerName.trim().ifBlank { return }
        if (!state.value.isAuthenticated) {
            state.update {
                it.copy(
                    e2eeStatus = E2eeCapabilityState(
                        checked = true,
                        supported = false,
                        available = false,
                        serverBacked = false,
                        status = "unauthenticated",
                        reason = "E2EE_UNAVAILABLE: 需登录支持 E2EE 预密钥的服务器",
                    ),
                    toastBanner = "无法离线创建加密聊天：需登录支持 E2EE 预密钥的服务器",
                )
            }
            return
        }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val statusRes = withContext(Dispatchers.IO) {
                rpc("telegram.server.e2eeStatus", JSONObject())
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val statusObj = statusRes.getOrNull()
            val serverSupported = statusObj?.optBoolean("supported", false) == true &&
                statusObj.optBoolean("serverBacked", false)
            if (!serverSupported) {
                val reason = statusObj?.optNullableString("reason")
                    ?: statusRes.exceptionOrNull()?.message
                    ?: "E2EE_UNSUPPORTED_BY_SERVER"
                state.update {
                    it.copy(
                        e2eeStatus = E2eeCapabilityState(
                            checked = true,
                            supported = false,
                            available = false,
                            serverBacked = false,
                            status = "unsupported_by_server",
                            reason = reason,
                        ),
                        toastBanner = "服务器暂不支持端到端加密聊天 ($reason)",
                    )
                }
                return@launch
            }

            val peerUserId = cleanPeer.toLongOrNull()
                ?: state.value.serverContacts.firstOrNull {
                    it.username.equals(cleanPeer.trimStart('@'), ignoreCase = true) ||
                        it.displayName.equals(cleanPeer, ignoreCase = true)
                }?.userId
            val initParams = JSONObject()
                .put("peerUserId", peerUserId?.toString() ?: cleanPeer)
                .put("fetchPeerPrekeys", true)
            val initRes = withContext(Dispatchers.IO) {
                rpc("telegram.server.initSecretChat", initParams)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            initRes.onSuccess { resp ->
                if (!resp.optBoolean("serverBacked", false) || resp.optBoolean("localSimulation", false)) {
                    onBanner("服务器未确认真实 E2EE 通道，已拒绝本地模拟")
                    return@onSuccess
                }
                val actualChatId = resp.optLong("chat_id", resp.optLong("chatId", 0L))
                    .takeIf { it > 0L }?.toString()
                    ?: resp.optNullableString("chat_id")
                    ?: resp.optNullableString("chatId")
                    ?: "secret-${UUID.randomUUID().toString().take(8)}"
                val fpObj = resp.optJSONObject("safetyFingerprint")
                val hexFp = fpObj?.optNullableString("key_sha256_hex")
                    ?: fpObj?.optNullableString("hex_fingerprint")
                    ?: fpObj?.optNullableString("keySha256Hex")
                    ?: resp.optNullableString("key_fingerprint")
                    ?: ""
                val emojiDisplay = fpObj?.optNullableString("emoji_display")
                    ?: fpObj?.optNullableString("emojiDisplay")
                    ?: ""
                val initialState = resp.optNullableString("state")?.lowercase(Locale.ROOT) ?: "active"
                val ttl = resp.optInt("ttl_seconds", 86_400).coerceAtLeast(0)
                val now = System.currentTimeMillis()
                val secretChat = TelegramChatItem(
                    id = actualChatId,
                    title = "🔒 $cleanPeer",
                    subtitle = "端到端加密聊天 · X3DH Server Prekeys",
                    preview = emojiDisplay.ifBlank { "服务端 E2EE 密钥协商已完成" },
                    time = nowTimeLabel(now),
                    kind = ConversationKind.SECRET,
                    isSecretChat = true,
                    secretFingerprintSeed = hexFp.ifBlank { actualChatId },
                    secretChatState = initialState,
                    secretChatFingerprint = hexFp.ifBlank { null },
                    noForwards = true,
                    ttlSeconds = ttl,
                    online = false,
                    lastMessageAtMs = now,
                )
                val initMsg = TelegramMessageItem(
                    id = "msg-sec-$actualChatId",
                    conversationId = actualChatId,
                    senderId = "system",
                    senderName = "E2EE 安全引擎",
                    text = "🔐 已通过服务器预密钥建立端到端加密通道\n安全校验表情：$emojiDisplay",
                    outgoing = false,
                    time = nowTimeLabel(now),
                    timestampMs = now,
                    deliveryState = "sent",
                    ttlSeconds = ttl,
                )
                state.update { current ->
                    current.copy(
                        chats = (listOf(secretChat) + current.chats.filterNot { it.id == actualChatId }).sortedWith(
                            compareByDescending<TelegramChatItem> { it.isPinned }.thenByDescending { it.lastMessageAtMs },
                        ),
                        messagesByChat = current.messagesByChat + (actualChatId to listOf(initMsg)),
                        subScreen = TelegramSubScreen.CHAT,
                        activeChatId = actualChatId,
                        e2eeStatus = E2eeCapabilityState(
                            checked = true,
                            supported = true,
                            available = true,
                            serverBacked = true,
                            localDeviceInitialized = true,
                            status = "supported",
                        ),
                    )
                }
            }.onFailure { err ->
                val safeErr = withContext(Dispatchers.IO) { sanitizeError(err.message ?: "E2EE_UNSUPPORTED_BY_SERVER") }
                onBanner("建立加密聊天失败：$safeErr")
            }
        }
    }

    fun acceptSecretChat(chatId: String) {
        val cleanId = chatId.trim().ifBlank { return }
        if (!state.value.isAuthenticated) {
            onBanner("E2EE_UNAVAILABLE: 需登录服务器后接受加密聊天")
            return
        }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("chatId", cleanId.toLongOrNull() ?: cleanId)
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.acceptSecretChat", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                applySecretChatRecord(cleanId, resp, defaultState = "active")
                onBanner("已接受端到端加密聊天")
            }.onFailure { err ->
                onBanner(sanitizeError("接受加密聊天失败：${err.message ?: "网络异常"}"))
            }
        }
    }

    fun rekeySecretChat(chatId: String) {
        val cleanId = chatId.trim().ifBlank { return }
        if (!state.value.isAuthenticated) {
            onBanner("E2EE_UNAVAILABLE: 需登录服务器后轮换会话密钥")
            return
        }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("chatId", cleanId.toLongOrNull() ?: cleanId)
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.rekeySecretChat", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                applySecretChatRecord(cleanId, resp, defaultState = "rekeyed")
                onBanner("端到端加密会话密钥已轮换 (Rekeyed)")
            }.onFailure { err ->
                onBanner(sanitizeError("轮换加密会话密钥失败：${err.message ?: "网络异常"}"))
            }
        }
    }

    fun destroySecretChat(chatId: String) {
        val cleanId = chatId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("chatId", cleanId.toLongOrNull() ?: cleanId)
            val res = withContext(Dispatchers.IO) {
                val remote = if (state.value.isAuthenticated) {
                    rpc("telegram.server.destroySecretChat", params)
                } else {
                    Result.success(JSONObject().put("destroyed", true))
                }
                rpc("e2ee.markDestroyed", JSONObject().put("chatId", cleanId))
                remote
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                applyDestroyedSecretChatTombstone(cleanId)
            }.onFailure { err ->
                // Even if server returns already-destroyed/404, fail closed locally when tombstone was recorded
                val msg = err.message.orEmpty()
                if (msg.contains("destroyed", ignoreCase = true) || msg.contains("404")) {
                    applyDestroyedSecretChatTombstone(cleanId)
                } else {
                    onBanner(sanitizeError("销毁加密聊天失败：${msg.ifBlank { "网络异常" }}"))
                }
            }
        }
    }

    fun refreshSecretChat(chatId: String) {
        val cleanId = chatId.trim().ifBlank { return }
        if (!state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val params = JSONObject().put("chatId", cleanId.toLongOrNull() ?: cleanId)
            val res = withContext(Dispatchers.IO) { rpc("telegram.server.getSecretChat", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                applySecretChatRecord(cleanId, resp, defaultState = "active")
            }
        }
    }

    fun handleSecretChatUpdatedWs(
        chatId: String,
        stateStr: String,
        keyFingerprint: String? = null,
        ttlSeconds: Int? = null,
    ) {
        val cleanState = stateStr.trim().lowercase(Locale.ROOT)
        if (cleanState == "destroyed") {
            scope.launch(Dispatchers.IO) {
                rpc("e2ee.markDestroyed", JSONObject().put("chatId", chatId))
            }
            applyDestroyedSecretChatTombstone(chatId)
            return
        }
        state.update { cur ->
            cur.copy(
                chats = cur.chats.map { c ->
                    if (c.id == chatId) {
                        c.copy(
                            isSecretChat = true,
                            noForwards = true,
                            secretChatState = cleanState.ifBlank { c.secretChatState ?: "active" },
                            secretChatFingerprint = keyFingerprint?.takeIf { it.isNotBlank() } ?: c.secretChatFingerprint,
                            secretFingerprintSeed = keyFingerprint?.takeIf { it.isNotBlank() } ?: c.secretFingerprintSeed,
                            ttlSeconds = ttlSeconds ?: c.ttlSeconds,
                        )
                    } else c
                },
            )
        }
    }

    private fun applySecretChatRecord(chatId: String, resp: JSONObject, defaultState: String) {
        val secretObj = resp.optJSONObject("secret_chat") ?: resp.optJSONObject("secretChat") ?: resp
        val st = secretObj.optNullableString("state")?.lowercase(Locale.ROOT) ?: defaultState
        val fp = secretObj.optNullableString("key_fingerprint")
            ?: secretObj.optNullableString("keyFingerprint")
            ?: secretObj.optJSONObject("safetyFingerprint")?.optNullableString("key_sha256_hex")
        val ttl = secretObj.optInt("ttl_seconds", -1).takeIf { it >= 0 }
        handleSecretChatUpdatedWs(chatId, st, fp, ttl)
    }

    private fun applyDestroyedSecretChatTombstone(chatId: String) {
        val now = System.currentTimeMillis()
        val tombstoneText = "Secret chat destroyed — messages scrubbed"
        val tombstoneMsg = TelegramMessageItem(
            id = "tombstone-sec-$chatId",
            conversationId = chatId,
            senderId = "system",
            senderName = "E2EE",
            text = tombstoneText,
            contentType = "service",
            outgoing = false,
            time = nowTimeLabel(now),
            timestampMs = now,
            deliveryState = "sent",
        )
        state.update { cur ->
            cur.copy(
                chats = cur.chats.map { c ->
                    if (c.id == chatId) {
                        c.copy(
                            isSecretChat = true,
                            noForwards = true,
                            secretChatState = "destroyed",
                            draftText = "",
                            preview = tombstoneText,
                            subtitle = tombstoneText,
                        )
                    } else c
                },
                messagesByChat = cur.messagesByChat + (chatId to listOf(tombstoneMsg)),
                editTarget = cur.editTarget?.takeUnless { it.conversationId == chatId },
                replyTarget = cur.replyTarget?.takeUnless { it.conversationId == chatId },
                secretChatDialogChatId = cur.secretChatDialogChatId?.takeUnless { it == chatId },
                toastBanner = tombstoneText,
            )
        }
    }
}
