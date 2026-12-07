package com.ombhrum.fabushi.e2e.v260

import com.ombhrum.fabushi.MarketplacePlugin
import com.ombhrum.fabushi.MiniAppToolContract
import com.ombhrum.fabushi.e2e.harness.E2eViewModelFixture
import com.ombhrum.fabushi.e2e.harness.MockGpuiTelegramServer
import com.ombhrum.fabushi.mika.TelegramMikaChannelBridge
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.settings.AesGcmKeyCipher
import com.wangzan101.mika.settings.ProviderStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.KeyGenerator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

// ============================================================================
// 1. Android ART libcore JSONObject / JSONArray Null-Coercion Emulator (G6)
// ============================================================================

/**
 * Emulates Android ART `libcore` `JSONObject.optString(key)` behavior where an explicit JSON
 * `null` returns the literal string `"null"` (unlike JVM `org.json:20240303`, which returns `""`).
 * Wraps nested objects and arrays recursively so deep payloads also enforce ART null safety.
 */
internal class ArtEmulatingJSONObject(source: String) : JSONObject(source) {
    constructor(obj: JSONObject) : this(obj.toString())

    override fun optString(name: String?): String = optString(name, "")

    override fun optString(name: String?, fallback: String): String {
        if (name == null || !has(name)) return fallback
        return if (isNull(name)) "null" else super.optString(name, fallback)
    }

    override fun optJSONObject(name: String?): JSONObject? {
        if (name == null || !has(name) || isNull(name)) return null
        val child = super.optJSONObject(name) ?: return null
        return ArtEmulatingJSONObject(child.toString())
    }

    override fun optJSONArray(name: String?): JSONArray? {
        if (name == null || !has(name) || isNull(name)) return null
        val child = super.optJSONArray(name) ?: return null
        return ArtEmulatingJSONArray(child.toString())
    }
}

internal class ArtEmulatingJSONArray(source: String) : JSONArray(source) {
    override fun optString(index: Int): String = optString(index, "")

    override fun optString(index: Int, fallback: String): String {
        if (index < 0 || index >= length()) return fallback
        return if (isNull(index)) "null" else super.optString(index, fallback)
    }

    override fun optJSONObject(index: Int): JSONObject? {
        if (index < 0 || index >= length() || isNull(index)) return null
        val child = super.optJSONObject(index) ?: return null
        return ArtEmulatingJSONObject(child.toString())
    }

    override fun optJSONArray(index: Int): JSONArray? {
        if (index < 0 || index >= length() || isNull(index)) return null
        val child = super.optJSONArray(index) ?: return null
        return ArtEmulatingJSONArray(child.toString())
    }
}

// ============================================================================
// 2. Pure-JVM Mika Phone-Control Bridge Fixture (G13, A02)
// ============================================================================

internal class PureJvmMikaFixture(prefix: String = "fabushi-v260-mika-") : AutoCloseable {
    val tempDir: File = Files.createTempDirectory(prefix).toFile()
    private val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val store: ProviderStore = ProviderStore(
        dir = tempDir,
        cipher = AesGcmKeyCipher { aesKey },
        userAgent = "FabushiE2e/2.7.0",
    )
    val mikaApp: MikaApp = object : MikaApp() {
        override fun getFilesDir(): File = tempDir
        override val providers: ProviderStore = store
    }
    val bridge: TelegramMikaChannelBridge = TelegramMikaChannelBridge(mikaApp)

    override fun close() {
        try {
            bridge.close()
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

// ============================================================================
// 3. Additive v2.7.0 Routes on MockGpuiTelegramServer (via extraRouteHandler)
// ============================================================================

internal class V260ExtraRoutesState {
    val likedRkeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val repostedRkeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val bookmarkedRkeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val followedActors: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val blockedRkeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val blockedActors: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val threadsByRkey: ConcurrentHashMap<String, JSONObject> = ConcurrentHashMap()
    val profilesByActor: ConcurrentHashMap<String, JSONObject> = ConcurrentHashMap()
    val lists: CopyOnWriteArrayList<JSONObject> = CopyOnWriteArrayList()
    val reportedSignals: CopyOnWriteArrayList<JSONObject> = CopyOnWriteArrayList()
    val leaderboardsByItemId: ConcurrentHashMap<String, JSONArray> = ConcurrentHashMap()
    val reviewsByItemId: ConcurrentHashMap<String, MutableList<JSONObject>> = ConcurrentHashMap()
    val unpublishedCreationIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val updatedCreations: ConcurrentHashMap<String, JSONObject> = ConcurrentHashMap()
    val likeCountByRkey: ConcurrentHashMap<String, AtomicInteger> = ConcurrentHashMap()
    val repostCountByRkey: ConcurrentHashMap<String, AtomicInteger> = ConcurrentHashMap()
}

internal fun MockGpuiTelegramServer.installV260Routes(
    state: V260ExtraRoutesState = V260ExtraRoutesState(),
): V260ExtraRoutesState {
    fun decodeSeg(raw: String): String = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    this.extraRouteHandler = { req, _ ->
        val method = req.method
        val path = req.path
        val body = req.bodyJsonOrNull() ?: JSONObject()

        when {
            // Community Lists
            method == "GET" && path == "/api/v1/community/lists" -> {
                val arr = JSONArray()
                if (state.lists.isEmpty()) {
                    arr.put(
                        JSONObject()
                            .put("id", "list-builders")
                            .put("uri", "at://did:plc:fabushi/app.bsky.graph.list/builders")
                            .put("name", "AI Builders")
                            .put("purpose", "curatelist")
                            .put("memberCount", 12),
                    )
                } else {
                    state.lists.forEach { arr.put(it) }
                }
                MockGpuiTelegramServer.HttpResult.json(JSONObject().put("lists", arr))
            }

            // Community Thread (primary /posts/{rkey} & fallback /posts/thread?uri=...)
            method == "GET" && (path == "/api/v1/community/posts/thread" || (path.startsWith("/api/v1/community/posts/") && !path.removePrefix("/api/v1/community/posts/").contains('/'))) -> {
                val rkey = if (path == "/api/v1/community/posts/thread") {
                    req.queryParam("uri").orEmpty().substringAfterLast('/')
                } else {
                    decodeSeg(path.removePrefix("/api/v1/community/posts/"))
                }
                val thread = state.threadsByRkey[rkey] ?: JSONObject()
                    .put(
                        "post",
                        JSONObject()
                            .put("id", rkey)
                            .put("uri", "at://did:plc:fabushi/app.bsky.feed.post/$rkey")
                            .put("author", JSONObject().put("handle", "alice.bsky.social").put("displayName", "Alice"))
                            .put("text", "Thread root $rkey"),
                    )
                    .put(
                        "replies",
                        JSONArray().put(
                            JSONObject()
                                .put("id", "${rkey}_r1")
                                .put("uri", "at://did:plc:bob/app.bsky.feed.post/${rkey}_r1")
                                .put("author", JSONObject().put("handle", "bob.bsky.social").put("displayName", "Bob"))
                                .put("text", "Reply to $rkey"),
                        ),
                    )
                MockGpuiTelegramServer.HttpResult.json(thread)
            }

            // Community Like toggle (path param or fallback)
            method == "POST" && (path == "/api/v1/community/posts/like" || (path.startsWith("/api/v1/community/posts/") && path.endsWith("/like"))) -> {
                val rkey = if (path == "/api/v1/community/posts/like") {
                    body.optString("uri").substringAfterLast('/').ifBlank { body.optString("post_id") }
                } else {
                    decodeSeg(path.removePrefix("/api/v1/community/posts/").removeSuffix("/like"))
                }
                if (rkey in state.blockedRkeys) {
                    MockGpuiTelegramServer.HttpResult.error(403, "blocked", "Cannot interact with a blocked user")
                } else {
                    val nowLiked = if (rkey in state.likedRkeys) {
                        state.likedRkeys.remove(rkey)
                        false
                    } else {
                        state.likedRkeys.add(rkey)
                        true
                    }
                    val counter = state.likeCountByRkey.computeIfAbsent(rkey) { AtomicInteger(0) }
                    val count = if (nowLiked) counter.incrementAndGet() else counter.decrementAndGet().coerceAtLeast(0)
                    MockGpuiTelegramServer.HttpResult.json(
                        JSONObject().put("liked", nowLiked).put("likeCount", count),
                    )
                }
            }

            // Community Repost toggle
            method == "POST" && (path == "/api/v1/community/posts/repost" || (path.startsWith("/api/v1/community/posts/") && path.endsWith("/repost"))) -> {
                val rkey = if (path == "/api/v1/community/posts/repost") {
                    body.optString("uri").substringAfterLast('/').ifBlank { body.optString("post_id") }
                } else {
                    decodeSeg(path.removePrefix("/api/v1/community/posts/").removeSuffix("/repost"))
                }
                if (rkey in state.blockedRkeys) {
                    MockGpuiTelegramServer.HttpResult.error(403, "blocked", "Cannot interact with a blocked user")
                } else {
                    val nowReposted = if (rkey in state.repostedRkeys) {
                        state.repostedRkeys.remove(rkey)
                        false
                    } else {
                        state.repostedRkeys.add(rkey)
                        true
                    }
                    val counter = state.repostCountByRkey.computeIfAbsent(rkey) { AtomicInteger(0) }
                    val count = if (nowReposted) counter.incrementAndGet() else counter.decrementAndGet().coerceAtLeast(0)
                    MockGpuiTelegramServer.HttpResult.json(
                        JSONObject().put("reposted", nowReposted).put("repostCount", count),
                    )
                }
            }

            // Community Bookmark toggle
            method == "POST" && (path == "/api/v1/community/posts/bookmark" || (path.startsWith("/api/v1/community/posts/") && path.endsWith("/bookmark"))) -> {
                val rkey = if (path == "/api/v1/community/posts/bookmark") {
                    body.optString("uri").substringAfterLast('/').ifBlank { body.optString("post_id") }
                } else {
                    decodeSeg(path.removePrefix("/api/v1/community/posts/").removeSuffix("/bookmark"))
                }
                val nowBookmarked = if (rkey in state.bookmarkedRkeys) {
                    state.bookmarkedRkeys.remove(rkey)
                    false
                } else {
                    state.bookmarkedRkeys.add(rkey)
                    true
                }
                MockGpuiTelegramServer.HttpResult.json(JSONObject().put("bookmarked", nowBookmarked))
            }

            // Community Actor Profile
            method == "GET" && (path == "/api/v1/community/profile" || (path.startsWith("/api/v1/community/actors/") && !path.endsWith("/follow"))) -> {
                val actor = if (path == "/api/v1/community/profile") {
                    req.queryParam("actor").orEmpty()
                } else {
                    decodeSeg(path.removePrefix("/api/v1/community/actors/"))
                }
                val prof = state.profilesByActor[actor] ?: JSONObject()
                    .put("did", "did:plc:${actor.substringBefore('.')}")
                    .put("handle", actor)
                    .put("displayName", actor.substringBefore('.').replaceFirstChar { it.uppercase() })
                    .put("followersCount", 128)
                    .put("followsCount", 42)
                    .put("postsCount", 19)
                    .put("following", actor in state.followedActors)
                MockGpuiTelegramServer.HttpResult.json(prof)
            }

            // Community Actor Follow / Unfollow
            (method == "POST" || method == "DELETE") && (path == "/api/v1/community/follow" || (path.startsWith("/api/v1/community/actors/") && path.endsWith("/follow"))) -> {
                val actor = if (path == "/api/v1/community/follow") {
                    body.optString("actor", body.optString("actor_id"))
                } else {
                    decodeSeg(path.removePrefix("/api/v1/community/actors/").removeSuffix("/follow"))
                }
                if (actor in state.blockedActors) {
                    MockGpuiTelegramServer.HttpResult.error(403, "blocked", "Cannot interact with a blocked user")
                } else {
                    val wantFollow = if (method == "DELETE") false else body.optBoolean("follow", true)
                    if (wantFollow) state.followedActors.add(actor) else state.followedActors.remove(actor)
                    MockGpuiTelegramServer.HttpResult.json(JSONObject().put("following", wantFollow))
                }
            }

            // Community Moderation Report Signals
            method == "POST" && path in setOf("/api/v1/community/signals", "/api/v1/community/moderation/report", "/api/v1/community/mod/report") -> {
                state.reportedSignals.add(body)
                MockGpuiTelegramServer.HttpResult.json(
                    JSONObject().put("reported", true).put("signalId", "sig-${state.reportedSignals.size}"),
                    201,
                )
            }

            // Community Delete Post fallback
            method == "DELETE" && path.startsWith("/api/v1/community/posts/") -> {
                MockGpuiTelegramServer.HttpResult.json(JSONObject().put("deleted", true))
            }

            // Content Hub Leaderboard
            method == "GET" && path.startsWith("/api/v1/catalog/") && path.endsWith("/leaderboard") -> {
                val itemId = decodeSeg(path.removePrefix("/api/v1/catalog/").removeSuffix("/leaderboard"))
                val entries = state.leaderboardsByItemId[itemId] ?: JSONArray()
                    .put(JSONObject().put("rank", 1).put("displayName", "Alice").put("score", 9800L).put("handle", "alice"))
                    .put(JSONObject().put("rank", 2).put("displayName", "Bob").put("score", 8500L).put("handle", "bob"))
                MockGpuiTelegramServer.HttpResult.json(JSONObject().put("entries", entries))
            }

            // Content Hub Submit Review
            method == "POST" && path.startsWith("/api/v1/catalog/") && path.endsWith("/reviews") -> {
                val itemId = decodeSeg(path.removePrefix("/api/v1/catalog/").removeSuffix("/reviews"))
                state.reviewsByItemId.computeIfAbsent(itemId) { CopyOnWriteArrayList() }.add(body)
                MockGpuiTelegramServer.HttpResult.json(
                    JSONObject().put("reviewId", "rev-${itemId}-1").put("rating", body.optInt("rating", 5)),
                    201,
                )
            }

            // Creations Update & Unpublish
            (method == "PUT" || method == "PATCH") && path.startsWith("/api/v1/creations/") -> {
                val cid = decodeSeg(path.removePrefix("/api/v1/creations/"))
                val updated = JSONObject(body.toString()).put("id", cid).put("revision", body.optInt("expected_revision", 1) + 1)
                state.updatedCreations[cid] = updated
                MockGpuiTelegramServer.HttpResult.json(JSONObject().put("creation", updated).put("id", cid))
            }

            method == "POST" && path.startsWith("/api/v1/creations/") && path.endsWith("/unpublish") -> {
                val cid = decodeSeg(path.removePrefix("/api/v1/creations/").removeSuffix("/unpublish"))
                state.unpublishedCreationIds.add(cid)
                MockGpuiTelegramServer.HttpResult.json(JSONObject().put("id", cid).put("status", "draft").put("unpublished", true))
            }

            else -> null
        }
    }
    return state
}

// ============================================================================
// 4. Disk Forensics, WS Frames & MiniApp Contract Builders
// ============================================================================

internal fun readAllRawDatabaseBytes(fixture: E2eViewModelFixture): ByteArray {
    val out = ByteArrayOutputStream()
    var sqliteFound = false
    fixture.app.rootDir.walkTopDown().forEach { file ->
        if (file.isFile && file.name.contains(".sqlite3")) {
            sqliteFound = true
            out.write(file.readBytes())
        }
    }
    assertTrue(
        "Expected at least one .sqlite3 file under ${fixture.app.rootDir}",
        sqliteFound,
    )
    return out.toByteArray()
}

private fun containsSubsequence(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty()) return false
    outer@ for (i in 0..(haystack.size - needle.size)) {
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) continue@outer
        }
        return true
    }
    return false
}

internal fun assertNoPlaintextSecretsOnDisk(fixture: E2eViewModelFixture, vararg secrets: String) {
    val dbBytes = readAllRawDatabaseBytes(fixture)
    val prefsDump = fixture.app.telegramPrefs().all.toString()
    for (secret in secrets) {
        assertTrue("Secret needle must not be blank", secret.isNotBlank())
        assertFalse(
            "Plaintext secret '$secret' leaked in SQLite/WAL/SHM bytes!",
            containsSubsequence(dbBytes, secret.toByteArray(Charsets.UTF_8)),
        )
        assertFalse(
            "Plaintext secret '$secret' leaked in SharedPreferences!",
            prefsDump.contains(secret),
        )
    }
}

internal fun wsUpdateFrame(eventType: String, data: JSONObject): String =
    JSONObject()
        .put("type", "Update")
        .put(
            "payload",
            JSONObject()
                .put("type", eventType)
                .put("data", data),
        )
        .toString()

internal fun canonicalGlobalDandelionPlugin(extraTools: List<MiniAppToolContract> = emptyList()): MarketplacePlugin =
    MarketplacePlugin(
        pluginId = "global-dharma",
        displayName = "全球法布施",
        description = "Global Dandelion MiniApp WebMCP plugin",
        latestVersion = "2.7.0",
        tools = listOf(
            MiniAppToolContract("compat.packetInspect", "Inspect packet", "none", "Inspect Packet", """{"type":"object"}"""),
            MiniAppToolContract("config.check", "Check config", "none", "Check Config", """{"type":"object"}"""),
            MiniAppToolContract("diagnostics.status", "Diagnostics status", "none", "Diagnostics", """{"type":"object"}"""),
            MiniAppToolContract("hotspot.plan", "Hotspot plan", "confirm", "Hotspot Plan", """{"type":"object"}"""),
            MiniAppToolContract("offline.capabilities", "Offline capabilities", "none", "Capabilities", """{"type":"object"}"""),
            MiniAppToolContract("platform.time", "Platform time", "none", "Time", """{"type":"object"}"""),
            MiniAppToolContract("scan.metadata", "Scan metadata", "none", "Scan", """{"type":"object"}"""),
            MiniAppToolContract("selection.pick", "Selection pick", "none", "Pick", """{"type":"object"}"""),
            MiniAppToolContract("state.inspect", "Inspect state", "none", "State", """{"type":"object"}"""),
            MiniAppToolContract("transfer.send", "Send transfer", "confirm", "Send Transfer", """{"type":"object"}"""),
            MiniAppToolContract("update.check", "Check updates", "none", "Update Check", """{"type":"object"}"""),
        ) + extraTools,
    )

// ============================================================================
// 5. Layer-4 Python Verifier Runner & Synthetic Binary Helpers (FA10)
// ============================================================================

internal data class PythonVerifierRun(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

internal fun repoRootDir(): File {
    var cur = File(System.getProperty("user.dir") ?: ".").absoluteFile
    repeat(8) {
        if (File(cur, "scripts/verify_v260_opaque_e2e.py").isFile) {
            return cur
        }
        cur = cur.parentFile ?: return@repeat
    }
    throw IllegalStateException("Could not locate repository root containing scripts/verify_v260_opaque_e2e.py")
}

internal fun runPythonVerifier(vararg args: String, workDir: File = repoRootDir()): PythonVerifierRun {
    val script = File(repoRootDir(), "scripts/verify_v260_opaque_e2e.py")
    val cmd = listOf("python3", "-B", script.absolutePath) + args.toList()
    val proc = ProcessBuilder(cmd)
        .directory(workDir)
        .start()
    val stdoutBuf = ByteArrayOutputStream()
    val stderrBuf = ByteArrayOutputStream()
    val tOut = Thread { proc.inputStream.copyTo(stdoutBuf) }.apply { start() }
    val tErr = Thread { proc.errorStream.copyTo(stderrBuf) }.apply { start() }
    val finished = proc.waitFor(90, TimeUnit.SECONDS)
    if (!finished) {
        proc.destroyForcibly()
        throw AssertionError("verify_v260_opaque_e2e.py timed out for args=${args.toList()}")
    }
    tOut.join(5_000)
    tErr.join(5_000)
    return PythonVerifierRun(
        exitCode = proc.exitValue(),
        stdout = stdoutBuf.toString(Charsets.UTF_8.name()),
        stderr = stderrBuf.toString(Charsets.UTF_8.name()),
    )
}

/**
 * Single cached invocation of `python3 -B scripts/verify_v260_opaque_e2e.py --mode=static --json`
 * so multiple FA01/FA03/FA04/FA05/FA06/FA09/FA10 tests assert real Layer-4 checks in O(1).
 */
internal val cachedStaticVerifierRun: PythonVerifierRun by lazy {
    runPythonVerifier("--mode=static", "--json")
}

internal val cachedStaticVerifierJson: JSONObject by lazy {
    val run = cachedStaticVerifierRun
    assertEquals(
        "Expected verify_v260_opaque_e2e.py --mode=static --json exit 0, stderr=${run.stderr}\nstdout=${run.stdout}",
        0,
        run.exitCode,
    )
    JSONObject(run.stdout)
}

internal fun assertStaticCheckPassed(checkId: String) {
    val checks = cachedStaticVerifierJson.getJSONArray("checks")
    for (i in 0 until checks.length()) {
        val item = checks.getJSONObject(i)
        if (item.getString("id") == checkId) {
            assertEquals(
                "Static check $checkId expected PASS, detail=${item.optString("detail")}",
                "PASS",
                item.getString("status"),
            )
            return
        }
    }
    throw AssertionError("Static check '$checkId' not found in verifier output!")
}

internal fun withTempSyntheticDir(prefix: String, block: (File) -> Unit) {
    val dir = Files.createTempDirectory(prefix).toFile()
    try {
        block(dir)
    } finally {
        dir.deleteRecursively()
    }
}

/**
 * Synthesizes a minimal valid 64-bit little-endian ELF binary with 1 `PT_LOAD` program header
 * for real Layer-4 binary verifier probes (`T2-FA10-02`..`T2-FA10-04`).
 */
internal fun buildSyntheticElf64(
    eType: Int = 3, // ET_DYN=3, ET_EXEC=2, ET_REL=1
    eMachine: Int = 183, // EM_AARCH64=183, EM_X86_64=62
    pAlign: Long = 0x4000L, // 16KB
    eiClass: Int = 2, // ELFCLASS64=2, ELFCLASS32=1
    eiData: Int = 1, // ELFDATA2LSB=1, ELFDATA2MSB=2
    phNum: Int = 1,
): ByteArray {
    val buf = ByteBuffer.allocate(64 + phNum * 56).order(ByteOrder.LITTLE_ENDIAN)
    // e_ident (16 bytes)
    buf.put(0x7F.toByte()).put('E'.code.toByte()).put('L'.code.toByte()).put('F'.code.toByte())
    buf.put(eiClass.toByte()).put(eiData.toByte()).put(1.toByte()).put(0.toByte())
    repeat(8) { buf.put(0.toByte()) }
    buf.putShort(eType.toShort()) // e_type
    buf.putShort(eMachine.toShort()) // e_machine
    buf.putInt(1) // e_version
    buf.putLong(0L) // e_entry
    buf.putLong(64L) // e_phoff
    buf.putLong(0L) // e_shoff
    buf.putInt(0) // e_flags
    buf.putShort(64) // e_ehsize
    buf.putShort(56) // e_phentsize
    buf.putShort(phNum.toShort()) // e_phnum
    buf.putShort(0) // e_shentsize
    buf.putShort(0) // e_shnum
    buf.putShort(0) // e_shstrndx
    repeat(phNum) {
        buf.putInt(1) // p_type = PT_LOAD
        buf.putInt(5) // p_flags = PF_R | PF_X
        buf.putLong(0L) // p_offset
        buf.putLong(0L) // p_vaddr
        buf.putLong(0L) // p_paddr
        buf.putLong(64L) // p_filesz
        buf.putLong(64L) // p_memsz
        buf.putLong(pAlign) // p_align
    }
    return buf.array()
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * Builds a minimal valid synthetic APK archive matching all binary invariants checked by
 * `scripts/verify_v260_opaque_e2e.py --mode=apk`, with toggleable corruption hooks for negative probes.
 */
internal fun writeSyntheticApk(
    targetFile: File,
    rootfsStored: Boolean = true,
    rootfsBytes: ByteArray = byteArrayOf(0xFD.toByte(), '7'.code.toByte(), 'z'.code.toByte(), 'X'.code.toByte(), 'Z'.code.toByte(), 0x00, 0x01, 0x02),
    manifestBytes: ByteArray = byteArrayOf(0x03, 0x00, 0x08, 0x00, 0x20, 0x00, 0x00, 0x00),
    includeDex: Boolean = true,
    includeX86HostSo: Boolean = true,
    arm64HostElf: ByteArray = buildSyntheticElf64(eType = 3, eMachine = 183, pAlign = 0x4000L),
    x86HostElf: ByteArray = buildSyntheticElf64(eType = 3, eMachine = 62, pAlign = 0x4000L),
    prootLoaderElf: ByteArray = buildSyntheticElf64(eType = 2, eMachine = 183, pAlign = 0x4000L),
) {
    val entries = linkedMapOf<String, Pair<ByteArray, Boolean>>(
        "AndroidManifest.xml" to (manifestBytes to false),
        "lib/arm64-v8a/libmahayana_app_host.so" to (arm64HostElf to false),
        "lib/arm64-v8a/libmikarun.so" to (buildSyntheticElf64(eType = 3, eMachine = 183, pAlign = 0x4000L) to false),
        "lib/arm64-v8a/libproot.so" to (buildSyntheticElf64(eType = 3, eMachine = 183, pAlign = 0x4000L) to false),
        "lib/arm64-v8a/libproot_loader.so" to (prootLoaderElf to false),
        "assets/runtime/rootfs.tar.xz" to (rootfsBytes to rootfsStored),
        "assets/runtime/packages.json" to ("""{"alpine":"3.20"}""".toByteArray(Charsets.UTF_8) to false),
    )
    if (includeDex) {
        entries["classes.dex"] = (byteArrayOf('d'.code.toByte(), 'e'.code.toByte(), 'x'.code.toByte(), '\n'.code.toByte(), '0'.code.toByte(), '3'.code.toByte(), '9'.code.toByte(), 0) to false)
    }
    if (includeX86HostSo) {
        entries["lib/x86_64/libmahayana_app_host.so"] = (x86HostElf to false)
    }

    ZipOutputStream(targetFile.outputStream()).use { zos ->
        entries.forEach { (name, pair) ->
            val (data, stored) = pair
            val entry = ZipEntry(name)
            if (stored) {
                entry.method = ZipEntry.STORED
                entry.size = data.size.toLong()
                entry.compressedSize = data.size.toLong()
                val crc = CRC32().apply { update(data) }
                entry.crc = crc.value
            }
            zos.putNextEntry(entry)
            zos.write(data)
            zos.closeEntry()
        }
    }
}

internal fun writeSyntheticReleaseBundle(
    dir: File,
    tag: String = "v2.7.0",
    version: String = "2.7.0",
    versionCode: Int = 20700,
    repository: String = "fabushiandroid/fabushi-android",
    apkMutator: (variant: String, file: File) -> Unit = { _, f -> writeSyntheticApk(f) },
    manifestMutator: (JSONObject) -> Unit = {},
    crlfChecksums: Boolean = false,
) {
    val variants = listOf("githubRelease", "release", "debug")
    val files = linkedMapOf<String, File>()
    for (v in variants) {
        val name = "Fabushi-Telegram-Mika-$tag-$v.apk"
        val f = File(dir, name)
        apkMutator(v, f)
        files[name] = f
    }
    val primaryName = "Fabushi-Telegram-Mika-$tag-githubRelease.apk"
    val primaryBytes = files[primaryName]!!.readBytes()
    val manifest = JSONObject()
        .put("schemaVersion", 1)
        .put("repository", repository)
        .put("tag", tag)
        .put("version", version)
        .put("versionCode", versionCode)
        .put("apk", primaryName)
        .put("sha256", sha256Hex(primaryBytes))
        .put("size", primaryBytes.size)
    manifestMutator(manifest)
    val manifestFile = File(dir, "fabushi-android-update.json")
    manifestFile.writeText(manifest.toString(2) + "\n", Charsets.UTF_8)
    files["fabushi-android-update.json"] = manifestFile

    val sep = if (crlfChecksums) "\r\n" else "\n"
    val sumsContent = files.entries.sortedBy { it.key }.joinToString("") { (name, f) ->
        "${sha256Hex(f.readBytes())}  $name$sep"
    }
    File(dir, "SHA256SUMS").writeBytes(sumsContent.toByteArray(Charsets.UTF_8))
}
