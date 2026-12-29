package br.com.smellsliketech.desktopcontrolremote.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import br.com.smellsliketech.desktopcontrolremote.AppUpdateChecker
import br.com.smellsliketech.desktopcontrolremote.AppUpdateResult
import br.com.smellsliketech.desktopcontrolremote.BuildConfig
import kotlinx.coroutines.launch

@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<AppUpdateResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun openUrl(url: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }

    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        containerColor = SltColors.BgCard,
        titleContentColor = SltColors.TextPrimary,
        textContentColor = SltColors.TextSecondary,
        icon = { Icon(Icons.Filled.Info, contentDescription = null, tint = SltColors.AccentOrange) },
        title = { Text("SLT Desktop Control Remote", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Versão ${BuildConfig.VERSION_NAME} para Android")
                Text("Smells Like Tech\nDesenvolvido por Maicon Nunes", fontWeight = FontWeight.SemiBold, color = SltColors.TextPrimary)
                Text("Controle remoto criptografado exclusivamente na rede local. © 2026 Smells Like Tech.", fontSize = 12.sp)
                OutlinedButton(
                    onClick = { openUrl("https://softwares.smellsliketech.com.br/apps/desktop-control-remote/") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Página oficial", color = SltColors.TextPrimary)
                }
                result?.let {
                    Text(
                        if (it.updateAvailable) "Nova versão ${it.latestVersion} disponível." else "Nenhuma atualização disponível. Instalada: ${it.currentVersion} · Release pública: ${it.latestVersion}.",
                        color = if (it.updateAvailable) SltColors.OkGreen else SltColors.TextSecondary
                    )
                    if (it.updateAvailable) {
                        Button(
                            onClick = { openUrl(it.releaseUrl) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = SltColors.AccentOrange, contentColor = SltColors.BgDeep)
                        ) {
                            Text("Baixar atualização", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                error?.let { Text(it, color = SltColors.DangerRed, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    checking = true
                    error = null
                    scope.launch {
                        try {
                            result = AppUpdateChecker.check(BuildConfig.VERSION_NAME)
                        } catch (e: Exception) {
                            error = "Não foi possível verificar agora: ${e.message ?: "sem conexão com o GitHub"}"
                        } finally {
                            checking = false
                        }
                    }
                },
                enabled = !checking,
                colors = ButtonDefaults.buttonColors(containerColor = SltColors.AccentOrange, contentColor = SltColors.BgDeep)
            ) {
                if (checking) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = SltColors.BgDeep, strokeWidth = 2.dp)
                    Spacer(Modifier.height(8.dp))
                }
                Text(if (checking) "Verificando…" else "Verificar atualização", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !checking) { Text("Fechar", color = SltColors.TextSecondary) }
        }
    )
}
