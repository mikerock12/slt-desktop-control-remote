package br.com.smellsliketech.desktopcontrolremote.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.smellsliketech.desktopcontrolremote.BuildConfig
import br.com.smellsliketech.desktopcontrolremote.protocol.ConnectionTarget
import br.com.smellsliketech.desktopcontrolremote.protocol.PasswordPolicy
import br.com.smellsliketech.desktopcontrolremote.protocol.ProtocolConstants

@Composable
fun HomeScreen(
    recentTargets: List<ConnectionTarget>,
    hasBiometricCredential: (ConnectionTarget) -> Boolean,
    onScanQrClick: () -> Unit,
    onManualTargetSelected: (ConnectionTarget) -> Unit,
    onRecentSelected: (ConnectionTarget) -> Unit,
    onRecentDelete: (ConnectionTarget) -> Unit = {},
    onClearAllRecents: () -> Unit = {}
) {
    var showManual by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var targetToDelete by remember { mutableStateOf<ConnectionTarget?>(null) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf("192.168.1.") }
    var manualPort by remember { mutableStateOf(ProtocolConstants.DEFAULT_PORT.toString()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SltColors.BgDeep)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Brand Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(SltColors.BgCardAlt, RoundedCornerShape(14.dp))
                    .border(1.dp, SltColors.AccentOrange.copy(alpha = 0.7f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Computer,
                    contentDescription = null,
                    tint = SltColors.AccentOrange,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SLT Desktop Control Remote",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = SltColors.TextPrimary
                )
                Text(
                    text = "Smells Like Tech · Rede local criptografada · v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = SltColors.TextSecondary
                )
            }
            IconButton(onClick = { showAbout = true }) {
                Icon(Icons.Filled.Info, contentDescription = "Sobre e atualizações", tint = SltColors.TextSecondary)
            }
        }

        // Primary Hero Scan Card
        Surface(
            color = SltColors.BgCard,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SltColors.Border, RoundedCornerShape(18.dp))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wifi, contentDescription = null, tint = SltColors.AccentOrange, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "CONEXÃO NA MESMA REDE WI-FI",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SltColors.AccentOrange
                    )
                }

                Text(
                    text = "Controle seu PC Windows em tempo real pelo celular.",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = SltColors.TextPrimary
                )

                Text(
                    text = "1. Instale e abra o SLT Desktop Control Remote no PC e crie sua senha de 12 caracteres.\n2. Toque abaixo para escanear o QR Code da tela do PC.\n3. Digite a senha e, se quiser, ative a digital para os próximos acessos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SltColors.TextSecondary,
                    lineHeight = 20.sp
                )

                Button(
                    onClick = onScanQrClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SltColors.AccentOrange,
                        contentColor = SltColors.BgDeep
                    )
                ) {
                    Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Escanear QR Code do PC", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }

                OutlinedButton(
                    onClick = { showManual = !showManual },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = if (showManual) "Ocultar conexão manual" else "Conectar por IP manual",
                        color = SltColors.TextPrimary
                    )
                }

                if (showManual) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            label = { Text("IP local do PC (ex.: 192.168.1.50)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = sltFieldColors()
                        )
                        OutlinedTextField(
                            value = manualPort,
                            onValueChange = { manualPort = it.filter { c -> c.isDigit() }.take(5) },
                            label = { Text("Porta TCP") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            colors = sltFieldColors()
                        )
                        Button(
                            onClick = {
                                val host = manualHost.trim()
                                val port = manualPort.toIntOrNull() ?: ProtocolConstants.DEFAULT_PORT
                                if (host.isNotBlank()) {
                                    onManualTargetSelected(
                                        ConnectionTarget(
                                            name = host,
                                            hosts = listOf(host),
                                            port = port,
                                            expectedFingerprint = null
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SltColors.BgCardAlt,
                                contentColor = SltColors.AccentOrange
                            )
                        ) {
                            Text("Continuar para senha", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Recent Computers
        if (recentTargets.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "COMPUTADORES RECENTES",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = SltColors.TextSecondary
                )
                if (recentTargets.size > 1) {
                    TextButton(onClick = { showClearAllConfirm = true }) {
                        Text("Limpar todos", fontSize = 11.sp, color = SltColors.DangerRed)
                    }
                }
            }

            recentTargets.forEach { target ->
                Surface(
                    color = SltColors.BgCard,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, SltColors.Border, RoundedCornerShape(14.dp))
                        .clickable { onRecentSelected(target) }
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = target.name,
                                fontWeight = FontWeight.Bold,
                                color = SltColors.TextPrimary
                            )
                            Text(
                                text = "${target.hosts.firstOrNull().orEmpty()}:${target.port}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = SltColors.TextSecondary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (hasBiometricCredential(target)) {
                                Text("Digital", fontSize = 11.sp, color = SltColors.OkGreen)
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Filled.Fingerprint, contentDescription = "Login com digital ativado", tint = SltColors.OkGreen, modifier = Modifier.size(20.dp))
                            } else {
                                Icon(Icons.Filled.Lock, contentDescription = "Senha necessária", tint = SltColors.AccentOrange, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            IconButton(onClick = { targetToDelete = target }) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Excluir ${target.name}",
                                    tint = SltColors.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Feature Highlights
        Surface(
            color = SltColors.BgCard,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SltColors.Border, RoundedCornerShape(16.dp))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "RECURSOS DE CONTROLE",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = SltColors.AccentOrange
                )
                Text("• Tela em tempo real com zoom pinça (até 5x) e modo tela cheia", fontSize = 12.sp, color = SltColors.TextSecondary)
                Text("• Mouse touch direto ou modo Trackpad, clique direito por toque longo e rolagem com 2 dedos", fontSize = 12.sp, color = SltColors.TextSecondary)
                Text("• Teclado virtual manual, abre só no botão, com atalho ao lado de campos de texto", fontSize = 12.sp, color = SltColors.TextSecondary)
                Text("• Sessão criptografada ECDH P-256 + AES-256-GCM somente na rede local", fontSize = 12.sp, color = SltColors.TextSecondary)
            }
        }
    }

    if (showAbout) {
        AboutDialog(onDismiss = { showAbout = false })
    }

    val pendingDelete = targetToDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { targetToDelete = null },
            containerColor = SltColors.BgCard,
            titleContentColor = SltColors.TextPrimary,
            textContentColor = SltColors.TextSecondary,
            title = { Text("Excluir PC recente?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Remover ${pendingDelete.name} (${pendingDelete.hosts.firstOrNull().orEmpty()}:${pendingDelete.port}) da lista de computadores recentes?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRecentDelete(pendingDelete)
                        targetToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SltColors.DangerRed,
                        contentColor = Color.White
                    )
                ) {
                    Text("Excluir", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { targetToDelete = null }) {
                    Text("Cancelar", color = SltColors.TextSecondary)
                }
            }
        )
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            containerColor = SltColors.BgCard,
            titleContentColor = SltColors.TextPrimary,
            textContentColor = SltColors.TextSecondary,
            title = { Text("Limpar todos os PCs recentes?", fontWeight = FontWeight.Bold) },
            text = {
                Text("Todos os computadores recentes e credenciais biométricas salvas neste aparelho serão removidos.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllRecents()
                        showClearAllConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SltColors.DangerRed,
                        contentColor = Color.White
                    )
                ) {
                    Text("Limpar todos", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) {
                    Text("Cancelar", color = SltColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
fun PasswordPromptDialog(
    target: ConnectionTarget,
    isConnecting: Boolean,
    errorMessage: String?,
    showBiometricButton: Boolean = false,
    onConnect: (String) -> Unit,
    onBiometricClick: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val validation = remember(password) { PasswordPolicy.validate(password) }

    AlertDialog(
        onDismissRequest = { if (!isConnecting) onDismiss() },
        containerColor = SltColors.BgCard,
        titleContentColor = SltColors.TextPrimary,
        textContentColor = SltColors.TextSecondary,
        title = {
            Column {
                Text("Digite a senha do PC", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${target.name} · ${target.hosts.firstOrNull().orEmpty()}:${target.port}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SltColors.AccentOrange
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showBiometricButton) {
                    OutlinedButton(
                        onClick = onBiometricClick,
                        enabled = !isConnecting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = SltColors.AccentOrange)
                        Spacer(Modifier.width(8.dp))
                        Text("Entrar com digital", color = SltColors.TextPrimary)
                    }
                }
                if (!target.expectedFingerprint.isNullOrBlank()) {
                    Text(
                        text = "SHA-256 verificado pelo QR: ${target.expectedFingerprint.take(16).uppercase()}…",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SltColors.OkGreen
                    )
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = { if (it.length <= PasswordPolicy.REQUIRED_LENGTH) password = it },
                    label = { Text("Senha de 12 caracteres (${password.length}/12)") },
                    singleLine = true,
                    enabled = !isConnecting,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = "Mostrar senha",
                                tint = SltColors.TextSecondary
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = sltFieldColors()
                )

                Text(
                    text = validation.summary,
                    fontSize = 11.sp,
                    color = if (validation.isValid) SltColors.OkGreen else SltColors.WarnAmber
                )

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        color = SltColors.DangerRed.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            modifier = Modifier.padding(10.dp),
                            fontSize = 12.sp,
                            color = Color(0xFFFCA5A5)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConnect(password) },
                enabled = !isConnecting && validation.isValid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SltColors.AccentOrange,
                    contentColor = SltColors.BgDeep
                )
            ) {
                if (isConnecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = SltColors.BgDeep
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Conectando…")
                } else {
                    Text("Conectar", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isConnecting) {
                Text("Cancelar", color = SltColors.TextSecondary)
            }
        }
    )
}

@Composable
fun BiometricEnrollmentDialog(
    targetName: String,
    onEnable: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SltColors.BgCard,
        titleContentColor = SltColors.TextPrimary,
        textContentColor = SltColors.TextSecondary,
        icon = {
            Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = SltColors.AccentOrange)
        },
        title = { Text("Usar digital nos próximos acessos?", fontWeight = FontWeight.Bold) },
        text = {
            Text("Confirme sua digital para entrar em $targetName sem digitar a senha. Ela será cifrada e protegida pelo Android Keystore; o app nunca salva a senha em texto puro.")
        },
        confirmButton = {
            Button(
                onClick = onEnable,
                colors = ButtonDefaults.buttonColors(containerColor = SltColors.AccentOrange, contentColor = SltColors.BgDeep)
            ) {
                Text("Ativar digital", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Agora não", color = SltColors.TextSecondary) }
        }
    )
}

@Composable
private fun sltFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = SltColors.AccentOrange,
    unfocusedBorderColor = SltColors.Border,
    focusedLabelColor = SltColors.AccentOrange,
    unfocusedLabelColor = SltColors.TextSecondary,
    focusedTextColor = SltColors.TextPrimary,
    unfocusedTextColor = SltColors.TextPrimary,
    cursorColor = SltColors.AccentOrange
)
