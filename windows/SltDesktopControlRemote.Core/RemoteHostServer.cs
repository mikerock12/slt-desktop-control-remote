using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace SltDesktopControlRemote.Core;

public sealed record CapturedFrame(
    int ScreenWidth,
    int ScreenHeight,
    int ImageWidth,
    int ImageHeight,
    int CursorX,
    int CursorY,
    bool CursorVisible,
    int MonitorId,
    byte[] JpegBytes
);

public interface IScreenCapturer
{
    List<MonitorDescriptor> GetMonitors();
    CapturedFrame? Capture(int monitorId, int jpegQuality, double scale);
}

public interface IInputInjector
{
    void MoveMouseNormalized(int monitorId, double normX, double normY);
    void MouseDownNormalized(int monitorId, int button, double normX, double normY);
    void MouseUpNormalized(int monitorId, int button, double normX, double normY);
    void MouseClickNormalized(int monitorId, int button, int count, double normX, double normY);
    void MouseScroll(int monitorId, int deltaX, int deltaY, double normX, double normY);
    void TypeUnicodeText(string text);
    void SendSpecialKey(string keyName, bool ctrl, bool alt, bool shift, bool win);
    void SendKeyCombo(IReadOnlyList<string> keys);
}

public interface ITextFocusDetector
{
    (bool IsEditable, string Reason) DetectTextInputFocus();
}

public sealed record ClientSessionInfo(
    string DeviceName,
    string RemoteIp,
    DateTimeOffset ConnectedAtUtc
);

public sealed class RemoteHostServer : IDisposable
{
    private readonly IScreenCapturer _capturer;
    private readonly IInputInjector _input;
    private readonly ITextFocusDetector _focusDetector;
    private readonly HostIdentity _identity;
    private readonly AuthRateLimiter _rateLimiter = new();
    private readonly byte[] _passwordSalt = RandomNumberGenerator.GetBytes(16);
    private readonly byte[] _passwordKey;

    private TcpListener? _listener;
    private CancellationTokenSource? _serverCts;
    private CancellationTokenSource? _clientCts;
    private Task? _acceptLoopTask;
    private readonly object _sessionLock = new();

    public string SessionId { get; } = Convert.ToHexString(RandomNumberGenerator.GetBytes(8)).ToLowerInvariant();
    public int ListeningPort { get; private set; }
    public string PcName { get; }
    public string FingerprintHex => _identity.FingerprintHex;
    public byte[] ExportIdentityPrivateKey() => _identity.ExportPrivateKey();
    public ClientSessionInfo? ActiveClient { get; private set; }
    public bool IsRunning => _listener is not null;

    public event Action<string>? Log;
    public event Action<ClientSessionInfo?>? ClientChanged;
    public event Action<int, long>? StreamStatsUpdated; // fps, frameBytes

    public RemoteHostServer(
        string password,
        IScreenCapturer capturer,
        IInputInjector input,
        ITextFocusDetector focusDetector,
        string? pcName = null,
        byte[]? identityPrivateKey = null)
    {
        var validation = PasswordPolicy.Validate(password);
        if (!validation.IsValid)
            throw new ArgumentException(validation.Summary, nameof(password));

        _capturer = capturer;
        _input = input;
        _identity = new HostIdentity(identityPrivateKey);
        _focusDetector = focusDetector;
        PcName = string.IsNullOrWhiteSpace(pcName) ? Environment.MachineName : pcName;
        _passwordKey = SessionCrypto.DerivePasswordKey(password, _passwordSalt, SessionCrypto.Pbkdf2Iterations);
    }

    public int Start(int preferredPort = ProtocolConstants.DefaultPort)
    {
        if (_listener is not null)
            throw new InvalidOperationException("Server is already running.");

        TcpListener listener;
        if (preferredPort == 0)
        {
            listener = new TcpListener(IPAddress.Any, 0) { ExclusiveAddressUse = true };
            listener.Start();
        }
        else
        {
            var selection = PortSelector.SelectAvailablePort(preferredPort, allowCustomPort: true);
            if (selection.ChangedFromPreferred)
            {
                Log?.Invoke(selection.Reason);
            }

            listener = BindExclusiveWithFallback(selection.Port);
        }

        _listener = listener;
        ListeningPort = ((IPEndPoint)listener.LocalEndpoint).Port;
        _serverCts = new CancellationTokenSource();
        _acceptLoopTask = Task.Run(() => AcceptLoopAsync(_serverCts.Token));
        Log?.Invoke($"Servidor LAN iniciado na porta {ListeningPort}.");
        return ListeningPort;
    }

    private static TcpListener BindExclusiveWithFallback(int initialPort)
    {
        var candidates = new List<int> { initialPort };
        for (var p = PortSelector.PreferredRangeStart; p <= PortSelector.PreferredRangeEnd; p++)
        {
            if (p != initialPort && !PortSelector.IsReservedPort(p))
                candidates.Add(p);
        }

        SocketException? lastEx = null;
        foreach (var port in candidates)
        {
            TcpListener? candidate = null;
            try
            {
                candidate = new TcpListener(IPAddress.Any, port) { ExclusiveAddressUse = true };
                candidate.Start();
                return candidate;
            }
            catch (SocketException ex)
            {
                lastEx = ex;
                try { candidate?.Stop(); } catch { /* ignore */ }
            }
        }

        throw new InvalidOperationException(
            $"Não foi possível reservar uma porta TCP livre ({lastEx?.Message ?? "todas ocupadas"}).");
    }

    public QrConnectionPayload BuildQrPayload(string primaryIp, IEnumerable<string>? allIps = null)
    {
        var hosts = (allIps ?? [primaryIp])
            .Where(ip => !string.IsNullOrWhiteSpace(ip))
            .Distinct(StringComparer.Ordinal)
            .ToList();
        if (!hosts.Contains(primaryIp, StringComparer.Ordinal))
            hosts.Insert(0, primaryIp);

        return new QrConnectionPayload(
            V: ProtocolConstants.ProtocolVersion,
            App: ProtocolConstants.AppId,
            Name: PcName,
            Host: primaryIp,
            Hosts: hosts,
            Port: ListeningPort,
            Sid: SessionId,
            Fp: _identity.FingerprintHex
        );
    }

    public void DisconnectCurrentClient()
    {
        lock (_sessionLock)
        {
            _clientCts?.Cancel();
        }
    }

    public async Task StopAsync()
    {
        DisconnectCurrentClient();
        _serverCts?.Cancel();
        try { _listener?.Stop(); } catch { /* ignore */ }
        _listener = null;

        if (_acceptLoopTask is not null)
        {
            try { await _acceptLoopTask.WaitAsync(TimeSpan.FromSeconds(2)); } catch { /* ignore */ }
            _acceptLoopTask = null;
        }
        Log?.Invoke("Servidor encerrado.");
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener is not null)
        {
            TcpClient? tcp = null;
            try
            {
                tcp = await _listener.AcceptTcpClientAsync(ct);
                tcp.NoDelay = true;
                tcp.ReceiveTimeout = 0;
                tcp.SendTimeout = 10_000;
                _ = Task.Run(() => HandleClientConnectionAsync(tcp, ct), ct);
            }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (Exception ex)
            {
                tcp?.Dispose();
                Log?.Invoke($"Erro ao aceitar conexão: {ex.Message}");
            }
        }
    }

    private async Task HandleClientConnectionAsync(TcpClient tcp, CancellationToken serverCt)
    {
        var remoteIp = (tcp.Client.RemoteEndPoint as IPEndPoint)?.Address.ToString() ?? "desconhecido";
        using (tcp)
        {
            var stream = tcp.GetStream();
            try
            {
                if (_rateLimiter.IsLocked(out var retrySec))
                {
                    await SendPlainJsonAsync(stream, new AuthErrorMessage(
                        "auth_error", "locked", $"Muitas tentativas inválidas. Aguarde {retrySec}s.", 0, retrySec), serverCt);
                    Log?.Invoke($"Tentativa bloqueada de {remoteIp} (cooldown {retrySec}s).");
                    return;
                }

                var nonceS = RandomNumberGenerator.GetBytes(32);
                var monitors = _capturer.GetMonitors();
                var activeMonitor = monitors.FirstOrDefault(m => m.Primary)?.Id ?? (monitors.Count > 0 ? monitors[0].Id : 0);

                var helloServer = new HelloServerMessage(
                    Type: "hello_server",
                    V: ProtocolConstants.ProtocolVersion,
                    Sid: SessionId,
                    PcName: PcName,
                    HostPubKey: _identity.PublicKeyBase64,
                    NonceS: Convert.ToBase64String(nonceS),
                    Salt: Convert.ToBase64String(_passwordSalt),
                    Iterations: SessionCrypto.Pbkdf2Iterations,
                    Monitors: monitors,
                    ActiveMonitor: activeMonitor
                );
                await SendPlainJsonAsync(stream, helloServer, serverCt);

                using var handshakeTimeout = CancellationTokenSource.CreateLinkedTokenSource(serverCt);
                handshakeTimeout.CancelAfter(TimeSpan.FromSeconds(15));
                var clientFrame = await FrameCodec.ReadFrameAsync(stream, handshakeTimeout.Token);
                if (clientFrame is null) return;

                var helloClient = JsonSerializer.Deserialize<HelloClientMessage>(clientFrame, ProtocolConstants.JsonOptions);
                if (helloClient is null || helloClient.Type != "hello_client")
                {
                    await SendPlainJsonAsync(stream, new AuthErrorMessage("auth_error", "bad_protocol", "Mensagem de autenticação inválida."), serverCt);
                    return;
                }

                byte[] clientPubKey;
                byte[] nonceC;
                byte[] receivedProof;
                try
                {
                    clientPubKey = Convert.FromBase64String(helloClient.ClientPubKey);
                    nonceC = Convert.FromBase64String(helloClient.NonceC);
                    receivedProof = Convert.FromBase64String(helloClient.AuthProof);
                }
                catch
                {
                    await SendPlainJsonAsync(stream, new AuthErrorMessage("auth_error", "bad_encoding", "Campos criptográficos inválidos."), serverCt);
                    return;
                }

                if (nonceC.Length != 32 || receivedProof.Length != 32)
                {
                    await SendPlainJsonAsync(stream, new AuthErrorMessage("auth_error", "bad_params", "Tamanho de nonce ou prova inválido."), serverCt);
                    return;
                }

                var transcript = SessionCrypto.BuildTranscript(SessionId, nonceS, nonceC, _identity.PublicKeySpki, clientPubKey);
                var expectedProof = SessionCrypto.ComputeClientProof(_passwordKey, transcript);

                if (!CryptographicOperations.FixedTimeEquals(expectedProof, receivedProof))
                {
                    var (locked, remaining, retryAfter) = _rateLimiter.RecordFailure();
                    var err = locked
                        ? new AuthErrorMessage("auth_error", "locked", $"Senha incorreta. Bloqueado por {retryAfter}s.", 0, retryAfter)
                        : new AuthErrorMessage("auth_error", "invalid_password", $"Senha incorreta. Restam {remaining} tentativa(s).", remaining, null);
                    await SendPlainJsonAsync(stream, err, serverCt);
                    Log?.Invoke($"Senha inválida de {remoteIp} ({helloClient.DeviceName}).");
                    return;
                }

                _rateLimiter.RecordSuccess();
                var rawShared = _identity.DeriveRawSharedSecret(clientPubKey);
                var keys = SessionCrypto.DeriveSessionKeys(rawShared, nonceS, nonceC);
                CryptographicOperations.ZeroMemory(rawShared);

                var serverProof = SessionCrypto.ComputeServerProof(_passwordKey, transcript);
                var primaryMon = monitors.FirstOrDefault(m => m.Id == activeMonitor) ?? monitors.FirstOrDefault();
                await SendPlainJsonAsync(stream, new AuthOkMessage(
                    Type: "auth_ok",
                    ServerProof: Convert.ToBase64String(serverProof),
                    ScreenWidth: primaryMon?.Width ?? 1920,
                    ScreenHeight: primaryMon?.Height ?? 1080
                ), serverCt);

                // Replace any previous active client session cleanly
                CancellationTokenSource sessionCts;
                lock (_sessionLock)
                {
                    _clientCts?.Cancel();
                    sessionCts = CancellationTokenSource.CreateLinkedTokenSource(serverCt);
                    _clientCts = sessionCts;
                }

                var clientName = string.IsNullOrWhiteSpace(helloClient.DeviceName) ? "Celular Android" : helloClient.DeviceName.Trim();
                var info = new ClientSessionInfo(clientName, remoteIp, DateTimeOffset.UtcNow);
                ActiveClient = info;
                ClientChanged?.Invoke(info);
                Log?.Invoke($"Conectado e criptografado (AES-256-GCM): {clientName} ({remoteIp}).");

                using var channel = new EncryptedChannel(
                    txKey: keys.ServerToClientKey,
                    txPrefix: SessionCrypto.S2CNoncePrefix,
                    rxKey: keys.ClientToServerKey,
                    rxPrefix: SessionCrypto.C2SNoncePrefix
                );

                await RunAuthenticatedSessionAsync(stream, channel, activeMonitor, sessionCts.Token);
            }
            catch (OperationCanceledException)
            {
                // normal shutdown or disconnect
            }
            catch (Exception ex)
            {
                Log?.Invoke($"Sessão encerrada ({remoteIp}): {ex.Message}");
            }
            finally
            {
                if (ActiveClient?.RemoteIp == remoteIp)
                {
                    ActiveClient = null;
                    ClientChanged?.Invoke(null);
                    Log?.Invoke($"Dispositivo desconectado ({remoteIp}).");
                }
            }
        }
    }

    private async Task RunAuthenticatedSessionAsync(
        NetworkStream stream,
        EncryptedChannel channel,
        int initialMonitor,
        CancellationToken ct)
    {
        var sendLock = new SemaphoreSlim(1, 1);
        var activeMonitor = initialMonitor;
        var quality = 72;
        var targetFps = 24;
        var scale = 0.85;
        var lastEditableState = false;

        async Task SendEncryptedAsync(byte[] plaintext, CancellationToken token)
        {
            var encrypted = channel.Encrypt(plaintext);
            await sendLock.WaitAsync(token);
            try
            {
                await FrameCodec.WriteFrameAsync(stream, encrypted, token);
            }
            finally
            {
                sendLock.Release();
            }
        }

        async Task CheckAndNotifyFocusAsync(bool forceIfEditable, CancellationToken token)
        {
            var (editable, reason) = _focusDetector.DetectTextInputFocus();
            if (editable != lastEditableState || (forceIfEditable && editable))
            {
                lastEditableState = editable;
                var msg = FrameCodec.EncodeJsonControl(new ControlMessage
                {
                    T = "focus",
                    Editable = editable,
                    Reason = reason
                });
                await SendEncryptedAsync(msg, token);
            }
        }

        using var loopCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var token = loopCts.Token;

        var streamTask = Task.Run(async () =>
        {
            var frameCount = 0;
            var statsStart = Environment.TickCount64;
            var lastFocusPoll = 0L;

            while (!token.IsCancellationRequested)
            {
                var frameStart = Environment.TickCount64;
                try
                {
                    var captured = _capturer.Capture(activeMonitor, quality, scale);
                    if (captured is not null)
                    {
                        var now = Environment.TickCount64;
                        if (now - lastFocusPoll >= 220)
                        {
                            lastFocusPoll = now;
                            var (editable, reason) = _focusDetector.DetectTextInputFocus();
                            if (editable != lastEditableState)
                            {
                                lastEditableState = editable;
                                await SendEncryptedAsync(FrameCodec.EncodeJsonControl(new ControlMessage
                                {
                                    T = "focus",
                                    Editable = editable,
                                    Reason = reason
                                }), token);
                            }
                        }

                        byte flags = 0;
                        if (lastEditableState) flags |= ProtocolConstants.VideoFlagTextFocused;
                        if (captured.CursorVisible) flags |= ProtocolConstants.VideoFlagCursorVisible;

                        var cx = (short)Math.Clamp(captured.ScreenWidth > 0 ? captured.CursorX * 10000 / captured.ScreenWidth : 0, 0, 10000);
                        var cy = (short)Math.Clamp(captured.ScreenHeight > 0 ? captured.CursorY * 10000 / captured.ScreenHeight : 0, 0, 10000);

                        var payload = FrameCodec.EncodeVideoFrame(
                            (ushort)Math.Clamp(captured.ScreenWidth, 1, ushort.MaxValue),
                            (ushort)Math.Clamp(captured.ScreenHeight, 1, ushort.MaxValue),
                            (ushort)Math.Clamp(captured.ImageWidth, 1, ushort.MaxValue),
                            (ushort)Math.Clamp(captured.ImageHeight, 1, ushort.MaxValue),
                            cx,
                            cy,
                            flags,
                            (byte)Math.Clamp(captured.MonitorId, 0, 255),
                            captured.JpegBytes
                        );

                        await SendEncryptedAsync(payload, token);
                        frameCount++;

                        var elapsedStats = Environment.TickCount64 - statsStart;
                        if (elapsedStats >= 1000)
                        {
                            StreamStatsUpdated?.Invoke(frameCount, captured.JpegBytes.Length);
                            frameCount = 0;
                            statsStart = Environment.TickCount64;
                        }
                    }
                }
                catch (OperationCanceledException) { break; }
                catch
                {
                    loopCts.Cancel();
                    break;
                }

                var frameBudget = 1000 / Math.Clamp(targetFps, 5, 60);
                var spent = (int)(Environment.TickCount64 - frameStart);
                var delay = Math.Max(4, frameBudget - spent);
                try { await Task.Delay(delay, token); } catch (OperationCanceledException) { break; }
            }
        }, token);

        var receiveTask = Task.Run(async () =>
        {
            while (!token.IsCancellationRequested)
            {
                var encrypted = await FrameCodec.ReadFrameAsync(stream, token);
                if (encrypted is null)
                {
                    loopCts.Cancel();
                    break;
                }

                var plaintext = channel.Decrypt(encrypted);
                if (plaintext.Length < 2 || plaintext[0] != ProtocolConstants.MsgTypeJsonControl)
                    continue;

                var cmd = JsonSerializer.Deserialize<ControlMessage>(plaintext.AsSpan(1), ProtocolConstants.JsonOptions);
                if (cmd is null) continue;

                switch (cmd.T)
                {
                    case "mm":
                        if (cmd.X.HasValue && cmd.Y.HasValue)
                            _input.MoveMouseNormalized(activeMonitor, cmd.X.Value, cmd.Y.Value);
                        break;

                    case "md":
                        if (cmd.X.HasValue && cmd.Y.HasValue)
                            _input.MouseDownNormalized(activeMonitor, cmd.B ?? 0, cmd.X.Value, cmd.Y.Value);
                        break;

                    case "mu":
                        if (cmd.X.HasValue && cmd.Y.HasValue)
                        {
                            _input.MouseUpNormalized(activeMonitor, cmd.B ?? 0, cmd.X.Value, cmd.Y.Value);
                            if ((cmd.B ?? 0) == 0)
                            {
                                _ = Task.Run(async () =>
                                {
                                    try
                                    {
                                        await Task.Delay(65, token);
                                        await CheckAndNotifyFocusAsync(forceIfEditable: true, token);
                                    }
                                    catch { /* ignore on disconnect */ }
                                }, token);
                            }
                        }
                        break;

                    case "mc":
                        if (cmd.X.HasValue && cmd.Y.HasValue)
                        {
                            _input.MouseClickNormalized(activeMonitor, cmd.B ?? 0, Math.Clamp(cmd.C ?? 1, 1, 3), cmd.X.Value, cmd.Y.Value);
                            if ((cmd.B ?? 0) == 0)
                            {
                                _ = Task.Run(async () =>
                                {
                                    try
                                    {
                                        await Task.Delay(80, token);
                                        await CheckAndNotifyFocusAsync(forceIfEditable: true, token);
                                    }
                                    catch { /* ignore on disconnect */ }
                                }, token);
                            }
                        }
                        break;

                    case "ms":
                        _input.MouseScroll(activeMonitor, cmd.Dx ?? 0, cmd.Dy ?? 0, cmd.X ?? 0.5, cmd.Y ?? 0.5);
                        break;

                    case "txt":
                        if (!string.IsNullOrEmpty(cmd.S))
                            _input.TypeUnicodeText(cmd.S);
                        break;

                    case "key":
                        if (!string.IsNullOrWhiteSpace(cmd.K))
                            _input.SendSpecialKey(cmd.K, cmd.Ctrl ?? false, cmd.Alt ?? false, cmd.Shift ?? false, cmd.Win ?? false);
                        break;

                    case "combo":
                        if (cmd.Keys is { Count: > 0 })
                            _input.SendKeyCombo(cmd.Keys);
                        break;

                    case "cfg":
                        if (cmd.Quality.HasValue) quality = Math.Clamp(cmd.Quality.Value, 30, 95);
                        if (cmd.Fps.HasValue) targetFps = Math.Clamp(cmd.Fps.Value, 5, 45);
                        if (cmd.Scale.HasValue) scale = Math.Clamp(cmd.Scale.Value, 0.35, 1.0);
                        if (cmd.Monitor.HasValue)
                        {
                            var mons = _capturer.GetMonitors();
                            if (mons.Any(m => m.Id == cmd.Monitor.Value))
                            {
                                activeMonitor = cmd.Monitor.Value;
                                await SendEncryptedAsync(FrameCodec.EncodeJsonControl(new ControlMessage
                                {
                                    T = "monitors",
                                    Active = activeMonitor,
                                    List = mons
                                }), token);
                            }
                        }
                        break;

                    case "ping":
                        await SendEncryptedAsync(FrameCodec.EncodeJsonControl(new ControlMessage
                        {
                            T = "pong",
                            Ts = cmd.Ts
                        }), token);
                        break;

                    case "bye":
                        loopCts.Cancel();
                        break;
                }
            }
        }, token);

        await Task.WhenAny(streamTask, receiveTask);
        loopCts.Cancel();
        try { await Task.WhenAll(streamTask, receiveTask); } catch { /* ignore */ }
    }

    private static Task SendPlainJsonAsync<T>(Stream stream, T obj, CancellationToken ct)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(obj, ProtocolConstants.JsonOptions);
        return FrameCodec.WriteFrameAsync(stream, bytes, ct);
    }

    public void Dispose()
    {
        _serverCts?.Cancel();
        _clientCts?.Cancel();
        try { _listener?.Stop(); } catch { /* ignore */ }
        CryptographicOperations.ZeroMemory(_passwordKey);
        _identity.Dispose();
    }
}
