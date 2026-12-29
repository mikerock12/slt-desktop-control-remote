using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;

namespace SltDesktopControlRemote.Core;

public sealed class HostIdentity : IDisposable
{
    private readonly ECDiffieHellman _ecdh;
    public byte[] PublicKeySpki { get; }
    public string PublicKeyBase64 { get; }
    public string FingerprintHex { get; }

    public HostIdentity(byte[]? privateKeyPkcs8 = null)
    {
        _ecdh = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        if (privateKeyPkcs8 is not null)
            _ecdh.ImportPkcs8PrivateKey(privateKeyPkcs8, out _);
        PublicKeySpki = _ecdh.ExportSubjectPublicKeyInfo();
        PublicKeyBase64 = Convert.ToBase64String(PublicKeySpki);
        FingerprintHex = SessionCrypto.ComputeFingerprintHex(PublicKeySpki);
    }

    public byte[] DeriveRawSharedSecret(byte[] peerPublicKeySpki)
    {
        using var peer = ECDiffieHellman.Create();
        peer.ImportSubjectPublicKeyInfo(peerPublicKeySpki, out _);
        return _ecdh.DeriveRawSecretAgreement(peer.PublicKey);
    }

    public byte[] ExportPrivateKey() => _ecdh.ExportPkcs8PrivateKey();

    public void Dispose() => _ecdh.Dispose();
}

public sealed record DerivedSessionKeys(byte[] ClientToServerKey, byte[] ServerToClientKey);

public static class SessionCrypto
{
    public const int Pbkdf2Iterations = 100_000;
    public const int KeySizeBytes = 32;
    public const int NonceSizeBytes = 12;
    public const int TagSizeBytes = 16;

    private static readonly byte[] C2SInfo = Encoding.UTF8.GetBytes("slt-dcr-c2s-v1");
    private static readonly byte[] S2CInfo = Encoding.UTF8.GetBytes("slt-dcr-s2c-v1");
    private static readonly byte[] ClientAuthLabel = Encoding.UTF8.GetBytes("client-auth-v1");
    private static readonly byte[] ServerAuthLabel = Encoding.UTF8.GetBytes("server-auth-v1");
    public static readonly byte[] C2SNoncePrefix = [(byte)'C', (byte)'2', (byte)'S', 0];
    public static readonly byte[] S2CNoncePrefix = [(byte)'S', (byte)'2', (byte)'C', 0];

    public static string ComputeFingerprintHex(byte[] publicKeySpki)
    {
        var hash = SHA256.HashData(publicKeySpki);
        return Convert.ToHexString(hash).ToLowerInvariant();
    }

    public static byte[] DerivePasswordKey(string password, byte[] salt, int iterations = Pbkdf2Iterations)
    {
        var pwdBytes = Encoding.UTF8.GetBytes(password);
        try
        {
            return Rfc2898DeriveBytes.Pbkdf2(pwdBytes, salt, iterations, HashAlgorithmName.SHA256, KeySizeBytes);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(pwdBytes);
        }
    }

    public static byte[] BuildTranscript(
        string sessionId,
        byte[] nonceS,
        byte[] nonceC,
        byte[] hostPubKeySpki,
        byte[] clientPubKeySpki)
    {
        var sidBytes = Encoding.UTF8.GetBytes(sessionId);
        var total = sidBytes.Length + nonceS.Length + nonceC.Length + hostPubKeySpki.Length + clientPubKeySpki.Length;
        var result = new byte[total];
        var offset = 0;

        Buffer.BlockCopy(sidBytes, 0, result, offset, sidBytes.Length); offset += sidBytes.Length;
        Buffer.BlockCopy(nonceS, 0, result, offset, nonceS.Length); offset += nonceS.Length;
        Buffer.BlockCopy(nonceC, 0, result, offset, nonceC.Length); offset += nonceC.Length;
        Buffer.BlockCopy(hostPubKeySpki, 0, result, offset, hostPubKeySpki.Length); offset += hostPubKeySpki.Length;
        Buffer.BlockCopy(clientPubKeySpki, 0, result, offset, clientPubKeySpki.Length);
        return result;
    }

    public static byte[] ComputeClientProof(byte[] passwordKey, byte[] transcript) =>
        ComputeLabeledHmac(passwordKey, ClientAuthLabel, transcript);

    public static byte[] ComputeServerProof(byte[] passwordKey, byte[] transcript) =>
        ComputeLabeledHmac(passwordKey, ServerAuthLabel, transcript);

    private static byte[] ComputeLabeledHmac(byte[] key, byte[] label, byte[] transcript)
    {
        var data = new byte[label.Length + transcript.Length];
        Buffer.BlockCopy(label, 0, data, 0, label.Length);
        Buffer.BlockCopy(transcript, 0, data, label.Length, transcript.Length);
        return HMACSHA256.HashData(key, data);
    }

    public static DerivedSessionKeys DeriveSessionKeys(byte[] rawSharedSecret, byte[] nonceS, byte[] nonceC)
    {
        var salt = new byte[nonceS.Length + nonceC.Length];
        Buffer.BlockCopy(nonceS, 0, salt, 0, nonceS.Length);
        Buffer.BlockCopy(nonceC, 0, salt, nonceS.Length, nonceC.Length);

        var prk = HMACSHA256.HashData(salt, rawSharedSecret);
        try
        {
            var c2s = HkdfExpandSingleBlock(prk, C2SInfo);
            var s2c = HkdfExpandSingleBlock(prk, S2CInfo);
            return new DerivedSessionKeys(c2s, s2c);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(prk);
        }
    }

    private static byte[] HkdfExpandSingleBlock(byte[] prk, byte[] info)
    {
        var input = new byte[info.Length + 1];
        Buffer.BlockCopy(info, 0, input, 0, info.Length);
        input[info.Length] = 0x01;
        return HMACSHA256.HashData(prk, input);
    }
}

public sealed class EncryptedChannel : IDisposable
{
    private readonly AesGcm _txAes;
    private readonly AesGcm _rxAes;
    private readonly byte[] _txPrefix;
    private readonly byte[] _rxPrefix;
    private readonly object _txLock = new();
    private readonly object _rxLock = new();
    private ulong _txCounter;
    private ulong _rxExpectedCounter = 1;

    public EncryptedChannel(byte[] txKey, byte[] txPrefix, byte[] rxKey, byte[] rxPrefix)
    {
        if (txPrefix.Length != 4 || rxPrefix.Length != 4)
            throw new ArgumentException("Nonce prefix must be 4 bytes.");

        _txAes = new AesGcm(txKey, SessionCrypto.TagSizeBytes);
        _rxAes = new AesGcm(rxKey, SessionCrypto.TagSizeBytes);
        _txPrefix = txPrefix;
        _rxPrefix = rxPrefix;
    }

    public byte[] Encrypt(ReadOnlySpan<byte> plaintext)
    {
        lock (_txLock)
        {
            _txCounter++;
            var counter = _txCounter;
            Span<byte> nonce = stackalloc byte[SessionCrypto.NonceSizeBytes];
            _txPrefix.CopyTo(nonce[..4]);
            BinaryPrimitives.WriteUInt64BigEndian(nonce[4..], counter);

            var output = new byte[8 + plaintext.Length + SessionCrypto.TagSizeBytes];
            BinaryPrimitives.WriteUInt64BigEndian(output.AsSpan(0, 8), counter);

            var ciphertext = output.AsSpan(8, plaintext.Length);
            var tag = output.AsSpan(8 + plaintext.Length, SessionCrypto.TagSizeBytes);
            _txAes.Encrypt(nonce, plaintext, ciphertext, tag);
            return output;
        }
    }

    public byte[] Decrypt(ReadOnlySpan<byte> frame)
    {
        if (frame.Length < 8 + SessionCrypto.TagSizeBytes)
            throw new CryptographicException("Encrypted frame too short.");

        lock (_rxLock)
        {
            var counter = BinaryPrimitives.ReadUInt64BigEndian(frame[..8]);
            if (counter != _rxExpectedCounter)
                throw new CryptographicException($"Unexpected frame counter {counter}, expected {_rxExpectedCounter}.");

            Span<byte> nonce = stackalloc byte[SessionCrypto.NonceSizeBytes];
            _rxPrefix.CopyTo(nonce[..4]);
            BinaryPrimitives.WriteUInt64BigEndian(nonce[4..], counter);

            var cipherLen = frame.Length - 8 - SessionCrypto.TagSizeBytes;
            var ciphertext = frame.Slice(8, cipherLen);
            var tag = frame.Slice(8 + cipherLen, SessionCrypto.TagSizeBytes);
            var plaintext = new byte[cipherLen];
            _rxAes.Decrypt(nonce, ciphertext, tag, plaintext);
            _rxExpectedCounter++;
            return plaintext;
        }
    }

    public void Dispose()
    {
        _txAes.Dispose();
        _rxAes.Dispose();
    }
}
