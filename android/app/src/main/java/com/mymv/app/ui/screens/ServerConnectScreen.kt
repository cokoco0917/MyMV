package com.mymv.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.mymv.app.data.ConnectionMode
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mymv.app.data.ServerConfigStore
import com.mymv.app.network.ApiClient
import com.mymv.app.network.AuthStatusResponse
import com.mymv.app.network.LoginRequest
import kotlinx.coroutines.launch

@Composable
fun ServerConnectScreen(
    store: ServerConfigStore,
    apiClient: ApiClient,
    onConnected: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(store.mode) }
    var ddnsUrl by remember { mutableStateOf(store.lastAddress(mode)) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var authStatus by remember { mutableStateOf<AuthStatusResponse?>(null) }
    var usePin by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Cloud,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text("连接影视库", style = MaterialTheme.typography.headlineSmall)
            Text(
                "选择连接方式并输入 NAS 地址",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ConnectionMode.entries.forEach { item ->
                    FilterChip(selected = mode == item, enabled = !loading,
                        onClick = {
                            mode = item
                            ddnsUrl = store.lastAddress(item)
                            authStatus = null; secret = ""; errorMsg = null
                        }, label = { Text(if (item == ConnectionMode.LAN) "局域网" else "DDNS 外网") })
                }
            }
            OutlinedTextField(
                enabled = !loading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                supportingText = { Text(if (mode == ConnectionMode.LAN) "默认 HTTP，端口 8100。可填写完整地址。" else "默认 HTTPS。端口转发请填写外部端口。") },
                value = ddnsUrl,
                onValueChange = {
                    ddnsUrl = it
                    secret = ""
                    authStatus = null
                    errorMsg = null
                },
                label = { Text("服务器地址") },
                placeholder = { Text(if (mode == ConnectionMode.LAN) "NAS 地址:8100" else "https://nas.example.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (authStatus == null) {
                Button(
                    onClick = {
                        scope.launch {
                            loading = true
                            errorMsg = null
                            try {
                                val normalized = ServerConfigStore.normalizeUrl(ddnsUrl, mode)
                                val api = apiClient.getApi(normalized)
                                require(api.health().status == "ok") { "服务器未就绪" }
                                val status = api.authStatus()
                                if (!status.authEnabled || status.authenticated) {
                                    store.connect(mode, normalized, if (status.authEnabled && normalized == store.serverUrl) store.jwtToken else "")
                                    onConnected()
                                } else {
                                    usePin = !status.hasPassword && status.hasPin
                                    authStatus = status
                                }
                            } catch (e: Exception) {
                                errorMsg = "连接失败: ${e.message ?: "请检查 DDNS 地址与端口"}"
                            } finally {
                                loading = false
                            }
                        }
                    },
                    enabled = !loading && ddnsUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (loading) "正在连接..." else "连接服务器")
                }
            } else {
                val st = authStatus!!
                if (st.hasPassword && st.hasPin) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !usePin,
                            onClick = { usePin = false; secret = "" },
                            label = { Text("密码") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = usePin,
                            onClick = { usePin = true; secret = "" },
                            label = { Text("PIN 码") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (usePin) "输入 PIN 码" else "输入访问密码") },
                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (usePin) KeyboardType.NumberPassword else KeyboardType.Password
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = {
                        scope.launch {
                            loading = true
                            errorMsg = null
                            try {
                                val address = ServerConfigStore.normalizeUrl(ddnsUrl, mode)
                                val api = apiClient.getApi(address)
                                val req = if (usePin) LoginRequest(pin = secret) else LoginRequest(password = secret)
                                val res = api.login(req)
                                store.connect(mode, address, res.accessToken)
                                onConnected()
                            } catch (e: Exception) {
                                errorMsg = when ((e as? retrofit2.HttpException)?.code()) {
                                    401 -> "密码或 PIN 不正确"
                                    429 -> "尝试次数过多，请稍后再试"
                                    else -> "登录失败：${e.localizedMessage}"
                                }
                            } finally {
                                loading = false
                            }
                        }
                    },
                    enabled = !loading && secret.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (loading) "验证中..." else "登录并进入")
                }
            }

            if (errorMsg != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = errorMsg!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
