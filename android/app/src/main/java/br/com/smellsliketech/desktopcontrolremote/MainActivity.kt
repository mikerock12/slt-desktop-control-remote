package br.com.smellsliketech.desktopcontrolremote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import br.com.smellsliketech.desktopcontrolremote.protocol.ClientState
import br.com.smellsliketech.desktopcontrolremote.protocol.ConnectionTarget
import br.com.smellsliketech.desktopcontrolremote.ui.BiometricEnrollmentDialog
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

class MainActivity : FragmentActivity() {
    private val client = RemoteSessionService.client
    private lateinit var credentialStore: BiometricCredentialStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        credentialStore = BiometricCredentialStore(this)

        setContent {
            SltTheme {
                val scope = rememberCoroutineScope()
                val clientState by client.state.collectAsState()

                var showScanner by remember { mutableStateOf(false) }
                var pendingTarget by remember { mutableStateOf<ConnectionTarget?>(null) }
                var connectedTarget by remember { mutableStateOf<ConnectionTarget?>(null) }
                var pendingPassword by remember { mutableStateOf<String?>(null) }
                var authError by remember { mutableStateOf<String?>(null) }
                var authInProgress by remember { mutableStateOf(false) }
                var showBiometricOffer by remember { mutableStateOf(false) }
                var wasConnected by remember { mutableStateOf(false) }
                var credentialVersion by remember { mutableStateOf(0) }
                var recentTargets by remember { mutableStateOf(loadRecentTargets(this)) }

                val cameraPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        showScanner = true
                    } else {
                        Toast.makeText(this, "Permissão de câmera necessária para ler o QR Code.", Toast.LENGTH_LONG).show()
                    }
                }
                val notificationPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { }

                fun requestNotificationPermission() {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                fun connect(target: ConnectionTarget, password: String, fromBiometric: Boolean = false) {
                    authError = null
                    pendingPassword = if (fromBiometric) null else password
                    authInProgress = true
                    requestNotificationPermission()
                    scope.launch {
                        client.connect(target, password)
                    }
                }

                fun biometricPromptInfo(enrolling: Boolean) = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(if (enrolling) "Ativar login com digital" else "Entrar com sua digital")
                    .setSubtitle(if (enrolling) "Confirme sua digital para proteger a senha deste PC" else "Desbloqueie o acesso ao PC")
                    .setNegativeButtonText(if (enrolling) "Cancelar" else "Usar senha")
                    .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .build()

                fun startBiometricLogin(target: ConnectionTarget) {
                    try {
                        authInProgress = true
                        authError = null
                        val prompt = BiometricPrompt(
                            this@MainActivity,
                            ContextCompat.getMainExecutor(this@MainActivity),
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                    authInProgress = false
                                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                                    ) {
                                        authError = errString.toString()
                                    }
                                }

                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                    try {
                                        val password = credentialStore.decrypt(
                                            target,
                                            requireNotNull(result.cryptoObject)
                                        )
                                        connect(target, password, fromBiometric = true)
                                    } catch (e: Exception) {
                                        if (e is KeyPermanentlyInvalidatedException) {
                                            credentialStore.resetKeystore()
                                        } else {
                                            credentialStore.remove(target)
                                        }
                                        credentialVersion++
                                        authInProgress = false
                                        authError = "A digital mudou ou a credencial expirou. Digite a senha do PC para cadastrá-la novamente."
                                    }
                                }
                            }
                        )
                        prompt.authenticate(biometricPromptInfo(false), credentialStore.decryptionCryptoObject(target))
                    } catch (e: Exception) {
                        if (e is KeyPermanentlyInvalidatedException) {
                            credentialStore.resetKeystore()
                        } else {
                            credentialStore.remove(target)
                        }
                        credentialVersion++
                        authInProgress = false
                        authError = "Não foi possível abrir o login biométrico. Digite a senha do PC."
                    }
                }

                fun selectTarget(target: ConnectionTarget) {
                    pendingTarget = target
                    authError = null
                    if (credentialStore.hasCredential(target) && credentialStore.canAuthenticate()) {
                        startBiometricLogin(target)
                    }
                }

                fun deleteRecentTarget(target: ConnectionTarget) {
                    val updated = removeRecentTarget(this@MainActivity, target)
                    recentTargets = updated
                    if (RecentTargetsStore.shouldDeleteBiometricCredential(updated, target) { credentialStore.targetId(it) }) {
                        credentialStore.remove(target)
                        credentialVersion++
                    }
                    if (pendingTarget != null && RecentTargetsStore.isSameEntry(pendingTarget!!, target)) {
                        pendingTarget = null
                        authError = null
                    }
                    Toast.makeText(this@MainActivity, "${target.name} removido dos recentes.", Toast.LENGTH_SHORT).show()
                }

                fun clearAllRecentTargets() {
                    clearRecentTargets(this@MainActivity)
                    recentTargets = emptyList()
                    credentialStore.removeAll()
                    credentialVersion++
                    Toast.makeText(this@MainActivity, "Lista de PCs recentes limpa.", Toast.LENGTH_SHORT).show()
                }

                fun enrollBiometric(target: ConnectionTarget, password: String) {
                    try {
                        val prompt = BiometricPrompt(
                            this@MainActivity,
                            ContextCompat.getMainExecutor(this@MainActivity),
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                    showBiometricOffer = false
                                    pendingPassword = null
                                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                                    ) {
                                        Toast.makeText(this@MainActivity, errString, Toast.LENGTH_LONG).show()
                                    }
                                }

                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                    try {
                                        credentialStore.save(target, requireNotNull(result.cryptoObject), password)
                                        credentialVersion++
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Digital ativada. Nos próximos acessos, toque neste PC e confirme sua digital.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } catch (_: Exception) {
                                        Toast.makeText(this@MainActivity, "Não foi possível salvar o login biométrico.", Toast.LENGTH_LONG).show()
                                    }
                                    showBiometricOffer = false
                                    pendingPassword = null
                                }
                            }
                        )
                        prompt.authenticate(biometricPromptInfo(true), credentialStore.encryptionCryptoObject())
                    } catch (_: Exception) {
                        showBiometricOffer = false
                        pendingPassword = null
                        Toast.makeText(this@MainActivity, "Login biométrico indisponível neste aparelho.", Toast.LENGTH_LONG).show()
                    }
                }

                LaunchedEffect(clientState) {
                    when (val state = clientState) {
                        is ClientState.Connected -> {
                            wasConnected = true
                            // Start foreground service only once authenticated to prevent fast-fail FGS ANR
                            RemoteSessionService.start(this@MainActivity)
                            val target = pendingTarget ?: connectedTarget
                            if (target != null) {
                                val savedTarget = target.copy(name = state.pcName)
                                recentTargets = saveRecentTarget(this@MainActivity, savedTarget)
                                connectedTarget = savedTarget
                                if (credentialStore.canAuthenticate() && pendingPassword != null) {
                                    showBiometricOffer = true
                                }
                            }
                            pendingTarget = null
                            pendingPassword = if (showBiometricOffer) pendingPassword else null
                            authError = null
                            authInProgress = false
                            showScanner = false
                        }
                        is ClientState.Error -> {
                            authError = state.message
                            authInProgress = false
                            pendingPassword = null
                            if (wasConnected) {
                                wasConnected = false
                                RemoteSessionService.stop(this@MainActivity)
                            }
                        }
                        is ClientState.Disconnected -> {
                            if (wasConnected) {
                                wasConnected = false
                                showBiometricOffer = false
                                pendingPassword = null
                                RemoteSessionService.stop(this@MainActivity)
                            }
                        }
                        else -> Unit
                    }
                }

                when {
                    clientState is ClientState.Connected -> {
                        RemoteControlScreen(
                            client = client,
                            sessionState = clientState as ClientState.Connected,
                            onDisconnect = {
                                showBiometricOffer = false
                                pendingPassword = null
                                RemoteSessionService.stop(this@MainActivity)
                            }
                        )
                    }
                    showScanner -> {
                        QrScannerScreen(
                            onQrScanned = { qr ->
                                showScanner = false
                                selectTarget(
                                    ConnectionTarget(
                                        name = qr.name,
                                        hosts = qr.candidateHosts(),
                                        port = qr.port,
                                        expectedFingerprint = qr.fp
                                    )
                                )
                            },
                            onClose = { showScanner = false }
                        )
                    }
                    else -> {
                        HomeScreen(
                            recentTargets = recentTargets,
                            hasBiometricCredential = { target ->
                                credentialVersion
                                credentialStore.hasCredential(target)
                            },
                            onScanQrClick = {
                                val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                if (granted) showScanner = true else cameraPermLauncher.launch(Manifest.permission.CAMERA)
                            },
                            onManualTargetSelected = { selectTarget(it) },
                            onRecentSelected = { selectTarget(it) },
                            onRecentDelete = { deleteRecentTarget(it) },
                            onClearAllRecents = { clearAllRecentTargets() }
                        )
                    }
                }

                val target = pendingTarget
                if (target != null && clientState !is ClientState.Connected && !authInProgress) {
                    PasswordPromptDialog(
                        target = target,
                        isConnecting = clientState is ClientState.Connecting,
                        errorMessage = authError,
                        showBiometricButton = credentialStore.hasCredential(target) && credentialStore.canAuthenticate(),
                        onConnect = { connect(target, it) },
                        onBiometricClick = { startBiometricLogin(target) },
                        onDismiss = {
                            pendingTarget = null
                            pendingPassword = null
                            authError = null
                        }
                    )
                }

                val enrollmentTarget = connectedTarget
                val enrollmentPassword = pendingPassword
                if (showBiometricOffer && enrollmentTarget != null && enrollmentPassword != null) {
                    BiometricEnrollmentDialog(
                        targetName = enrollmentTarget.name,
                        onEnable = { enrollBiometric(enrollmentTarget, enrollmentPassword) },
                        onDismiss = {
                            showBiometricOffer = false
                            pendingPassword = null
                        }
                    )
                }
            }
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

        private fun persistRecentTargets(context: Context, targets: List<ConnectionTarget>) {
            val serialized = json.encodeToString(
                targets.map { SavedTarget(it.name, it.hosts, it.port, it.expectedFingerprint) }
            )
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LIST, serialized)
                .apply()
        }

        private fun saveRecentTarget(context: Context, target: ConnectionTarget): List<ConnectionTarget> {
            val updated = RecentTargetsStore.upsertRecentTarget(loadRecentTargets(context), target, maxItems = 5)
            persistRecentTargets(context, updated)
            return updated
        }

        private fun removeRecentTarget(context: Context, target: ConnectionTarget): List<ConnectionTarget> {
            val updated = RecentTargetsStore.removeRecentTarget(loadRecentTargets(context), target)
            persistRecentTargets(context, updated)
            return updated
        }

        private fun clearRecentTargets(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LIST)
                .apply()
        }
    }
}
