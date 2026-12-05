package com.ombhrum.fabushi.telegram

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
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
// 1. E2EE Secret Chat 8x8 Identicon + 4-Emoji Fingerprint Dialog
// ============================================================================

@Composable
fun TelegramSecretChatDialog(
    chat: TelegramChatItem?,
    onVerify: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (chat == null) return
    val palette = LocalTelegramPalette.current
    val fp = remember(chat.secretFingerprintSeed) {
        CallsEmojiFingerprint.deriveSecretChatIdenticon(chat.secretFingerprintSeed)
    }
    val cellPalette = listOf(
        Color(0xFFE3F2FD),
        Color(0xFF64B5F6),
        Color(0xFF1E88E5),
        Color(0xFF0D47A1),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.modalBg,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TelegramIcon(TelegramGlyph.SECRET_SHIELD, tint = palette.secretGreen, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Text("端到端加密密钥指纹核验", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Canvas(
                    modifier = Modifier
                        .size(144.dp)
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
                Text(fp.emojis4.joinToString("   "), fontSize = 28.sp)
                Text(
                    text = fp.hexBlocks,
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
        },
        confirmButton = {
            Button(
                onClick = { onVerify(chat.id) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primaryAccent,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (chat.secretVerified) "已核验一致" else "标记为已核验")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = palette.topBarActionColor) }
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
            .background(palette.appBackground)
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
                    .size(64.dp)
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
                fontSize = 20.sp,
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
                fontSize = 13.sp,
            )

            Spacer(Modifier.height(24.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                repeat(4) { index ->
                    val filled = index < enteredPin.length
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (filled) palette.primaryAccent else Color.Transparent)
                            .border(2.dp, palette.primaryAccent, CircleShape),
                    )
                }
            }

            Spacer(Modifier.height(32.dp))

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf(if (strings.isEnglish) "Bio" else "生物", "0", "⌫"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        row.forEach { key ->
                            val isBio = key == "生物" || key == "Bio"
                            Box(
                                modifier = Modifier
                                    .size(70.dp)
                                    .clip(CircleShape)
                                    .background(palette.inputBg)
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
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = key,
                                    color = if (isBio) palette.primaryAccent else palette.primaryText,
                                    fontSize = if (isBio) 14.sp else 24.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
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
