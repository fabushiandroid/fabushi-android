package com.ombhrum.fabushi.ui.plugins

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reused directly from Desktop `sdk/mobile/android/src/main/kotlin/com/fabushi/apphost/FabushiDeclarativeUi.kt`
 * (bhrumom/gpui-fabushi@v2.60.2), adapted to `org.json` so zero extra Gradle serialization deps are required.
 */

enum class MiniAppWidgetKind {
    HEADER,
    BADGE,
    METRIC_CARD,
    TEXT,
    TEXT_INPUT,
    SELECT,
    TOGGLE,
    COUNTER,
    LIST_ITEM,
    BUTTON;

    companion object {
        fun parse(raw: String): MiniAppWidgetKind =
            when (raw.trim().lowercase()) {
                "header" -> HEADER
                "badge" -> BADGE
                "metriccard", "metric_card" -> METRIC_CARD
                "text" -> TEXT
                "textinput", "text_input" -> TEXT_INPUT
                "select" -> SELECT
                "toggle" -> TOGGLE
                "counter" -> COUNTER
                "listitem", "list_item" -> LIST_ITEM
                "button" -> BUTTON
                else -> TEXT
            }
    }
}

data class MiniAppThemeParams(
    val bgColor: String = "#ffffff",
    val secondaryBgColor: String = "#f4f5f7",
    val textColor: String = "#111827",
    val hintColor: String = "#6b7280",
    val buttonColor: String = "#2481cc",
    val buttonTextColor: String = "#ffffff",
) {
    companion object {
        fun fromJson(o: JSONObject?): MiniAppThemeParams {
            if (o == null) return MiniAppThemeParams()
            return MiniAppThemeParams(
                bgColor = o.optString("bg_color", "#ffffff").ifBlank { "#ffffff" },
                secondaryBgColor = o.optString("secondary_bg_color", "#f4f5f7").ifBlank { "#f4f5f7" },
                textColor = o.optString("text_color", "#111827").ifBlank { "#111827" },
                hintColor = o.optString("hint_color", "#6b7280").ifBlank { "#6b7280" },
                buttonColor = o.optString("button_color", "#2481cc").ifBlank { "#2481cc" },
                buttonTextColor = o.optString("button_text_color", "#ffffff").ifBlank { "#ffffff" },
            )
        }
    }
}

data class MiniAppActionButton(
    val text: String = "",
    val color: String? = null,
    val textColor: String? = null,
    val isVisible: Boolean = true,
    val isActive: Boolean = true,
    val isProgressVisible: Boolean = false,
    val actionId: String = "",
    val sendsData: Boolean = false,
) {
    companion object {
        fun fromJson(o: JSONObject?): MiniAppActionButton? {
            if (o == null) return null
            return MiniAppActionButton(
                text = o.optString("text", ""),
                color = o.optString("color", "").takeIf { it.isNotBlank() },
                textColor = o.optString("text_color", "").takeIf { it.isNotBlank() },
                isVisible = o.optBoolean("is_visible", true),
                isActive = o.optBoolean("is_active", true),
                isProgressVisible = o.optBoolean("is_progress_visible", false),
                actionId = o.optString("action_id", ""),
                sendsData = o.optBoolean("sends_data", false),
            )
        }
    }
}

data class MiniAppUiWidget(
    val id: String,
    val kind: String = "Text",
    val label: String = "",
    val value: String = "",
    val placeholder: String? = null,
    val subtitle: String? = null,
    val options: List<String> = emptyList(),
    val actionId: String? = null,
    val variant: String? = null,
    val checked: Boolean = false,
    val count: Long = 0,
    val min: Long? = null,
    val max: Long? = null,
    val disabled: Boolean = false,
) {
    val resolvedKind: MiniAppWidgetKind
        get() = MiniAppWidgetKind.parse(kind)

    companion object {
        fun fromJson(o: JSONObject, idx: Int): MiniAppUiWidget {
            val opts = mutableListOf<String>()
            val arr: JSONArray? = o.optJSONArray("options")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(opts::add)
                }
            }
            return MiniAppUiWidget(
                id = o.optString("id", "widget_$idx"),
                kind = o.optString("kind", "Text"),
                label = o.optString("label", ""),
                value = o.optString("value", ""),
                placeholder = o.optString("placeholder", "").takeIf { it.isNotBlank() },
                subtitle = o.optString("subtitle", "").takeIf { it.isNotBlank() },
                options = opts,
                actionId = o.optString("action_id", "").takeIf { it.isNotBlank() },
                variant = o.optString("variant", "").takeIf { it.isNotBlank() },
                checked = o.optBoolean("checked", false),
                count = o.optLong("count", 0L),
                min = if (o.has("min") && !o.isNull("min")) o.optLong("min") else null,
                max = if (o.has("max") && !o.isNull("max")) o.optLong("max") else null,
                disabled = o.optBoolean("disabled", false),
            )
        }
    }
}

data class MiniAppUiSchema(
    val title: String = "",
    val subtitle: String = "",
    val theme: MiniAppThemeParams = MiniAppThemeParams(),
    val widgets: List<MiniAppUiWidget> = emptyList(),
    val mainButton: MiniAppActionButton? = null,
    val secondaryButton: MiniAppActionButton? = null,
    val backButtonVisible: Boolean = false,
    val settingsButtonVisible: Boolean = false,
    val copilotSuggestions: List<String> = emptyList(),
) {
    companion object {
        fun fromJson(o: JSONObject): MiniAppUiSchema {
            val widgets = mutableListOf<MiniAppUiWidget>()
            val wArr = o.optJSONArray("widgets")
            if (wArr != null) {
                for (i in 0 until wArr.length()) {
                    wArr.optJSONObject(i)?.let { widgets += MiniAppUiWidget.fromJson(it, i) }
                }
            }
            val suggestions = mutableListOf<String>()
            val sArr = o.optJSONArray("copilot_suggestions")
            if (sArr != null) {
                for (i in 0 until sArr.length()) {
                    sArr.optString(i).takeIf { it.isNotBlank() }?.let(suggestions::add)
                }
            }
            return MiniAppUiSchema(
                title = o.optString("title", ""),
                subtitle = o.optString("subtitle", ""),
                theme = MiniAppThemeParams.fromJson(o.optJSONObject("theme")),
                widgets = widgets,
                mainButton = MiniAppActionButton.fromJson(o.optJSONObject("main_button")),
                secondaryButton = MiniAppActionButton.fromJson(o.optJSONObject("secondary_button")),
                backButtonVisible = o.optBoolean("back_button_visible", false),
                settingsButtonVisible = o.optBoolean("settings_button_visible", false),
                copilotSuggestions = suggestions,
            )
        }
    }
}

data class FabushiDeclarativeUiAction(
    val widgetId: String,
    val actionId: String,
    val stringValue: String? = null,
    val boolValue: Boolean? = null,
    val intValue: Long? = null,
)

@Composable
fun FabushiDeclarativeUi(
    schema: MiniAppUiSchema,
    onAction: (FabushiDeclarativeUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = parseHexColor(schema.theme.bgColor, Color.White)
    val secondaryBg = parseHexColor(schema.theme.secondaryBgColor, Color(0xFFF4F5F7))
    val textColor = parseHexColor(schema.theme.textColor, Color(0xFF111827))
    val hintColor = parseHexColor(schema.theme.hintColor, Color(0xFF6B7280))
    val btnColor = parseHexColor(schema.theme.buttonColor, Color(0xFF2481CC))
    val btnTextColor = parseHexColor(schema.theme.buttonTextColor, Color.White)

    val textState = remember(schema) {
        mutableStateMapOf<String, String>().apply {
            schema.widgets.forEach { put(it.id, it.value) }
        }
    }
    val selectState = remember(schema) {
        mutableStateMapOf<String, String>().apply {
            schema.widgets.forEach { put(it.id, it.value.ifEmpty { it.options.firstOrNull().orEmpty() }) }
        }
    }
    val toggleState = remember(schema) {
        mutableStateMapOf<String, Boolean>().apply {
            schema.widgets.forEach { put(it.id, it.checked) }
        }
    }
    val counterState = remember(schema) {
        mutableStateMapOf<String, Long>().apply {
            schema.widgets.forEach { put(it.id, it.count) }
        }
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (schema.title.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = schema.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                    )
                    if (schema.subtitle.isNotEmpty()) {
                        Text(
                            text = schema.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = hintColor,
                        )
                    }
                }
            }

            schema.widgets.forEach { widget ->
                when (widget.resolvedKind) {
                    MiniAppWidgetKind.HEADER -> {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = widget.label,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                            )
                            widget.subtitle?.takeIf { it.isNotEmpty() }?.let { sub ->
                                Text(text = sub, style = MaterialTheme.typography.labelMedium, color = hintColor)
                            }
                        }
                    }

                    MiniAppWidgetKind.BADGE -> {
                        val accent = badgeAccentColor(widget.variant)
                        Surface(
                            color = accent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = widget.label,
                                color = accent,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    MiniAppWidgetKind.METRIC_CARD -> {
                        Surface(
                            color = secondaryBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(text = widget.label, style = MaterialTheme.typography.labelMedium, color = hintColor)
                                Text(
                                    text = widget.value.ifEmpty { widget.count.toString() },
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = textColor,
                                )
                                widget.subtitle?.takeIf { it.isNotEmpty() }?.let { sub ->
                                    Text(text = sub, style = MaterialTheme.typography.bodySmall, color = hintColor)
                                }
                            }
                        }
                    }

                    MiniAppWidgetKind.TEXT -> {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (widget.label.isNotEmpty()) {
                                Text(
                                    text = widget.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = hintColor,
                                )
                            }
                            Text(text = widget.value, style = MaterialTheme.typography.bodyMedium, color = textColor)
                        }
                    }

                    MiniAppWidgetKind.TEXT_INPUT -> {
                        val current = textState[widget.id] ?: widget.value
                        OutlinedTextField(
                            value = current,
                            onValueChange = { next ->
                                textState[widget.id] = next
                                onAction(
                                    FabushiDeclarativeUiAction(
                                        widgetId = widget.id,
                                        actionId = widget.actionId ?: "text_change",
                                        stringValue = next,
                                    ),
                                )
                            },
                            label = if (widget.label.isNotEmpty()) ({ Text(widget.label) }) else null,
                            placeholder = widget.placeholder?.let { ph -> { Text(ph) } },
                            enabled = !widget.disabled,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    MiniAppWidgetKind.SELECT -> {
                        var expanded by remember(widget.id) { mutableStateOf(false) }
                        val selected = selectState[widget.id] ?: widget.value
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(text = widget.label, style = MaterialTheme.typography.bodyMedium, color = textColor)
                            Box {
                                OutlinedButton(
                                    onClick = { expanded = true },
                                    enabled = !widget.disabled,
                                ) {
                                    Text(selected.ifEmpty { "选择" })
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    widget.options.forEach { opt ->
                                        DropdownMenuItem(
                                            text = { Text(opt) },
                                            onClick = {
                                                expanded = false
                                                selectState[widget.id] = opt
                                                onAction(
                                                    FabushiDeclarativeUiAction(
                                                        widgetId = widget.id,
                                                        actionId = widget.actionId ?: "select_change",
                                                        stringValue = opt,
                                                    ),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    MiniAppWidgetKind.TOGGLE -> {
                        val checked = toggleState[widget.id] ?: widget.checked
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = widget.label, style = MaterialTheme.typography.bodyMedium, color = textColor)
                                widget.subtitle?.takeIf { it.isNotEmpty() }?.let { sub ->
                                    Text(text = sub, style = MaterialTheme.typography.bodySmall, color = hintColor)
                                }
                            }
                            Switch(
                                checked = checked,
                                enabled = !widget.disabled,
                                onCheckedChange = { next ->
                                    toggleState[widget.id] = next
                                    onAction(
                                        FabushiDeclarativeUiAction(
                                            widgetId = widget.id,
                                            actionId = widget.actionId ?: "toggle_change",
                                            boolValue = next,
                                        ),
                                    )
                                },
                            )
                        }
                    }

                    MiniAppWidgetKind.COUNTER -> {
                        val current = counterState[widget.id] ?: widget.count
                        val minVal = widget.min ?: Long.MIN_VALUE
                        val maxVal = widget.max ?: Long.MAX_VALUE
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(text = widget.label, style = MaterialTheme.typography.bodyMedium, color = textColor)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    onClick = {
                                        val next = (current - 1).coerceIn(minVal, maxVal)
                                        counterState[widget.id] = next
                                        onAction(
                                            FabushiDeclarativeUiAction(
                                                widgetId = widget.id,
                                                actionId = widget.actionId ?: "counter_change",
                                                intValue = next,
                                            ),
                                        )
                                    },
                                    enabled = !widget.disabled && current > minVal,
                                ) { Text("−") }
                                Text(
                                    text = current.toString(),
                                    fontWeight = FontWeight.Bold,
                                    color = textColor,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                                OutlinedButton(
                                    onClick = {
                                        val next = (current + 1).coerceIn(minVal, maxVal)
                                        counterState[widget.id] = next
                                        onAction(
                                            FabushiDeclarativeUiAction(
                                                widgetId = widget.id,
                                                actionId = widget.actionId ?: "counter_change",
                                                intValue = next,
                                            ),
                                        )
                                    },
                                    enabled = !widget.disabled && current < maxVal,
                                ) { Text("+") }
                            }
                        }
                    }

                    MiniAppWidgetKind.LIST_ITEM -> {
                        Surface(
                            color = secondaryBg,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !widget.disabled) {
                                    onAction(
                                        FabushiDeclarativeUiAction(
                                            widgetId = widget.id,
                                            actionId = widget.actionId ?: "list_item_tap",
                                            stringValue = widget.value,
                                        ),
                                    )
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = widget.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = textColor,
                                    )
                                    widget.subtitle?.takeIf { it.isNotEmpty() }?.let { sub ->
                                        Text(text = sub, style = MaterialTheme.typography.bodySmall, color = hintColor)
                                    }
                                }
                                if (widget.value.isNotEmpty()) {
                                    Text(
                                        text = widget.value,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = hintColor,
                                    )
                                }
                            }
                        }
                    }

                    MiniAppWidgetKind.BUTTON -> {
                        val container = when (widget.variant?.lowercase()) {
                            "danger" -> Color(0xFFDC2626)
                            "secondary" -> secondaryBg
                            "ghost" -> Color.Transparent
                            else -> btnColor
                        }
                        val content = when (widget.variant?.lowercase()) {
                            "secondary", "ghost" -> textColor
                            else -> btnTextColor
                        }
                        Button(
                            onClick = {
                                onAction(
                                    FabushiDeclarativeUiAction(
                                        widgetId = widget.id,
                                        actionId = widget.actionId ?: widget.id,
                                    ),
                                )
                            },
                            enabled = !widget.disabled,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = container,
                                contentColor = content,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(widget.label, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (schema.copilotSuggestions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    schema.copilotSuggestions.forEach { suggestion ->
                        AssistChip(
                            onClick = {
                                onAction(
                                    FabushiDeclarativeUiAction(
                                        widgetId = "copilot_suggestion",
                                        actionId = "copilot_prompt",
                                        stringValue = suggestion,
                                    ),
                                )
                            },
                            label = { Text(suggestion) },
                        )
                    }
                }
            }

            val showSec = schema.secondaryButton?.isVisible == true
            val showMain = schema.mainButton?.isVisible == true
            if (showSec || showMain) {
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (showSec) {
                        val sec = schema.secondaryButton!!
                        ActionFooterButton(
                            button = sec,
                            widgetId = "secondary_button",
                            defaultBg = secondaryBg,
                            defaultFg = textColor,
                            onAction = onAction,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (showMain) {
                        val main = schema.mainButton!!
                        ActionFooterButton(
                            button = main,
                            widgetId = "main_button",
                            defaultBg = btnColor,
                            defaultFg = btnTextColor,
                            onAction = onAction,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionFooterButton(
    button: MiniAppActionButton,
    widgetId: String,
    defaultBg: Color,
    defaultFg: Color,
    onAction: (FabushiDeclarativeUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = button.color?.let { parseHexColor(it, defaultBg) } ?: defaultBg
    val fg = button.textColor?.let { parseHexColor(it, defaultFg) } ?: defaultFg
    Button(
        onClick = {
            onAction(
                FabushiDeclarativeUiAction(
                    widgetId = widgetId,
                    actionId = button.actionId.ifEmpty { widgetId },
                ),
            )
        },
        enabled = button.isActive,
        colors = ButtonDefaults.buttonColors(containerColor = bg, contentColor = fg),
        modifier = modifier,
    ) {
        if (button.isProgressVisible) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = fg)
            Spacer(Modifier.width(6.dp))
        }
        Text(button.text, fontWeight = FontWeight.SemiBold)
    }
}

private fun badgeAccentColor(variant: String?): Color =
    when (variant?.lowercase()) {
        "success" -> Color(0xFF16A34A)
        "warning" -> Color(0xFFD97706)
        "danger", "error" -> Color(0xFFDC2626)
        else -> Color(0xFF2563EB)
    }

private fun parseHexColor(raw: String, fallback: Color): Color {
    val cleaned = raw.trim().removePrefix("#")
    return try {
        when (cleaned.length) {
            6 -> Color((0xFF000000L or cleaned.toLong(16)).toInt())
            8 -> Color(cleaned.toLong(16).toInt())
            else -> fallback
        }
    } catch (_: Throwable) {
        fallback
    }
}
