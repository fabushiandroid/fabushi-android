package com.ombhrum.fabushi

import android.webkit.JavascriptInterface
import androidx.compose.runtime.Immutable
import com.ombhrum.fabushi.telegram.FappPermissionDiffPrompt
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Offline `.fapp` Mini-App Host (`bhrumom/gpui-fabushi` v2.5.0, Spec `R7` / `AC-7`).
 *
 * Implements:
 * - [FabushiAppManifestV1] validation & safe `.fapp` ZIP archive inspection (zero path traversal)
 * - [FabushiFappPermissionDiffGate] fail-closed capability approval gate on install/upgrade
 * - [FabushiFappHostBridge] (`fabushi.host.v1` JSON-RPC bridge, strictly obeying `AND-GD-01..05`)
 * - [MiniAppUiSchemaV2] L1 declarative UI schema parser
 */

@Immutable
data class FabushiAppManifestV1(
    val schemaVersion: Int = 1,
    val appId: String,
    val name: String,
    val version: String,
    val description: String = "",
    val publisher: String = "Fabushi",
    val category: String = "general",
    val entryPoint: String = "index.html",
    val uiSchemaFile: String? = null,
    val permissions: List<String> = emptyList(),
    val capabilities: List<String> = emptyList(),
    val signatureEd25519: String? = null,
    val minHostVersion: String? = null,
    val sha256: String? = null,
)

@Immutable
data class MiniAppUiNode(
    val id: String,
    val kind: String, // "section" | "text" | "stat" | "button" | "badge" | "list" | "input"
    val label: String = "",
    val value: String = "",
    val action: String? = null,
    val children: List<MiniAppUiNode> = emptyList(),
)

@Immutable
data class MiniAppUiSchemaV2(
    val schemaVersion: Int = 2,
    val appId: String,
    val title: String,
    val subtitle: String = "",
    val nodes: List<MiniAppUiNode> = emptyList(),
)

data class InspectedFappPackage(
    val manifest: FabushiAppManifestV1,
    val sha256: String,
    val byteSize: Long,
    val uiSchema: MiniAppUiSchemaV2? = null,
    val entryHtml: String? = null,
)

object FabushiFappPermissionDiffGate {
    private val SENSITIVE_PERMISSION_PREFIXES = setOf(
        "storage.",
        "sync.",
        "network.",
        "notifications.",
        "wallet.",
        "payments.",
        "transfer.",
        "device.",
        "contacts.",
        "location.",
        "camera.",
        "microphone.",
    )

    fun computeDiff(
        appId: String,
        appName: String,
        targetVersion: String,
        previousPermissions: Collection<String>,
        requestedPermissions: Collection<String>,
    ): FappPermissionDiffPrompt {
        val prevSet = previousPermissions.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        val reqNormalized = requestedPermissions.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val added = reqNormalized.filter { it.lowercase(Locale.ROOT) !in prevSet }
        return FappPermissionDiffPrompt(
            appId = appId,
            appName = appName,
            targetVersion = targetVersion,
            previousPermissions = previousPermissions.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            requestedPermissions = reqNormalized,
            addedPermissions = added,
        )
    }

    fun requiresUserApproval(diff: FappPermissionDiffPrompt, isFreshInstall: Boolean): Boolean {
        if (diff.addedPermissions.isNotEmpty()) return true
        if (isFreshInstall && diff.requestedPermissions.any { perm ->
                val lower = perm.lowercase(Locale.ROOT)
                SENSITIVE_PERMISSION_PREFIXES.any { lower.startsWith(it) }
            }
        ) {
            return true
        }
        return false
    }
}

object FabushiFappHost {
    const val PROTOCOL_VERSION = "fabushi.host.v1"
    const val FLAGSHIP_GLOBAL_DHARMA_APP_ID = "com.fabushi.global-dharma"
    private const val MAX_ARCHIVE_BYTES = 32L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 512 * 1024
    private const val MAX_ENTRY_HTML_BYTES = 4 * 1024 * 1024

    private val REVERSE_DNS_REGEX = Regex("^[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)+$")
    private val SAFE_VERSION_REGEX = Regex("^[0-9A-Za-z._+-]{1,64}$")

    fun isValidAppId(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length in 3..128 &&
            !trimmed.contains("..") &&
            REVERSE_DNS_REGEX.matches(trimmed)
    }

    fun isValidVersion(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.isNotEmpty() && !trimmed.contains("..") && SAFE_VERSION_REGEX.matches(trimmed)
    }

    fun parseManifestJson(obj: JSONObject): Result<FabushiAppManifestV1> = runCatching {
        val appId = (
            obj.optString("app_id", "").ifBlank {
                obj.optString("appId", "").ifBlank { obj.optString("id", "") }
            }
            ).trim()
        require(isValidAppId(appId)) { "INVALID_FAPP_APP_ID: '$appId'" }

        val version = obj.optString("version", "").trim()
        require(isValidVersion(version)) { "INVALID_FAPP_VERSION: '$version'" }

        val name = obj.optString("name", "").trim()
            .ifBlank { obj.optString("display_name", "").trim() }
            .ifBlank { appId }

        val permissions = readStringList(obj.optJSONArray("permissions"))
        val capabilities = readStringList(obj.optJSONArray("capabilities"))
        val entry = sanitizeRelativeEntryPath(
            obj.optString("entry", "").ifBlank { obj.optString("entry_point", "index.html") },
        ) ?: "index.html"
        val uiSchemaFile = sanitizeRelativeEntryPath(
            obj.optString("ui_schema", "").ifBlank { obj.optString("uiSchema", "") },
        )

        FabushiAppManifestV1(
            schemaVersion = obj.optInt("schema_version", obj.optInt("schemaVersion", 1)).coerceAtLeast(1),
            appId = appId,
            name = name,
            version = version,
            description = obj.optString("description", "").trim(),
            publisher = obj.optString("publisher", obj.optString("author", "Fabushi")).trim().ifBlank { "Fabushi" },
            category = obj.optString("category", "general").trim().ifBlank { "general" },
            entryPoint = entry,
            uiSchemaFile = uiSchemaFile,
            permissions = permissions,
            capabilities = capabilities,
            signatureEd25519 = obj.optString("signature_ed25519", obj.optString("signature", ""))
                .trim().ifBlank { null },
            minHostVersion = obj.optString("min_host_version", obj.optString("minHostVersion", ""))
                .trim().ifBlank { null },
            sha256 = obj.optString("sha256", "").trim().lowercase(Locale.ROOT).ifBlank { null },
        )
    }

    fun parseUiSchemaV2(obj: JSONObject, fallbackAppId: String): MiniAppUiSchemaV2 {
        val appId = obj.optString("app_id", obj.optString("appId", fallbackAppId)).ifBlank { fallbackAppId }
        val title = obj.optString("title", appId).ifBlank { appId }
        val subtitle = obj.optString("subtitle", "")
        val nodesArr = obj.optJSONArray("nodes") ?: obj.optJSONArray("sections") ?: JSONArray()
        return MiniAppUiSchemaV2(
            schemaVersion = obj.optInt("schema_version", obj.optInt("schemaVersion", 2)).coerceAtLeast(1),
            appId = appId,
            title = title,
            subtitle = subtitle,
            nodes = parseUiNodes(nodesArr, depth = 0),
        )
    }

    fun inspectFappArchive(
        localPath: String,
        expectedSha256: String? = null,
    ): Result<InspectedFappPackage> = runCatching {
        val file = File(localPath)
        require(file.isFile && file.length() > 0L) { "FAPP_ARCHIVE_MISSING: $localPath" }
        require(file.length() <= MAX_ARCHIVE_BYTES) { "FAPP_ARCHIVE_TOO_LARGE: ${file.length()} bytes" }

        val rawBytes = file.readBytes()
        val digestHex = sha256Hex(rawBytes)
        val expectedNorm = expectedSha256?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (expectedNorm != null && expectedNorm != digestHex) {
            error("FAPP_SHA256_MISMATCH: expected=$expectedNorm actual=$digestHex")
        }

        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                require(
                    !name.startsWith("/") &&
                        !name.startsWith("\\") &&
                        !name.contains("..") &&
                        !name.contains('\u0000'),
                ) { "FAPP_UNSAFE_ZIP_ENTRY: $name" }
            }

            val manifestEntry = zip.getEntry("manifest.json")
                ?: error("FAPP_MANIFEST_MISSING: archive lacks manifest.json")
            val manifestText = readBoundedZipEntry(zip, manifestEntry.name, MAX_MANIFEST_BYTES)
            val manifestJson = JSONObject(manifestText)
            val manifest = parseManifestJson(manifestJson).getOrThrow().copy(sha256 = digestHex)

            val uiSchemaObj = manifestJson.optJSONObject("ui_schema_v2")
                ?: manifestJson.optJSONObject("uiSchemaV2")
                ?: manifest.uiSchemaFile?.let { uiFile ->
                    zip.getEntry(uiFile)?.let {
                        runCatching { JSONObject(readBoundedZipEntry(zip, it.name, MAX_MANIFEST_BYTES)) }.getOrNull()
                    }
                }
                ?: zip.getEntry("ui.json")?.let {
                    runCatching { JSONObject(readBoundedZipEntry(zip, it.name, MAX_MANIFEST_BYTES)) }.getOrNull()
                }
            val uiSchema = uiSchemaObj?.let { parseUiSchemaV2(it, manifest.appId) }

            val entryHtml = zip.getEntry(manifest.entryPoint)?.let {
                runCatching { readBoundedZipEntry(zip, it.name, MAX_ENTRY_HTML_BYTES) }.getOrNull()
            }

            InspectedFappPackage(
                manifest = manifest,
                sha256 = digestHex,
                byteSize = rawBytes.size.toLong(),
                uiSchema = uiSchema,
                entryHtml = entryHtml,
            )
        }
    }

    /**
     * Generates the non-clobbering `fabushi.host.v1` bootstrap script injected into local `.fapp` WebViews.
     * Never injects filesystem paths, session tokens, private keys, or shell access (`AND-GD-01`).
     */
    fun buildHostBridgeBootstrapScript(
        manifest: FabushiAppManifestV1,
        grantedPermissions: List<String>,
    ): String {
        val safeAppId = JSONObject.quote(manifest.appId)
        val safeVersion = JSONObject.quote(manifest.version)
        val safePerms = JSONArray(grantedPermissions.distinct().sorted()).toString()
            .replace("<", "\\u003c")
        return """
            (function(){
              if(window.__FABUSHI_HOST_V1__&&window.__FABUSHI_HOST_V1__.protocol==='fabushi.host.v1')return;
              let nextId=1;
              const api={
                protocol:'fabushi.host.v1',
                appId:$safeAppId,
                version:$safeVersion,
                permissions:$safePerms,
                call:async function(method,params){
                  if(!window.FabushiFappHostNative||typeof window.FabushiFappHostNative.postMessage!=='function'){
                    throw new Error('FABUSHI_HOST_BRIDGE_UNAVAILABLE');
                  }
                  const req=JSON.stringify({jsonrpc:'2.0',id:nextId++,method:String(method||''),params:params||{}});
                  const raw=window.FabushiFappHostNative.postMessage(req);
                  const parsed=JSON.parse(raw);
                  if(parsed.error){throw new Error((parsed.error.code||-32000)+': '+(parsed.error.message||'Host call failed'));}
                  return parsed.result;
                }
              };
              Object.defineProperty(window,'__FABUSHI_HOST_V1__',{configurable:true,value:api});
              window.dispatchEvent(new CustomEvent('fabushi:host-v1-ready',{detail:{appId:$safeAppId,version:$safeVersion}}));
            })();
        """.trimIndent()
    }

    private fun readBoundedZipEntry(zip: ZipFile, name: String, maxBytes: Int): String {
        val entry = zip.getEntry(name) ?: error("Missing ZIP entry: $name")
        zip.getInputStream(entry).use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) error("FAPP_ENTRY_TOO_LARGE: $name exceeds $maxBytes bytes")
                out.write(buf, 0, n)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun sanitizeRelativeEntryPath(raw: String?): String? {
        val clean = raw?.trim()?.trimStart('/')?.takeIf { it.isNotEmpty() } ?: return null
        if (clean.contains("..") || clean.contains('\\') || clean.contains('\u0000')) return null
        return clean
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) add(item)
            }
        }.distinct()
    }

    private fun parseUiNodes(arr: JSONArray, depth: Int): List<MiniAppUiNode> {
        if (depth > 6) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "node-$depth-$i").ifBlank { "node-$depth-$i" }
                val kind = o.optString("kind", o.optString("type", "text")).trim().lowercase(Locale.ROOT)
                val children = o.optJSONArray("children")?.let { parseUiNodes(it, depth + 1) }.orEmpty()
                add(
                    MiniAppUiNode(
                        id = id,
                        kind = kind,
                        label = o.optString("label", o.optString("title", "")),
                        value = o.optString("value", o.optString("text", "")),
                        action = o.optString("action", "").ifBlank { null },
                        children = children,
                    ),
                )
            }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/**
 * Sandboxed `fabushi.host.v1` JSON-RPC bridge for installed `.fapp` documents.
 *
 * Strictly adheres to `AND-GD-01..05`:
 * - Fails closed when document is inactive/backgrounded/disposed
 * - Enforces granted permission set per app
 * - Exposes zero filesystem paths, credentials, tokens, or shell execution
 */
class FabushiFappHostBridge(
    private val manifest: FabushiAppManifestV1,
    grantedPermissions: Collection<String>,
    private val isDocumentActive: () -> Boolean,
    private val onToast: (String) -> Unit = {},
    private val onSyncRequest: ((appId: String) -> Unit)? = null,
) {
    private val granted = grantedPermissions.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
    private val kvStore = ConcurrentHashMap<String, String>()

    @JavascriptInterface
    fun postMessage(requestJson: String): String {
        val req = runCatching { JSONObject(requestJson) }.getOrNull()
            ?: return jsonRpcError(JSONObject.NULL, -32700, "Parse error")
        val id = req.opt("id") ?: JSONObject.NULL
        val method = req.optString("method", "").trim()
        val params = req.optJSONObject("params") ?: JSONObject()

        if (!isDocumentActive()) {
            return jsonRpcError(id, -32001, "HOST_DOCUMENT_INACTIVE")
        }

        return when (method) {
            "host.info" -> jsonRpcOk(
                id,
                JSONObject()
                    .put("protocol", FabushiFappHost.PROTOCOL_VERSION)
                    .put("platform", "android")
                    .put("hostVersion", BuildConfig.VERSION_NAME)
                    .put("appId", manifest.appId)
                    .put("appVersion", manifest.version),
            )
            "host.capabilities" -> jsonRpcOk(
                id,
                JSONObject()
                    .put("protocol", FabushiFappHost.PROTOCOL_VERSION)
                    .put("permissions", JSONArray(granted.sorted()))
                    .put("capabilities", JSONArray(manifest.capabilities.distinct().sorted())),
            )
            "storage.get" -> {
                if (!hasPermission("storage.read") && !hasPermission("storage.kv")) {
                    return jsonRpcError(id, -32003, "PERMISSION_DENIED: storage.read")
                }
                val key = sanitizeKvKey(params.optString("key", ""))
                    ?: return jsonRpcError(id, -32602, "Invalid storage key")
                jsonRpcOk(id, JSONObject().put("key", key).put("value", kvStore[key] ?: JSONObject.NULL))
            }
            "storage.set" -> {
                if (!hasPermission("storage.write") && !hasPermission("storage.kv")) {
                    return jsonRpcError(id, -32003, "PERMISSION_DENIED: storage.write")
                }
                val key = sanitizeKvKey(params.optString("key", ""))
                    ?: return jsonRpcError(id, -32602, "Invalid storage key")
                val value = params.optString("value", "")
                if (value.length > 65_536) {
                    return jsonRpcError(id, -32602, "Storage value exceeds 64KB limit")
                }
                kvStore[key] = value
                jsonRpcOk(id, JSONObject().put("ok", true).put("key", key))
            }
            "storage.delete" -> {
                if (!hasPermission("storage.write") && !hasPermission("storage.kv")) {
                    return jsonRpcError(id, -32003, "PERMISSION_DENIED: storage.write")
                }
                val key = sanitizeKvKey(params.optString("key", ""))
                    ?: return jsonRpcError(id, -32602, "Invalid storage key")
                kvStore.remove(key)
                jsonRpcOk(id, JSONObject().put("ok", true).put("key", key))
            }
            "sync.trigger" -> {
                if (!hasPermission("sync.write") && !hasPermission("sync.kv")) {
                    return jsonRpcError(id, -32003, "PERMISSION_DENIED: sync.write")
                }
                onSyncRequest?.invoke(manifest.appId)
                jsonRpcOk(id, JSONObject().put("queued", true).put("appId", manifest.appId))
            }
            "ui.toast" -> {
                val text = params.optString("text", "").trim().take(160)
                if (text.isNotEmpty()) onToast(text)
                jsonRpcOk(id, JSONObject().put("shown", text.isNotEmpty()))
            }
            else -> jsonRpcError(id, -32601, "Method not supported or unconfigured: $method")
        }
    }

    private fun hasPermission(name: String): Boolean = name.lowercase(Locale.ROOT) in granted

    private fun sanitizeKvKey(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length > 128) return null
        if (!clean.all { it.isLetterOrDigit() || it in setOf('.', '_', '-', ':') }) return null
        return clean
    }

    private fun jsonRpcOk(id: Any, result: JSONObject): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)
            .toString()

    private fun jsonRpcError(id: Any, code: Int, message: String): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))
            .toString()
}
