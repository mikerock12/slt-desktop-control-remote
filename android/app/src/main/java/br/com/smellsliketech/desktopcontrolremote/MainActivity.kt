package br.com.smellsliketech.desktopcontrolremote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import br.com.smellsliketech.desktopcontrolremote.protocol.ClientState
import br.com.smellsliketech.desktopcontrolremote.protocol.ConnectionTarget
import br.com.smellsliketech.desktopcontrolremote.protocol.RemoteDesktopClient
import br.com.smellsliketech.desktopcontrolremote.ui.HomeScreen
import br.com.smellsliketech.desktopcontrolremote.ui.PasswordPromptDialog
import br.com.smellsliketech.desktopcontrolremote.ui.QrScannerScreen
import br.com.smellsliketech.desktopcontrolremote.ui.RemoteControlScreen
import br.com.smellsliketech.desktopcontrolremote.ui.SltTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class SavedTarget(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val fp: String? = null
)

class MainActivity : ComponentActivity() {
    private val client = RemoteDesktopClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            SltTheme {
                val scope = rememberCoroutineScope()
                val clientState by client.state.collectAsState()

                var showScanner by remember { mutableStateOf(false) }
                var pendingTarget by remember { mutableStateOf<ConnectionTarget?>(null) }
                var authError by remember { mutableStateOf<String?>(null) }
                var recentTargets by remember { mutableStateOf(loadRecentTargets(this)) }

                val cameraPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        showScanner = true
                    } else {
                        Toast.makeText(
                            this,
                            "Permissão de câmera necessária para ler o QR Code.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                // Clear pending password modal once connected
                LaunchedEffect(clientState) {
                    when (val st = clientState) {
                        is ClientState.Connected -> {
                            pendingTarget?.let { target ->
                                recentTargets = saveRecentTarget(this@MainActivity, target.copy(name = st.pcName))
                            }
                            pendingTarget = null
                            authError = null
                            showScanner = false
                        }
                        is ClientState.Error -> {
                            authError = st.message
                        }
                        else -> Unit
                    }
                }

                when {
                    clientState is ClientState.Connected -> {
                        RemoteControlScreen(
                            client = client,
                            sessionState = clientState as ClientState.Connected,
                            onDisconnect = { client.disconnect() }
                        )
                    }

                    showScanner -> {
                        QrScannerScreen(
                            onQrScanned = { qr ->
                                showScanner = false
                                authError = null
                                pendingTarget = ConnectionTarget(
                                    name = qr.name,
                                    hosts = qr.candidateHosts(),
                                    port = qr.port,
                                    expectedFingerprint = qr.fp
                                )
                            },
                            onClose = { showScanner = false }
                        )
                    }

                    else -> {
                        HomeScreen(
                            recentTargets = recentTargets,
                            onScanQrClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    this,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    showScanner = true
                                } else {
                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            onManualTargetSelected = { target ->
                                authError = null
                                pendingTarget = target
                            },
                            onRecentSelected = { target ->
                                authError = null
                                pendingTarget = target
                            }
                        )
                    }
                }

                val target = pendingTarget
                if (target != null && clientState !is ClientState.Connected) {
                    PasswordPromptDialog(
                        target = target,
                        isConnecting = clientState is ClientState.Connecting,
                        errorMessage = authError,
                        onConnect = { pwd ->
                            authError = null
                            scope.launch {
                                client.connect(target, pwd)
                            }
                        },
                        onDismiss = {
                            pendingTarget = null
                            authError = null
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            client.close()
        }
    }

    companion object {
        private const val PREFS_NAME = "slt_dcr_recent"
        private const val KEY_LIST = "targets_v1"
        private val json = Json { ignoreUnknownKeys = true }

        private fun loadRecentTargets(context: Context): List<ConnectionTarget> {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LIST, null) ?: return emptyList()
            return try {
                json.decodeFromString<List<SavedTarget>>(raw).map {
                    ConnectionTarget(it.name, it.hosts, it.port, it.fp)
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun saveRecentTarget(context: Context, target: ConnectionTarget): List<ConnectionTarget> {
            val existing = loadRecentTargets(context).filterNot {
                it.hosts.firstOrNull() == target.hosts.firstOrNull() && it.port == target.port
            }
            val updated = (listOf(target) + existing).take(5)
            val serialized = json.encodeToString(
                updated.map { SavedTarget(it.name, it.hosts, it.port, it.expectedFingerprint) }
            )
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LIST, serialized)
                .apply()
            return updated
        }
    }
}
