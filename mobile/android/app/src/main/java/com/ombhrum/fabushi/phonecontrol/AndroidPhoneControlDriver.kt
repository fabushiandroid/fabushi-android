package com.ombhrum.fabushi.phonecontrol

import android.content.Context
import com.ombhrum.fabushi.model.PhoneCommandResult
import com.ombhrum.fabushi.model.PhoneControlDriverStatus
import org.json.JSONObject

/**
 * Production [PhoneControlDriver] wired directly to `:phone-control`'s headless
 * [PhoneControlExecutor], [AndroidPhoneControlBackend], [PhoneControlStatusHelper],
 * and [RemoteComputerOpPolicy].
 */
class AndroidPhoneControlDriver(
    context: Context,
) : PhoneControlDriver {
    private val appContext = context.applicationContext
    private val backend = AndroidPhoneControlBackend(appContext)
    private val executor = PhoneControlExecutor(backend)

    override fun status(): PhoneControlDriverStatus {
        val st = PhoneControlStatusHelper.query(appContext)
        return PhoneControlDriverStatus(
            accessibilityEnabled = st.accessibilityEnabled,
            serviceConnected = st.serviceConnected,
            androidApiLevel = st.androidApiLevel,
            screenWidth = st.screenWidth,
            screenHeight = st.screenHeight,
            supportedOps = st.supportedOps,
        )
    }

    override fun isReadOnlyOp(opJson: JSONObject): Boolean =
        RemoteComputerOpPolicy.isReadOnlyOp(opJson)

    override fun summarizeOp(opJson: JSONObject): String =
        RemoteComputerOpPolicy.describeOp(opJson, isZh = true)

    override suspend fun execute(opJson: JSONObject): PhoneCommandResult {
        val res = executor.execute(
            commandId = opJson.optString("command_id", "local"),
            nodeId = opJson.optString("node_id", "local"),
            operationJson = opJson,
        )
        return PhoneCommandResult(
            ok = res.ok,
            exitCode = res.exitCode,
            stdout = res.stdout,
            stderr = res.stderr,
            entries = res.entries,
            dataUrl = res.frameDataUrl,
            durationMs = res.durationMs,
        )
    }
}
