package com.ombhrum.fabushi.ui.auth

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ombhrum.fabushi.model.AuthUiState
import com.ombhrum.fabushi.ui.theme.LocalFabushiColors

private enum class AuthMode { LOGIN, REGISTER, EMAIL_REGISTER }

/** Clean Telegram iOS authentication screen (Split-Key V2 login, 2FA, register, email, Alipay, endpoint). */
@Composable
fun AuthScreen(
    state: AuthUiState,
    onSetEndpoint: (String) -> Unit,
    onLogin: (username: String, password: String, twoFaCode: String?) -> Unit,
    onRegister: (username: String, password: String, firstName: String) -> Unit,
    onSendEmailCode: (email: String) -> Unit,
    onEmailRegister: (email: String, code: String, username: String, password: String, firstName: String) -> Unit,
    onStartAlipay: () -> Unit,
    onCancelAlipay: () -> Unit,
    onClearError: () -> Unit,
    onDismiss: (() -> Unit)? = null,
    modalReason: String? = null,
) {
    val ext = LocalFabushiColors.current
    val context = LocalContext.current
    var mode by remember { mutableStateOf(AuthMode.LOGIN) }
    var showServerField by remember { mutableStateOf(state.serverUrl.isBlank()) }
    var serverUrl by remember(state.serverUrl) { mutableStateOf(state.serverUrl.ifBlank { "https://connect.ombhrum.com" }) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var twoFaCode by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ext.groupedBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (onDismiss != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("继续访客浏览", color = ext.accent)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(ext.accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "法",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "Fabushi",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = modalReason?.takeIf { it.isNotBlank() } ?: "安全消息 · 插件生态 · 统一智能体",
            style = MaterialTheme.typography.bodySmall,
            color = ext.secondaryText,
        )

        Spacer(Modifier.height(20.dp))

        // Mode selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AuthModeTab("登录", mode == AuthMode.LOGIN, Modifier.weight(1f)) {
                mode = AuthMode.LOGIN
                onClearError()
            }
            AuthModeTab("注册", mode == AuthMode.REGISTER, Modifier.weight(1f)) {
                mode = AuthMode.REGISTER
                onClearError()
            }
            AuthModeTab("邮箱注册", mode == AuthMode.EMAIL_REGISTER, Modifier.weight(1f)) {
                mode = AuthMode.EMAIL_REGISTER
                onClearError()
            }
        }

        Spacer(Modifier.height(16.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = ext.cardSurface,
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (state.serverUrl.isNotBlank()) state.serverUrl else "默认服务器",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.secondaryText,
                    )
                    TextButton(onClick = { showServerField = !showServerField }) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (showServerField) "收起服务器" else "服务器设置")
                    }
                }

                if (showServerField) {
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("服务器地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { onSetEndpoint(serverUrl) },
                        enabled = !state.authBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("测试并保存服务器")
                    }
                }

                if (mode == AuthMode.EMAIL_REGISTER) {
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("邮箱地址") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = emailCode,
                            onValueChange = { emailCode = it },
                            label = { Text("验证码") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { onSendEmailCode(email) },
                            enabled = !state.authBusy && email.isNotBlank(),
                        ) {
                            Text(if (state.emailCodeSent) "重新发送" else "获取验证码")
                        }
                    }
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (mode != AuthMode.LOGIN) {
                    OutlinedTextField(
                        value = firstName,
                        onValueChange = { firstName = it },
                        label = { Text("昵称（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (state.twoFaRequired && mode == AuthMode.LOGIN) {
                    OutlinedTextField(
                        value = twoFaCode,
                        onValueChange = { twoFaCode = it },
                        label = { Text("两步验证密码${state.twoFaHint?.let { " ($it)" } ?: ""}") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                state.authError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.dangerRed,
                    )
                }

                Button(
                    onClick = {
                        when (mode) {
                            AuthMode.LOGIN -> onLogin(username, password, twoFaCode.takeIf { state.twoFaRequired })
                            AuthMode.REGISTER -> onRegister(username, password, firstName)
                            AuthMode.EMAIL_REGISTER -> onEmailRegister(email, emailCode, username, password, firstName)
                        }
                    },
                    enabled = !state.authBusy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    if (state.authBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = when (mode) {
                                AuthMode.LOGIN -> if (state.twoFaRequired) "验证并登录" else "登录"
                                AuthMode.REGISTER -> "创建账号"
                                AuthMode.EMAIL_REGISTER -> "邮箱注册"
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (mode == AuthMode.LOGIN) {
                    val alipay = state.alipayChallenge
                    if (alipay != null && alipay.authUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(alipay.authUrl)))
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("打开支付宝授权 (${alipay.status})")
                        }
                        TextButton(onClick = onCancelAlipay, modifier = Modifier.align(Alignment.End)) {
                            Text("取消支付宝登录")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onStartAlipay,
                            enabled = !state.authBusy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) {
                            Text("使用支付宝登录")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthModeTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(36.dp),
        shape = RoundedCornerShape(9.dp),
        color = if (selected) LocalFabushiColors.current.cardSurface else androidx.compose.ui.graphics.Color.Transparent,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onSurface else LocalFabushiColors.current.secondaryText,
            )
        }
    }
}
