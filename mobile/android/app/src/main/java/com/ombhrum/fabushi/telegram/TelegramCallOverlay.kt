package com.ombhrum.fabushi.telegram

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ============================================================================
// 1. E2EE Secret Chat Full Lifecycle & Key Fingerprint Dialog (R3)
// ============================================================================

@Composable
fun TelegramSecretChatDialog(
    chat: TelegramChatItem?,
    onVerify: (String) -> Unit,
    onDismiss: () -> Unit,
    onAccept: (String) -> Unit = {},
    onRekey: (String) -> Unit = {},
    onDestroy: (String) -> Unit = {},
    onRefresh: (String) -> Unit = {},
) {
    if (chat == null) return
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val isEn = strings.isEnglish
    var confirmDestroy by remember(chat.id) { mutableStateOf(false) }

    val fingerprintSeed = chat.secretChatFingerprint?.takeIf { it.isNotBlank() } ?: chat.secretFingerprintSeed
    val fp = remember(fingerprintSeed) {
        CallsEmojiFingerprint.deriveSecretChatIdenticon(fingerprintSeed)
    }
    val cellPalette = listOf(
        Color(0xFFE3F2FD),
        Color(0xFF64B5F6),
        Color(0xFF1E88E5),
        Color(0xFF0D47A1),
    )
    val stateNorm = chat.secretChatState?.trim()?.lowercase() ?: "active"
    val isPending = stateNorm == "pending"
    val isDestroyed = stateNorm == "destroyed"
    val stateTint = when (stateNorm) {
        "destroyed" -> palette.destructiveRed
        "pending" -> palette.warningTextColor
        "rekeyed" -> palette.primaryAccent
        else -> palette.secretGreen
    }
    val stateLabel = when (stateNorm) {
        "pending" -> if (isEn) "Pending Handshake" else "等待接受握手"
        "rekeyed" -> if (isEn) "Rekeyed · Active" else "已轮换密钥 · 活跃"
        "destroyed" -> if (isEn) "Destroyed · Scrubbed" else "已销毁 · 本地已擦除"
        else -> if (isEn) "Active E2EE" else "端到端加密已建立"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.modalBg,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        modifier = Modifier.testTag("telegram-secret-chat-dialog"),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TelegramIcon(TelegramGlyph.SECRET_SHIELD, tint = stateTint, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isEn) "Secret Chat Security" else "端到端加密密钥与生命周期",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(onClick = { onRefresh(chat.id) }) {
                    Text(if (isEn) "Sync" else "刷新", color = palette.primaryAccent, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                // State & Confidentiality Pill Row
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = stateTint.copy(alpha = 0.14f),
                        modifier = Modifier.testTag("secret-chat-state-badge"),
                    ) {
                        Text(
                            text = stateLabel,
                            color = stateTint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    if (chat.ttlSeconds > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.inputBg,
                        ) {
                            Text(
                                text = "TTL ${chat.ttlSeconds}s",
                                color = palette.secondaryText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (chat.noForwards || chat.isSecretChat) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.inputBg,
                        ) {
                            Text(
                                text = "NoForwards",
                                color = palette.secondaryText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                if (isDestroyed) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.destructiveRed.copy(alpha = 0.12f),
                        border = BorderStroke(0.6.dp, palette.destructiveRed.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("secret-chat-dialog-destroyed-banner"),
                    ) {
                        Text(
                            text = if (isEn) {
                                "This secret chat has been permanently destroyed. Ratchet keys and cached plaintext messages have been scrubbed; sending, editing, and forwarding remain locked."
                            } else {
                                "此秘密聊天已永久销毁。本地双棘轮密钥与明文消息缓存均已擦除，发送、编辑与转发已永久锁定。"
                            },
                            color = palette.destructiveRed,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                } else {
                    Canvas(
                        modifier = Modifier
                            .size(136.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, palette.borderColor, RoundedCornerShape(14.dp)),
                    ) {
                        val cellW = size.width / 8f
                        val cellH = size.height / 8f
                        for (r in 0 until 8) {
                            for (c in 0 until 8) {
                                val v = fp.cells8x8[r * 8 + c].coerceIn(0, 3)
                                drawRect(
                                    color = cellPalette[v],
                                    topLeft = Offset(c * cellW, r * cellH),
                                    size = Size(cellW + 0.5f, cellH + 0.5f),
                                )
                            }
                        }
                    }
                    Text(fp.emojis4.joinToString("   "), fontSize = 26.sp)
                    Text(
                        text = chat.secretChatFingerprint?.takeIf { it.isNotBlank() } ?: fp.hexBlocks,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = palette.secondaryText,
                    )
                    Text(
                        text = fp.protocolSummary,
                        fontSize = 12.sp,
                        color = palette.secretGreen,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Lifecycle Controls: Accept / Rekey / Destroy
                if (!isDestroyed) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isPending) {
                            Button(
                                onClick = { onAccept(chat.id) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.secretGreen,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("secret-chat-accept-button"),
                            ) {
                                Text(if (isEn) "Accept" else "接受加密", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onRekey(chat.id) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("secret-chat-rekey-button"),
                            ) {
                                Text(if (isEn) "Rekey" else "轮换密钥", color = palette.primaryAccent, fontSize = 12.sp)
                            }
                        }
                        if (!confirmDestroy) {
                            OutlinedButton(
                                onClick = { confirmDestroy = true },
                                border = BorderStroke(0.8.dp, palette.destructiveRed.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("secret-chat-destroy-button"),
                            ) {
                                Text(if (isEn) "Destroy" else "销毁会话", color = palette.destructiveRed, fontSize = 12.sp)
                            }
                        } else {
                            Button(
                                onClick = {
                                    confirmDestroy = false
                                    onDestroy(chat.id)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.destructiveRed,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("secret-chat-confirm-destroy-button"),
                            ) {
                                Text(if (isEn) "Confirm Destroy" else "确认永久销毁", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!isDestroyed) {
                Button(
                    onClick = { onVerify(chat.id) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryAccent,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        if (chat.secretVerified) {
                            if (isEn) "Verified" else "已核验一致"
                        } else {
                            if (isEn) "Mark Verified" else "标记为已核验"
                        },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Close" else "关闭", color = palette.topBarActionColor)
            }
        },
    )
}

// ============================================================================
// 4. Apple iOS Local 4-Digit Passcode (Rust Argon2id) & Biometric Lock Screen
// ============================================================================

@Composable
fun TelegramPasscodeScreen(
    errorMessage: String?,
    biometricEnabled: Boolean,
    onVerifyPin: suspend (String) -> Boolean,
    onBiometricSuccess: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enteredPin by remember { mutableStateOf("") }
    var verifying by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.insetGroupedCanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("telegram-passcode-screen"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(28.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(palette.primaryAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                TelegramIcon(TelegramGlyph.LOCK_CLOSED, tint = palette.primaryAccent, size = 30.dp)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = if (strings.isEnglish) "Enter Passcode" else "输入应用锁密码",
                color = palette.primaryText,
                style = TelegramTypography.navTitle,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = when {
                    verifying -> if (strings.isEnglish) "Verifying passcode…" else "正在校验密码…"
                    errorMessage != null -> errorMessage
                    strings.isEnglish -> "Unlock messages, TON wallet, and remote controls"
                    else -> "解锁消息、TON 钱包与远程控制权限"
                },
                color = if (!verifying && errorMessage != null) palette.destructiveRed else palette.secondaryText,
                fontSize = 13.5.sp,
            )

            Spacer(Modifier.height(26.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                repeat(4) { index ->
                    val filled = index < enteredPin.length
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (filled) palette.primaryAccent else Color.Transparent)
                            .border(1.75.dp, palette.primaryAccent, CircleShape),
                    )
                }
            }

            Spacer(Modifier.height(34.dp))

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf(if (strings.isEnglish) "Bio" else "生物", "0", "⌫"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        row.forEach { key ->
                            val isBio = key == "生物" || key == "Bio"
                            val isDigit = key.length == 1 && key[0].isDigit()
                            Surface(
                                shape = CircleShape,
                                color = if (isDigit) palette.insetCardBg else Color.Transparent,
                                shadowElevation = if (isDigit && !palette.isDark) 1.dp else 0.dp,
                                modifier = Modifier
                                    .size(74.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = !verifying) {
                                        if (verifying) return@clickable
                                        when {
                                            key == "⌫" -> if (enteredPin.isNotEmpty()) enteredPin = enteredPin.dropLast(1)
                                            isBio -> if (biometricEnabled) promptNativeBiometric(context, onBiometricSuccess)
                                            else -> if (enteredPin.length < 4) {
                                                val next = enteredPin + key
                                                enteredPin = next
                                                if (next.length == 4) {
                                                    verifying = true
                                                    scope.launch {
                                                        val ok = try {
                                                            onVerifyPin(next)
                                                        } catch (ce: CancellationException) {
                                                            throw ce
                                                        } catch (_: Throwable) {
                                                            false
                                                        } finally {
                                                            verifying = false
                                                        }
                                                        if (!ok) enteredPin = ""
                                                    }
                                                }
                                            }
                                        }
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = key,
                                        color = if (isBio) palette.primaryAccent else palette.primaryText,
                                        fontSize = if (isBio) 14.sp else 26.sp,
                                        fontWeight = if (isBio) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
private fun promptNativeBiometric(context: Context, onSuccess: () -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching {
            val prompt = BiometricPrompt.Builder(context)
                .setTitle("解锁 Fabushi")
                .setSubtitle("验证指纹或面容以解锁加密工作台")
                .setNegativeButton("使用数字密码", context.mainExecutor) { _, _ -> }
                .build()
            prompt.authenticate(
                CancellationSignal(),
                context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }
                },
            )
        }
    }
}
