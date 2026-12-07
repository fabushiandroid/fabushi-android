package com.ombhrum.fabushi.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Airy Telegram iOS-style onboarding & login wizard (`v2.8.0` Spec R12):
 * - Top bar: subtle Server endpoint pill on the left (opens bottom sheet) + Day/Night & 中文/EN pills on the right
 * - Centered Telegram iOS brand hero emblem & clean typography
 * - Borderless iOS Inset Grouped input cards with hairline dividers + full-width 50dp primary CTA
 * - Preserves all 3 auth flows (Password Sign In/Up, Alipay QR, Email OTP), 2FA step, Offline mode, and testTags
 */
@Composable
fun TelegramAuthWizardScreen(
    serverEndpoint: String,
    isAuthenticating: Boolean,
    authError: String?,
    alipayLoginUrl: String?,
    alipayStatusText: String?,
    emailCodeSentNotice: String?,
    hasPendingTwoFactor: Boolean = false,
    pendingTwoFactorHint: String? = null,
    onUpdateServerEndpoint: (String) -> Unit,
    onPasswordLogin: (username: String, password: String) -> Unit,
    onPasswordRegister: (username: String, password: String, firstName: String) -> Unit,
    onSubmitTwoFactor: (cloudPassword: String) -> Unit = {},
    onCancelTwoFactor: () -> Unit = {},
    onSendEmailCode: (email: String) -> Unit,
    onEmailRegister: (email: String, code: String, username: String, password: String, firstName: String) -> Unit,
    onStartAlipayLogin: () -> Unit,
    onPollAlipayLogin: () -> Unit,
    onToggleTheme: () -> Unit = {},
    onToggleLanguage: () -> Unit = {},
    onEnterOfflineLocalMode: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var passwordRegisterMode by remember { mutableStateOf(false) }
    var showServerSheet by remember { mutableStateOf(false) }
    var serverDraft by remember(serverEndpoint) { mutableStateOf(serverEndpoint) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var emailResendCooldown by remember { mutableIntStateOf(0) }
    var twoFactorPassword by remember { mutableStateOf("") }
    var copiedAlipayLink by remember { mutableStateOf(false) }

    val serverHostLabel = remember(serverEndpoint) {
        serverEndpoint
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .ifBlank { serverEndpoint }
    }

    LaunchedEffect(emailResendCooldown) {
        if (emailResendCooldown > 0) {
            delay(1000L)
            emailResendCooldown -= 1
        }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 1 && alipayLoginUrl.isNullOrBlank() && !isAuthenticating) {
            onStartAlipayLogin()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.insetGroupedCanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("telegram-auth-wizard"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Utility Bar: subtle Server pill (left) + Theme & Language pills (right)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = palette.insetCardBg,
                    modifier = Modifier
                        .widthIn(max = 188.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            serverDraft = serverEndpoint
                            showServerSheet = true
                        }
                        .testTag("auth-server-pill"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(palette.secretGreen),
                        )
                        Text(
                            text = serverHostLabel,
                            color = palette.secondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.insetCardBg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onToggleTheme)
                            .testTag("auth-toggle-theme"),
                    ) {
                        Text(
                            text = if (palette.isDark) {
                                if (strings.isEnglish) "Light" else "日间"
                            } else {
                                if (strings.isEnglish) "Dark" else "深色"
                            },
                            color = palette.primaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.insetCardBg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onToggleLanguage)
                            .testTag("auth-toggle-language"),
                    ) {
                        Text(
                            text = if (strings.isEnglish) "中文" else "EN",
                            color = palette.primaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Centered Airy Telegram iOS Onboarding Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Crisp Telegram iOS Hero Emblem
                    Box(
                        modifier = Modifier
                            .size(78.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(palette.outgoingBubbleTop, palette.outgoingBubbleBottom),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(
                            glyph = TelegramGlyph.CHAT_BUBBLE,
                            tint = Color.White,
                            size = 38.dp,
                            filled = true,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = if (hasPendingTwoFactor) strings.authTwoFactorTitle else "Fabushi",
                        color = palette.primaryText,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (hasPendingTwoFactor) strings.authTwoFactorSubtitle else strings.authSubtitle,
                        color = palette.secondaryText,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )

                    Spacer(Modifier.height(24.dp))

                    if (hasPendingTwoFactor) {
                        // Dedicated Two-Step Verification Step
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (!pendingTwoFactorHint.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.insetCardBg,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) {
                                            "Password hint: $pendingTwoFactorHint"
                                        } else {
                                            "密码提示：$pendingTwoFactorHint"
                                        },
                                        color = palette.secondaryText,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    )
                                }
                            }
                            if (!authError.isNullOrBlank()) {
                                AuthErrorBanner(authError, palette)
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.insetCardBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                IosGroupedInputRow(
                                    value = twoFactorPassword,
                                    onValueChange = { twoFactorPassword = it },
                                    placeholder = if (strings.isEnglish) "Cloud Password" else "两步验证云密码",
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.testTag("auth-2fa-password-input"),
                                )
                            }
                            Button(
                                enabled = !isAuthenticating && twoFactorPassword.isNotBlank(),
                                onClick = { onSubmitTwoFactor(twoFactorPassword) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.primaryAccent,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("auth-submit-2fa"),
                            ) {
                                if (isAuthenticating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Text(
                                        if (strings.isEnglish) "Verify & Sign In" else "验证并登录",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    twoFactorPassword = ""
                                    onCancelTwoFactor()
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            ) {
                                Text(
                                    if (strings.isEnglish) "Back to Sign In" else "返回账号登录",
                                    color = palette.topBarActionColor,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    } else {
                        // Clean iOS Segmented Mode Switcher
                        val tabs = if (strings.isEnglish) {
                            listOf("Password", "Alipay", "Email")
                        } else {
                            listOf("密码登录", "支付宝", "邮箱注册")
                        }
                        Surface(
                            shape = RoundedCornerShape(11.dp),
                            color = palette.inputBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                tabs.forEachIndexed { idx, label ->
                                    val selected = selectedTab == idx
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = if (selected) palette.insetCardBg else Color.Transparent,
                                        shadowElevation = if (selected && !palette.isDark) 1.dp else 0.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable { selectedTab = idx }
                                            .testTag("auth-tab-$idx"),
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) palette.primaryText else palette.secondaryText,
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            modifier = Modifier.padding(vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (!authError.isNullOrBlank()) {
                            Spacer(Modifier.height(12.dp))
                            AuthErrorBanner(authError, palette)
                        }

                        Spacer(Modifier.height(16.dp))

                        when (selectedTab) {
                            0 -> {
                                // Borderless iOS Inset Grouped Input Card with hairline dividers
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.insetCardBg,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        if (passwordRegisterMode) {
                                            IosGroupedInputRow(
                                                value = firstName,
                                                onValueChange = { firstName = it },
                                                placeholder = if (strings.isEnglish) "Display Name" else "昵称",
                                            )
                                            TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                                        }
                                        IosGroupedInputRow(
                                            value = username,
                                            onValueChange = { username = it },
                                            placeholder = if (passwordRegisterMode) {
                                                if (strings.isEnglish) "Username" else "用户名"
                                            } else {
                                                strings.authIdentifierLabel
                                            },
                                            modifier = Modifier.testTag("auth-username-input"),
                                        )
                                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                                        IosGroupedInputRow(
                                            value = password,
                                            onValueChange = { password = it },
                                            placeholder = if (strings.isEnglish) "Password" else "密码",
                                            visualTransformation = PasswordVisualTransformation(),
                                            modifier = Modifier.testTag("auth-password-input"),
                                        )
                                    }
                                }

                                Spacer(Modifier.height(18.dp))

                                Button(
                                    enabled = !isAuthenticating && username.isNotBlank() && password.isNotBlank(),
                                    onClick = {
                                        if (passwordRegisterMode) {
                                            onPasswordRegister(
                                                username.trim(),
                                                password,
                                                firstName.trim().ifBlank { username.trim() },
                                            )
                                        } else {
                                            onPasswordLogin(username.trim(), password)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.primaryAccent,
                                        contentColor = Color.White,
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("auth-submit-login"),
                                ) {
                                    if (isAuthenticating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Text(
                                            text = if (passwordRegisterMode) strings.authSignUpAction else strings.signIn,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                Spacer(Modifier.height(8.dp))

                                TextButton(
                                    onClick = { passwordRegisterMode = !passwordRegisterMode },
                                    modifier = Modifier.testTag("auth-toggle-register-mode"),
                                ) {
                                    Text(
                                        text = if (passwordRegisterMode) {
                                            strings.authSwitchToSignIn
                                        } else {
                                            strings.authSwitchToSignUp
                                        },
                                        color = palette.topBarActionColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }

                            1 -> {
                                // Clean Borderless Alipay QR Card
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = palette.insetCardBg,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(18.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(
                                            text = if (strings.isEnglish) {
                                                "Authorize with Alipay on this device or scan the QR code below."
                                            } else {
                                                "点击跳转支付宝授权登录，或使用另一台设备扫码完成验证。"
                                            },
                                            color = palette.secondaryText,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center,
                                        )

                                        if (!alipayLoginUrl.isNullOrBlank()) {
                                            QrCodeCanvas(
                                                payload = alipayLoginUrl,
                                                size = 188.dp,
                                                modifier = Modifier.testTag("auth-alipay-qr"),
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = palette.inputBg,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { openAlipayUrl(context, alipayLoginUrl) }
                                                    .testTag("auth-alipay-url-card"),
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Text(
                                                        text = strings.openInAlipay,
                                                        color = palette.primaryAccent,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                    Text(
                                                        text = alipayLoginUrl,
                                                        color = palette.secondaryText,
                                                        fontSize = 11.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Button(
                                                    onClick = { openAlipayUrl(context, alipayLoginUrl) },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = palette.primaryAccent,
                                                        contentColor = Color.White,
                                                    ),
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(46.dp),
                                                ) {
                                                    Text(strings.openInAlipay, fontSize = 13.sp, maxLines = 1)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                        cm?.setPrimaryClip(ClipData.newPlainText("alipay_login", alipayLoginUrl))
                                                        copiedAlipayLink = true
                                                    },
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.height(46.dp),
                                                ) {
                                                    Text(
                                                        if (copiedAlipayLink) strings.copied else strings.copy,
                                                        color = palette.primaryAccent,
                                                        fontSize = 13.sp,
                                                    )
                                                }
                                            }
                                        }

                                        if (!alipayStatusText.isNullOrBlank()) {
                                            Text(
                                                text = alipayStatusText,
                                                color = palette.secondaryText,
                                                fontSize = 12.sp,
                                                textAlign = TextAlign.Center,
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Button(
                                                enabled = !isAuthenticating,
                                                onClick = onStartAlipayLogin,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = palette.primaryAccent,
                                                    contentColor = Color.White,
                                                ),
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(46.dp),
                                            ) {
                                                Text(
                                                    if (alipayLoginUrl.isNullOrBlank()) {
                                                        if (strings.isEnglish) "Start Alipay" else "发起支付宝登录"
                                                    } else {
                                                        if (strings.isEnglish) "Refresh QR" else "刷新二维码"
                                                    },
                                                    fontSize = 13.sp,
                                                )
                                            }
                                            if (!alipayLoginUrl.isNullOrBlank()) {
                                                OutlinedButton(
                                                    enabled = !isAuthenticating,
                                                    onClick = onPollAlipayLogin,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(46.dp),
                                                ) {
                                                    Text(
                                                        if (strings.isEnglish) "Check Now" else "立即检查",
                                                        color = palette.primaryAccent,
                                                        fontSize = 13.sp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            else -> {
                                // Borderless iOS Inset Grouped Email Registration Card
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.insetCardBg,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        IosGroupedInputRow(
                                            value = email,
                                            onValueChange = { email = it },
                                            placeholder = if (strings.isEnglish) "Email Address" else "电子邮箱",
                                        )
                                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            IosGroupedInputRow(
                                                value = emailCode,
                                                onValueChange = { emailCode = it },
                                                placeholder = if (strings.isEnglish) "Verification Code" else "验证码",
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(
                                                enabled = !isAuthenticating && email.isNotBlank() && emailResendCooldown == 0,
                                                onClick = {
                                                    emailResendCooldown = 60
                                                    onSendEmailCode(email.trim())
                                                },
                                                modifier = Modifier.padding(end = 6.dp),
                                            ) {
                                                Text(
                                                    text = if (emailResendCooldown > 0) {
                                                        "${emailResendCooldown}s"
                                                    } else if (strings.isEnglish) {
                                                        "Send Code"
                                                    } else {
                                                        "发送验证码"
                                                    },
                                                    color = palette.topBarActionColor,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                                        IosGroupedInputRow(
                                            value = firstName,
                                            onValueChange = { firstName = it },
                                            placeholder = if (strings.isEnglish) "Display Name (optional)" else "昵称（可选）",
                                        )
                                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                                        IosGroupedInputRow(
                                            value = username,
                                            onValueChange = { username = it },
                                            placeholder = if (strings.isEnglish) "Username" else "用户名",
                                        )
                                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                                        IosGroupedInputRow(
                                            value = password,
                                            onValueChange = { password = it },
                                            placeholder = if (strings.isEnglish) "Password (min 8 chars)" else "设置密码（至少 8 位）",
                                            visualTransformation = PasswordVisualTransformation(),
                                        )
                                    }
                                }

                                if (!emailCodeSentNotice.isNullOrBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = emailCodeSentNotice,
                                        color = palette.statusGreenText,
                                        fontSize = 12.sp,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    )
                                }

                                Spacer(Modifier.height(18.dp))

                                Button(
                                    enabled = !isAuthenticating && email.isNotBlank() && emailCode.isNotBlank() && username.isNotBlank() && password.isNotBlank(),
                                    onClick = {
                                        onEmailRegister(
                                            email.trim(),
                                            emailCode.trim(),
                                            username.trim(),
                                            password,
                                            firstName.trim().ifBlank { username.trim() },
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.primaryAccent,
                                        contentColor = Color.White,
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp),
                                ) {
                                    if (isAuthenticating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Text(
                                            if (strings.isEnglish) "Verify & Create Account" else "验证邮箱并注册登录",
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    TextButton(
                        onClick = onEnterOfflineLocalMode,
                        modifier = Modifier.testTag("auth-enter-offline-mode"),
                    ) {
                        Text(
                            text = if (strings.isEnglish) "Continue in Offline Local Mode" else "进入离线本地模式",
                            color = palette.secondaryText,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        // Server Endpoint Configuration Bottom Sheet (keeps onboarding screen calm & uncluttered!)
        TelegramBottomSheet(visible = showServerSheet, onDismiss = { showServerSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (strings.isEnglish) "Server Endpoint" else "服务器地址设置",
                    style = TelegramTypography.navTitle,
                    color = palette.primaryText,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.inputBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IosGroupedInputRow(
                        value = serverDraft,
                        onValueChange = { serverDraft = it },
                        placeholder = DEFAULT_DESKTOP_SERVER_URL,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            serverDraft = DEFAULT_DESKTOP_SERVER_URL
                            onUpdateServerEndpoint(DEFAULT_DESKTOP_SERVER_URL)
                            showServerSheet = false
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text(strings.resetDefaultServer, color = palette.primaryAccent, fontSize = 14.sp)
                    }
                    Button(
                        onClick = {
                            val clean = serverDraft.trim().ifBlank { DEFAULT_DESKTOP_SERVER_URL }
                            onUpdateServerEndpoint(clean)
                            showServerSheet = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primaryAccent,
                            contentColor = Color.White,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text(strings.save, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun IosGroupedInputRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val palette = LocalTelegramPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = palette.hintText,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = visualTransformation,
            textStyle = TextStyle(
                color = palette.primaryText,
                fontSize = 16.sp,
            ),
            cursorBrush = SolidColor(palette.searchCursorColor),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AuthErrorBanner(authError: String, palette: TelegramPalette) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.destructiveRed.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = authError,
            color = palette.destructiveRed,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

private fun openAlipayUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
