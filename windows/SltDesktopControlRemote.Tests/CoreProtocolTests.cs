using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using SltDesktopControlRemote.Core;
using Xunit;

namespace SltDesktopControlRemote.Tests;

public sealed class CoreProtocolTests
{
    [Theory]
    [InlineData("Ab1!cd2@ef3#", true)]
    [InlineData("Slt@2026!Ok9", true)]
    [InlineData("Short1!a", false)]             // too short
    [InlineData("TooLong1!aaaa", false)]        // 13 chars
    [InlineData("lowercase1!2", false)]         // no uppercase
    [InlineData("UPPERCASE1!2", false)]         // no lowercase
    [InlineData("NoNumbers!!A", false)]         // no digit
    [InlineData("NoSpecial12A", false)]         // no special
    [InlineData("Has Space1!A", false)]         // whitespace forbidden
    public void PasswordPolicy_EnforcesExact12CharStrongPolicy(string password, bool expectedValid)
    {
        var res = PasswordPolicy.Validate(password);
        Assert.Equal(expectedValid, res.IsValid);
    }

    [Fact]
    public void PasswordPolicy_GeneratedPasswordsAlwaysPassValidation()
    {
        for (var i = 0; i < 50; i++)
        {
            var pwd = PasswordPolicy.GenerateStrongPassword();
            Assert.Equal(12, pwd.Length);
            Assert.True(PasswordPolicy.Validate(pwd).IsValid, $"Failed for: {pwd}");
        }
    }

    [Theory]
    [InlineData("1.1.0", "1.0.1", 1)]
    [InlineData("v1.0.1", "1.1.0", -1)]
    [InlineData("v1.1.0", "1.1", 0)]
    [InlineData("1.1.0-beta.1", "1.1.0", 0)]
    public void ReleaseVersionComparer_ComparesPublishedVersions(string left, string right, int expectedSign)
    {
        Assert.Equal(expectedSign, Math.Sign(ReleaseVersionComparer.Compare(left, right)));
    }

    [Fact]
    public void HostIdentity_RestoresSameFingerprintAndDerivesSameSecret()
    {
        using var original = new HostIdentity();
        var privateKey = original.ExportPrivateKey();
        using var restored = new HostIdentity(privateKey);
        using var client = new HostIdentity();

        Assert.Equal(original.FingerprintHex, restored.FingerprintHex);
        Assert.Equal(original.PublicKeySpki, restored.PublicKeySpki);
        Assert.Equal(
            original.DeriveRawSharedSecret(client.PublicKeySpki),
            restored.DeriveRawSharedSecret(client.PublicKeySpki));
        CryptographicOperations.ZeroMemory(privateKey);
    }

    [Fact]
    public void SessionCrypto_EcdhAndAesGcmRoundTripWithReplayProtection()
    {
        using var host = new HostIdentity();
        using var client = new HostIdentity();

        var sHost = host.DeriveRawSharedSecret(client.PublicKeySpki);
        var sClient = client.DeriveRawSharedSecret(host.PublicKeySpki);
        Assert.Equal(sHost, sClient);

        var nonceS = RandomNumberGenerator.GetBytes(32);
        var nonceC = RandomNumberGenerator.GetBytes(32);
        var keysA = SessionCrypto.DeriveSessionKeys(sHost, nonceS, nonceC);
        var keysB = SessionCrypto.DeriveSessionKeys(sClient, nonceS, nonceC);

        Assert.Equal(keysA.ClientToServerKey, keysB.ClientToServerKey);
        Assert.Equal(keysA.ServerToClientKey, keysB.ServerToClientKey);

        using var serverChan = new EncryptedChannel(keysA.ServerToClientKey, SessionCrypto.S2CNoncePrefix, keysA.ClientToServerKey, SessionCrypto.C2SNoncePrefix);
        using var clientChan = new EncryptedChannel(keysB.ClientToServerKey, SessionCrypto.C2SNoncePrefix, keysB.ServerToClientKey, SessionCrypto.S2CNoncePrefix);

        var msg = Encoding.UTF8.GetBytes("Olá mundo çãé!");
        var enc = clientChan.Encrypt(msg);
        var dec = serverChan.Decrypt(enc);
        Assert.Equal(msg, dec);

        // Replay must fail
        Assert.Throws<CryptographicException>(() => serverChan.Decrypt(enc));
    }

    [Fact]
    public void AuthRateLimiter_LocksAfter5FailuresAndUnlocksAfterCooldown()
    {
        var now = DateTimeOffset.UtcNow;
        var limiter = new AuthRateLimiter(TimeSpan.FromSeconds(30), () => now);

        for (var i = 1; i <= 4; i++)
        {
            var (locked, rem, _) = limiter.RecordFailure();
            Assert.False(locked);
            Assert.Equal(5 - i, rem);
        }

        var (locked5, rem5, retry5) = limiter.RecordFailure();
        Assert.True(locked5);
        Assert.Equal(0, rem5);
        Assert.Equal(30, retry5);
        Assert.True(limiter.IsLocked(out var retryOut));
        Assert.Equal(30, retryOut);

        now = now.AddSeconds(31);
        Assert.False(limiter.IsLocked(out _));
    }

    [Fact]
    public void QrPayload_RoundTripAndNeverContainsPassword()
    {
        var payload = new QrConnectionPayload(
            V: 1,
            App: ProtocolConstants.AppId,
            Name: "TEST-PC",
            Host: "192.168.1.50",
            Hosts: ["192.168.1.50"],
            Port: 59420,
            Sid: "0123456789abcdef",
            Fp: new string('a', 64)
        );
        var json = FrameCodec.SerializeQrPayload(payload);
        Assert.DoesNotContain("password", json, StringComparison.OrdinalIgnoreCase);

        var parsed = FrameCodec.DeserializeQrPayload(json);
        Assert.NotNull(parsed);
        Assert.Equal("192.168.1.50", parsed!.Host);
        Assert.Equal(59420, parsed.Port);
    }

    [Fact]
    public async Task EndToEnd_ServerRejectsWrongPasswordAndAcceptsValidPasswordWithEncryptedVideoAndInput()
    {
        const string validPassword = "Slt@2026#Ok9";
        var fakeCapture = new FakeCapturer();
        var fakeInput = new FakeInputInjector();
        var fakeFocus = new FakeFocusDetector { Editable = true };

        using var server = new RemoteHostServer(validPassword, fakeCapture, fakeInput, fakeFocus, "LAB-PC");
        var port = server.Start(0);

        try
        {
            // 1. Wrong password attempt should receive auth_error
            using (var badTcp = new TcpClient())
            {
                await badTcp.ConnectAsync("127.0.0.1", port);
                var s = badTcp.GetStream();
                var helloBytes = await FrameCodec.ReadFrameAsync(s, CancellationToken.None);
                var hello = JsonSerializer.Deserialize<HelloServerMessage>(helloBytes!, ProtocolConstants.JsonOptions)!;
                Assert.Equal(server.FingerprintHex, SessionCrypto.ComputeFingerprintHex(Convert.FromBase64String(hello.HostPubKey)));

                using var clientId = new HostIdentity();
                var nonceC = RandomNumberGenerator.GetBytes(32);
                var wrongKey = SessionCrypto.DerivePasswordKey("Wrong@123456", Convert.FromBase64String(hello.Salt), hello.Iterations);
                var transcript = SessionCrypto.BuildTranscript(hello.Sid, Convert.FromBase64String(hello.NonceS), nonceC, Convert.FromBase64String(hello.HostPubKey), clientId.PublicKeySpki);
                var wrongProof = SessionCrypto.ComputeClientProof(wrongKey, transcript);

                await FrameCodec.WriteFrameAsync(s, JsonSerializer.SerializeToUtf8Bytes(new HelloClientMessage(
                    "hello_client", clientId.PublicKeyBase64, Convert.ToBase64String(nonceC), Convert.ToBase64String(wrongProof), "Pixel Test"
                ), ProtocolConstants.JsonOptions), CancellationToken.None);

                var errBytes = await FrameCodec.ReadFrameAsync(s, CancellationToken.None);
                var err = JsonSerializer.Deserialize<AuthErrorMessage>(errBytes!, ProtocolConstants.JsonOptions)!;
                Assert.Equal("auth_error", err.Type);
                Assert.Equal("invalid_password", err.Code);
                Assert.Equal(4, err.RemainingAttempts);
            }

            // 2. Valid password attempt receives encrypted video frame, focus event, and processes input
            using (var okTcp = new TcpClient())
            {
                await okTcp.ConnectAsync("127.0.0.1", port);
                var s = okTcp.GetStream();
                var helloBytes = await FrameCodec.ReadFrameAsync(s, CancellationToken.None);
                var hello = JsonSerializer.Deserialize<HelloServerMessage>(helloBytes!, ProtocolConstants.JsonOptions)!;

                using var clientId = new HostIdentity();
                var nonceS = Convert.FromBase64String(hello.NonceS);
                var nonceC = RandomNumberGenerator.GetBytes(32);
                var hostPub = Convert.FromBase64String(hello.HostPubKey);
                var pwKey = SessionCrypto.DerivePasswordKey(validPassword, Convert.FromBase64String(hello.Salt), hello.Iterations);
                var transcript = SessionCrypto.BuildTranscript(hello.Sid, nonceS, nonceC, hostPub, clientId.PublicKeySpki);
                var clientProof = SessionCrypto.ComputeClientProof(pwKey, transcript);

                await FrameCodec.WriteFrameAsync(s, JsonSerializer.SerializeToUtf8Bytes(new HelloClientMessage(
                    "hello_client", clientId.PublicKeyBase64, Convert.ToBase64String(nonceC), Convert.ToBase64String(clientProof), "Moto G Test"
                ), ProtocolConstants.JsonOptions), CancellationToken.None);

                var okBytes = await FrameCodec.ReadFrameAsync(s, CancellationToken.None);
                var authOk = JsonSerializer.Deserialize<AuthOkMessage>(okBytes!, ProtocolConstants.JsonOptions)!;
                Assert.Equal("auth_ok", authOk.Type);

                var expectedServerProof = SessionCrypto.ComputeServerProof(pwKey, transcript);
                Assert.Equal(expectedServerProof, Convert.FromBase64String(authOk.ServerProof));

                var rawShared = clientId.DeriveRawSharedSecret(hostPub);
                var keys = SessionCrypto.DeriveSessionKeys(rawShared, nonceS, nonceC);
                using var channel = new EncryptedChannel(keys.ClientToServerKey, SessionCrypto.C2SNoncePrefix, keys.ServerToClientKey, SessionCrypto.S2CNoncePrefix);

                // Send click + unicode text + special key + ping barrier
                await FrameCodec.WriteFrameAsync(s, channel.Encrypt(FrameCodec.EncodeJsonControl(new ControlMessage { T = "mc", B = 0, C = 1, X = 0.5, Y = 0.5 })), CancellationToken.None);
                await FrameCodec.WriteFrameAsync(s, channel.Encrypt(FrameCodec.EncodeJsonControl(new ControlMessage { T = "txt", S = "Ação 123" })), CancellationToken.None);
                await FrameCodec.WriteFrameAsync(s, channel.Encrypt(FrameCodec.EncodeJsonControl(new ControlMessage { T = "key", K = "ENTER" })), CancellationToken.None);
                await FrameCodec.WriteFrameAsync(s, channel.Encrypt(FrameCodec.EncodeJsonControl(new ControlMessage { T = "ping", Ts = 4242 })), CancellationToken.None);

                // Read encrypted frames until we get a video frame, focus editable=true, and pong barrier
                var gotVideo = false;
                var gotFocusEditable = false;
                var gotPong = false;
                using var readTimeout = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                while ((!gotVideo || !gotFocusEditable || !gotPong) && !readTimeout.IsCancellationRequested)
                {
                    var enc = await FrameCodec.ReadFrameAsync(s, readTimeout.Token);
                    Assert.NotNull(enc);
                    var plain = channel.Decrypt(enc!);
                    if (plain[0] == ProtocolConstants.MsgTypeVideoFrame)
                    {
                        gotVideo = true;
                        var sw = BinaryPrimitives.ReadUInt16BigEndian(plain.AsSpan(1, 2));
                        Assert.Equal((ushort)1920, sw);
                    }
                    else if (plain[0] == ProtocolConstants.MsgTypeJsonControl)
                    {
                        var ctrl = JsonSerializer.Deserialize<ControlMessage>(plain.AsSpan(1), ProtocolConstants.JsonOptions);
                        if (ctrl?.T == "focus" && ctrl.Editable == true)
                            gotFocusEditable = true;
                        if (ctrl?.T == "pong" && ctrl.Ts == 4242)
                            gotPong = true;
                    }
                }

                Assert.True(gotVideo, "Expected at least one encrypted video frame.");
                Assert.True(gotFocusEditable, "Expected auto-keyboard focus editable=true event.");
                Assert.True(gotPong, "Expected pong barrier confirming all prior commands were processed.");
                Assert.Contains("Ação 123", fakeInput.TypedTexts);
                Assert.Contains("ENTER", fakeInput.SpecialKeys);
                Assert.True(fakeInput.ClickCount >= 1);
            }
        }
        finally
        {
            await server.StopAsync();
        }
    }

    [Fact]
    public void PortSelector_AvoidsAiHubStudioReservedPortsAndBusyPorts()
    {
        // Reserved AI Hub Studio ports must never be chosen
        Assert.True(PortSelector.IsReservedPort(8765));
        Assert.True(PortSelector.IsReservedPort(8766));
        Assert.True(PortSelector.IsReservedPort(11434));
        Assert.True(PortSelector.IsReservedPort(11435));
        Assert.True(PortSelector.IsReservedPort(11437));

        var reservedRes = PortSelector.SelectAvailablePort(8765, allowCustomPort: true, availabilityProbe: p => p == 59420);
        Assert.Equal(59420, reservedRes.Port);
        Assert.True(reservedRes.ChangedFromPreferred);

        // Busy preferred port falls back cleanly within dedicated 59420..59469 range
        var busyRes = PortSelector.SelectAvailablePort(59420, allowCustomPort: false, availabilityProbe: p => p != 59420);
        Assert.Equal(59421, busyRes.Port);
        Assert.True(busyRes.ChangedFromPreferred);

        // Stale random ephemeral port from older version returns to clean dedicated range when not custom
        var staleRes = PortSelector.SelectAvailablePort(64549, allowCustomPort: false, availabilityProbe: _ => true);
        Assert.Equal(59420, staleRes.Port);
        Assert.True(staleRes.ChangedFromPreferred);
    }

    [Fact]
    public void PortSelector_DetectsActuallyBoundLocalPort()
    {
        using var blocker = new TcpListener(IPAddress.Any, 0) { ExclusiveAddressUse = true };
        blocker.Start();
        var boundPort = ((IPEndPoint)blocker.LocalEndpoint).Port;

        Assert.False(PortSelector.IsPortAvailable(boundPort));
        var selected = PortSelector.SelectAvailablePort(boundPort, allowCustomPort: true);
        Assert.NotEqual(boundPort, selected.Port);
        Assert.True(selected.ChangedFromPreferred);
    }

    [Fact]
    public void CrossPlatformGoldenVector_MatchesKotlinAndReferenceExactly()
    {
        var salt = Enumerable.Range(0, 16).Select(i => (byte)i).ToArray();
        var ns = Enumerable.Range(0, 32).Select(i => (byte)i).ToArray();
        var nc = Enumerable.Range(32, 32).Select(i => (byte)i).ToArray();
        var shared = Enumerable.Range(100, 32).Select(i => (byte)i).ToArray();

        var pwKey = SessionCrypto.DerivePasswordKey("Slt@2026#Ok9", salt, 100_000);
        Assert.Equal("04b075ae82872080939b8fdc45a36b840d5398627d071014d072739f2392f37b", Convert.ToHexString(pwKey).ToLowerInvariant());

        var keys = SessionCrypto.DeriveSessionKeys(shared, ns, nc);
        Assert.Equal("91d451cccf20b640eaa07232ab2504fe1e81ff0c6e54e76bbde204f3b77b356b", Convert.ToHexString(keys.ClientToServerKey).ToLowerInvariant());
        Assert.Equal("437ebb1d2fa0083a6477493658cc2fc234eb6788f40ea10d500f9c5d11f29346", Convert.ToHexString(keys.ServerToClientKey).ToLowerInvariant());

        var tr = SessionCrypto.BuildTranscript("deadbeef00112233", ns, nc, Encoding.UTF8.GetBytes("HOSTPUB"), Encoding.UTF8.GetBytes("CLIPUB"));
        Assert.Equal("0bccaed05b4d21d97c56f5fddc7fec1b4e9af2f45de4af8e73aea6ac658038a9", Convert.ToHexString(SessionCrypto.ComputeClientProof(pwKey, tr)).ToLowerInvariant());
        Assert.Equal("0f0a4736bc3c1721f5dfd50b6bfd2b61a5cbd3edc1344dbafc347af76b30c88f", Convert.ToHexString(SessionCrypto.ComputeServerProof(pwKey, tr)).ToLowerInvariant());
    }

    private sealed class FakeCapturer : IScreenCapturer
    {
        public List<MonitorDescriptor> GetMonitors() => [new(0, "Monitor 1", 0, 0, 1920, 1080, true)];
        public CapturedFrame Capture(int monitorId, int jpegQuality, double scale) =>
            new(1920, 1080, 960, 540, 500, 300, true, 0, [0xFF, 0xD8, 0xFF, 0xD9]);
    }

    private sealed class FakeInputInjector : IInputInjector
    {
        public int ClickCount { get; private set; }
        public List<string> TypedTexts { get; } = [];
        public List<string> SpecialKeys { get; } = [];
        public void MoveMouseNormalized(int monitorId, double normX, double normY) { }
        public void MouseDownNormalized(int monitorId, int button, double normX, double normY) { }
        public void MouseUpNormalized(int monitorId, int button, double normX, double normY) { }
        public void MouseClickNormalized(int monitorId, int button, int count, double normX, double normY) => ClickCount += count;
        public void MouseScroll(int monitorId, int deltaX, int deltaY, double normX, double normY) { }
        public void TypeUnicodeText(string text) => TypedTexts.Add(text);
        public void SendSpecialKey(string keyName, bool ctrl, bool alt, bool shift, bool win) => SpecialKeys.Add(keyName);
        public void SendKeyCombo(IReadOnlyList<string> keys) => SpecialKeys.Add(string.Join("+", keys));
    }

    private sealed class FakeFocusDetector : ITextFocusDetector
    {
        public bool Editable { get; set; }
        public (bool IsEditable, string Reason) DetectTextInputFocus() => (Editable, Editable ? "uia_edit" : "none");
    }
}
