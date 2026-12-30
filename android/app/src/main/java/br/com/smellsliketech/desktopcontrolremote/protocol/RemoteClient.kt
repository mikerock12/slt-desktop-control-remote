package br.com.smellsliketech.desktopcontrolremote.protocol

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64

data class ConnectionTarget(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val expectedFingerprint: String? = null
)

sealed interface ClientState {
    data object Disconnected : ClientState
    data class Connecting(val targetName: String) : ClientState
    data class Connected(
        val pcName: String,
        val host: String,
        val port: Int,
        val screenWidth: Int,
        val screenHeight: Int,
        val monitors: List<MonitorDescriptor>,
        val activeMonitor: Int,
        val fps: Int = 0
    ) : ClientState
    data class Error(val message: String, val isAuthError: Boolean = false) : ClientState
}

data class FrameSnapshot(
    val imageBitmap: ImageBitmap,
    val screenWidth: Int,
    val screenHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
    val cursorXNorm: Float,
    val cursorYNorm: Float,
    val textFocused: Boolean
)

class RemoteDesktopClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var socket: Socket? = null
    private var output: DataOutputStream? = null
    private var channel: EncryptedChannel? = null
    private var readerJob: Job? = null
    private var writerJob: Job? = null
    private var outboundQueue: Channel<ControlMessage>? = null

    private val _state = MutableStateFlow<ClientState>(ClientState.Disconnected)
    val state: StateFlow<ClientState> = _state.asStateFlow()

    private val _frame = MutableStateFlow<FrameSnapshot?>(null)
    val frame: StateFlow<FrameSnapshot?> = _frame.asStateFlow()

    private val _textFocusEvents = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    val textFocusEvents: SharedFlow<Boolean> = _textFocusEvents.asSharedFlow()

    suspend fun connect(target: ConnectionTarget, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        disconnectInternal()
        _state.value = ClientState.Connecting(target.name)

        var lastConnError: Exception? = null
        var connectedSocket: Socket? = null
        var connectedHost = target.hosts.firstOrNull().orEmpty()

        for (candidate in target.hosts) {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(candidate, target.port), 4_000)
                s.soTimeout = 15_000
                connectedSocket = s
                connectedHost = candidate
                break
            } catch (e: Exception) {
                lastConnError = e
            }
        }

        val sock = connectedSocket ?: run {
            val msg = "Não foi possível alcançar o PC na rede local (${target.hosts.joinToString(", ")}:${target.port}). Verifique se PC e celular estão no mesmo Wi-Fi e se o Firewall permite a porta. (${lastConnError?.message ?: "sem resposta"})"
            _state.value = ClientState.Error(msg, isAuthError = false)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        try {
            val input = DataInputStream(BufferedInputStream(sock.getInputStream(), 65536))
            val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), 65536))

            val helloBytes = FrameCodec.readFrame(input)
                ?: throw IllegalStateException("O PC encerrou a conexão antes da autenticação.")
            val hello = ProtocolConstants.json.decodeFromString<HelloServerMessage>(helloBytes.decodeToString())

            if (hello.type == "auth_error") {
                val msg = hello.message ?: "Acesso temporariamente bloqueado."
                sock.close()
                _state.value = ClientState.Error(msg, isAuthError = true)
                return@withContext Result.failure(SecurityException(msg))
            }
            if (hello.type != "hello_server") {
                throw IllegalStateException("Resposta inesperada do servidor.")
            }

            val b64Dec = Base64.getDecoder()
            val b64Enc = Base64.getEncoder()
            val hostPubBytes = b64Dec.decode(hello.hostPubKey)
            val actualFp = SessionCrypto.computeFingerprintHex(hostPubBytes)

            if (!target.expectedFingerprint.isNullOrBlank() &&
                !actualFp.equals(target.expectedFingerprint, ignoreCase = true)
            ) {
                sock.close()
                val msg = "Falha de segurança: a impressão digital do PC não corresponde ao QR Code escaneado."
                _state.value = ClientState.Error(msg, isAuthError = false)
                return@withContext Result.failure(SecurityException(msg))
            }

            val nonceS = b64Dec.decode(hello.nonceS)
            val salt = b64Dec.decode(hello.salt)
            val clientKeyPair = SessionCrypto.generateEphemeralP256KeyPair()
            val clientPubBytes = clientKeyPair.public.encoded
            val nonceC = SessionCrypto.randomBytes(32)

            val pwKey = SessionCrypto.derivePasswordKey(password, salt, hello.iterations)
            val transcript = SessionCrypto.buildTranscript(hello.sid, nonceS, nonceC, hostPubBytes, clientPubBytes)
            val clientProof = SessionCrypto.computeClientProof(pwKey, transcript)

            val deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Celular Android" }
            val helloClient = HelloClientMessage(
                clientPubKey = b64Enc.encodeToString(clientPubBytes),
                nonceC = b64Enc.encodeToString(nonceC),
                authProof = b64Enc.encodeToString(clientProof),
                deviceName = deviceLabel
            )
            val helloClientBytes = ProtocolConstants.json.encodeToString(helloClient).toByteArray(Charsets.UTF_8)
            FrameCodec.writeFrame(out, helloClientBytes)

            val authRespBytes = FrameCodec.readFrame(input)
                ?: throw IllegalStateException("Conexão fechada durante verificação da senha.")
            val authResp = ProtocolConstants.json.decodeFromString<AuthResponseMessage>(authRespBytes.decodeToString())

            if (authResp.type != "auth_ok") {
                val msg = authResp.message ?: "Senha incorreta."
                sock.close()
                _state.value = ClientState.Error(msg, isAuthError = true)
                return@withContext Result.failure(SecurityException(msg))
            }

            val expectedServerProof = SessionCrypto.computeServerProof(pwKey, transcript)
            val receivedServerProof = b64Dec.decode(authResp.serverProof.orEmpty())
            if (!SessionCrypto.constantTimeEquals(expectedServerProof, receivedServerProof)) {
                sock.close()
                val msg = "Falha de verificação criptográfica do servidor."
                _state.value = ClientState.Error(msg, isAuthError = true)
                return@withContext Result.failure(SecurityException(msg))
            }

            val rawShared = SessionCrypto.deriveRawSharedSecret(clientKeyPair, hostPubBytes)
            val keys = SessionCrypto.deriveSessionKeys(rawShared, nonceS, nonceC)
            rawShared.fill(0)
            pwKey.fill(0)

            val encChannel = EncryptedChannel(
                txKey = keys.clientToServerKey,
                txPrefix = SessionCrypto.C2S_NONCE_PREFIX,
                rxKey = keys.serverToClientKey,
                rxPrefix = SessionCrypto.S2C_NONCE_PREFIX
            )

            sock.soTimeout = 0 // switch to continuous streaming mode
            socket = sock
            output = out
            channel = encChannel

            val connectedState = ClientState.Connected(
                pcName = hello.pcName.ifBlank { target.name },
                host = connectedHost,
                port = target.port,
                screenWidth = authResp.screenWidth,
                screenHeight = authResp.screenHeight,
                monitors = hello.monitors,
                activeMonitor = hello.activeMonitor
            )
            _state.value = connectedState

            startWriterLoop(out, encChannel)
            startReaderLoop(input, encChannel)
            Result.success(Unit)
        } catch (e: Exception) {
            try { sock.close() } catch (_: Exception) {}
            val msg = e.message ?: "Erro de conexão."
            _state.value = ClientState.Error(msg, isAuthError = false)
            Result.failure(e)
        }
    }

    private fun startWriterLoop(out: DataOutputStream, encChannel: EncryptedChannel) {
        writerJob?.cancel()
        outboundQueue?.close()
        val queue = Channel<ControlMessage>(capacity = Channel.UNLIMITED)
        outboundQueue = queue

        writerJob = scope.launch {
            try {
                for (firstMsg in queue) {
                    var toSend = firstMsg
                    // Coalesce consecutive mouse moves so gesture bursts never stall the writer
                    if (toSend.t == "mm") {
                        while (true) {
                            val next = queue.tryReceive().getOrNull() ?: break
                            if (next.t == "mm") {
                                toSend = next
                            } else {
                                writeEncryptedControl(out, encChannel, toSend)
                                toSend = next
                                if (toSend.t != "mm") break
                            }
                        }
                    }
                    writeEncryptedControl(out, encChannel, toSend)
                }
            } catch (_: Exception) {
                // Socket closed or broken; reader loop handles disconnect state
            }
        }
    }

    private fun writeEncryptedControl(
        out: DataOutputStream,
        encChannel: EncryptedChannel,
        msg: ControlMessage
    ) {
        val plain = FrameCodec.encodeJsonControl(msg)
        val encrypted = encChannel.encrypt(plain)
        FrameCodec.writeFrame(out, encrypted)
    }

    private fun startReaderLoop(input: DataInputStream, encChannel: EncryptedChannel) {
        readerJob?.cancel()
        readerJob = scope.launch {
            var fpsCounter = 0
            var fpsWindowStart = System.currentTimeMillis()
            val decodeOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }

            try {
                while (isActive) {
                    val encrypted = FrameCodec.readFrame(input) ?: break
                    val plaintext = encChannel.decrypt(encrypted)
                    if (plaintext.isEmpty()) continue

                    when (plaintext[0]) {
                        ProtocolConstants.MSG_TYPE_VIDEO_FRAME -> {
                            val pkt = FrameCodec.decodeVideoFrame(plaintext) ?: continue
                            val bmp = BitmapFactory.decodeByteArray(pkt.jpegBytes, 0, pkt.jpegBytes.size, decodeOpts)
                                ?: continue
                            val imgW = if (pkt.imageWidth > 0) pkt.imageWidth else bmp.width
                            val imgH = if (pkt.imageHeight > 0) pkt.imageHeight else bmp.height
                            val screenW = if (pkt.screenWidth > 0) pkt.screenWidth else imgW
                            val screenH = if (pkt.screenHeight > 0) pkt.screenHeight else imgH

                            // Pre-wrap ImageBitmap on IO dispatcher to keep UI draw path lightweight
                            val imageBitmap = bmp.asImageBitmap()
                            _frame.value = FrameSnapshot(
                                imageBitmap = imageBitmap,
                                screenWidth = screenW,
                                screenHeight = screenH,
                                imageWidth = imgW,
                                imageHeight = imgH,
                                cursorXNorm = (pkt.cursorXNorm / 10000f).coerceIn(0f, 1f),
                                cursorYNorm = (pkt.cursorYNorm / 10000f).coerceIn(0f, 1f),
                                textFocused = pkt.textFocused
                            )

                            fpsCounter++
                            val now = System.currentTimeMillis()
                            if (now - fpsWindowStart >= 1000) {
                                val current = _state.value
                                if (current is ClientState.Connected) {
                                    _state.value = current.copy(
                                        screenWidth = screenW,
                                        screenHeight = screenH,
                                        fps = fpsCounter
                                    )
                                }
                                fpsCounter = 0
                                fpsWindowStart = now
                            }
                        }

                        ProtocolConstants.MSG_TYPE_JSON_CONTROL -> {
                            val jsonStr = String(plaintext, 1, plaintext.size - 1, Charsets.UTF_8)
                            val msg = ProtocolConstants.json.decodeFromString<ControlMessage>(jsonStr)
                            when (msg.t) {
                                "focus" -> {
                                    msg.editable?.let { _textFocusEvents.tryEmit(it) }
                                }
                                "monitors" -> {
                                    val current = _state.value
                                    if (current is ClientState.Connected) {
                                        _state.value = current.copy(
                                            activeMonitor = msg.active ?: current.activeMonitor,
                                            monitors = msg.list ?: current.monitors
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // disconnect handled in finally
            } finally {
                if (_state.value is ClientState.Connected) {
                    _state.value = ClientState.Disconnected
                }
            }
        }
    }

    fun sendControl(msg: ControlMessage) {
        outboundQueue?.trySend(msg)
    }

    fun sendMouseMove(normX: Double, normY: Double) =
        sendControl(ControlMessage(t = "mm", x = normX.coerceIn(0.0, 1.0), y = normY.coerceIn(0.0, 1.0)))

    fun sendMouseDown(button: Int, normX: Double, normY: Double) =
        sendControl(ControlMessage(t = "md", b = button, x = normX.coerceIn(0.0, 1.0), y = normY.coerceIn(0.0, 1.0)))

    fun sendMouseUp(button: Int, normX: Double, normY: Double) =
        sendControl(ControlMessage(t = "mu", b = button, x = normX.coerceIn(0.0, 1.0), y = normY.coerceIn(0.0, 1.0)))

    fun sendMouseClick(button: Int, count: Int, normX: Double, normY: Double) =
        sendControl(ControlMessage(t = "mc", b = button, c = count, x = normX.coerceIn(0.0, 1.0), y = normY.coerceIn(0.0, 1.0)))

    fun sendMouseScroll(dx: Int, dy: Int, normX: Double, normY: Double) =
        sendControl(ControlMessage(t = "ms", dx = dx, dy = dy, x = normX.coerceIn(0.0, 1.0), y = normY.coerceIn(0.0, 1.0)))

    fun sendText(text: String) {
        if (text.isNotEmpty()) sendControl(ControlMessage(t = "txt", s = text))
    }

    fun sendSpecialKey(key: String, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, win: Boolean = false) =
        sendControl(ControlMessage(t = "key", k = key, ctrl = ctrl, alt = alt, shift = shift, win = win))

    fun sendKeyCombo(vararg keys: String) =
        sendControl(ControlMessage(t = "combo", keys = keys.toList()))

    fun sendStreamConfig(quality: Int? = null, fps: Int? = null, scale: Double? = null, monitor: Int? = null) =
        sendControl(ControlMessage(t = "cfg", quality = quality, fps = fps, scale = scale, monitor = monitor))

    fun disconnect() {
        _state.value = ClientState.Disconnected
        scope.launch {
            try {
                outboundQueue?.trySend(ControlMessage(t = "bye", reason = "user"))
            } catch (_: Exception) {}
            disconnectInternal()
        }
    }

    private fun disconnectInternal() {
        readerJob?.cancel()
        readerJob = null
        writerJob?.cancel()
        writerJob = null
        outboundQueue?.close()
        outboundQueue = null
        channel = null
        output = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        _frame.value = null
    }

    fun close() {
        disconnectInternal()
        scope.cancel()
    }
}
