using System.Buffers.Binary;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace SltDesktopControlRemote.Core;

public static class ProtocolConstants
{
    public const int ProtocolVersion = 1;
    public const string AppId = "slt-desktop-control-remote";
    public const int DefaultPort = 59420;
    public const int MaxFrameBytes = 16 * 1024 * 1024;
    public const byte MsgTypeVideoFrame = 0x01;
    public const byte MsgTypeJsonControl = 0x02;
    public const byte VideoFlagTextFocused = 0x01;
    public const byte VideoFlagCursorVisible = 0x02;

    public static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull
    };
}

public sealed record QrConnectionPayload(
    int V,
    string App,
    string Name,
    string Host,
    List<string> Hosts,
    int Port,
    string Sid,
    string Fp
);

public sealed record MonitorDescriptor(
    int Id,
    string Name,
    int X,
    int Y,
    int Width,
    int Height,
    bool Primary
);

public sealed record HelloServerMessage(
    string Type,
    int V,
    string Sid,
    string PcName,
    string HostPubKey,
    string NonceS,
    string Salt,
    int Iterations,
    List<MonitorDescriptor> Monitors,
    int ActiveMonitor
);

public sealed record HelloClientMessage(
    string Type,
    string ClientPubKey,
    string NonceC,
    string AuthProof,
    string DeviceName
);

public sealed record AuthOkMessage(
    string Type,
    string ServerProof,
    int ScreenWidth,
    int ScreenHeight
);

public sealed record AuthErrorMessage(
    string Type,
    string Code,
    string Message,
    int? RemainingAttempts = null,
    int? RetryAfterSec = null
);

public sealed class ControlMessage
{
    [JsonPropertyName("t")] public string T { get; set; } = string.Empty;
    [JsonPropertyName("x")] public double? X { get; set; }
    [JsonPropertyName("y")] public double? Y { get; set; }
    [JsonPropertyName("b")] public int? B { get; set; }
    [JsonPropertyName("c")] public int? C { get; set; }
    [JsonPropertyName("dx")] public int? Dx { get; set; }
    [JsonPropertyName("dy")] public int? Dy { get; set; }
    [JsonPropertyName("s")] public string? S { get; set; }
    [JsonPropertyName("k")] public string? K { get; set; }
    [JsonPropertyName("ctrl")] public bool? Ctrl { get; set; }
    [JsonPropertyName("alt")] public bool? Alt { get; set; }
    [JsonPropertyName("shift")] public bool? Shift { get; set; }
    [JsonPropertyName("win")] public bool? Win { get; set; }
    [JsonPropertyName("keys")] public List<string>? Keys { get; set; }
    [JsonPropertyName("quality")] public int? Quality { get; set; }
    [JsonPropertyName("fps")] public int? Fps { get; set; }
    [JsonPropertyName("scale")] public double? Scale { get; set; }
    [JsonPropertyName("monitor")] public int? Monitor { get; set; }
    [JsonPropertyName("editable")] public bool? Editable { get; set; }
    [JsonPropertyName("reason")] public string? Reason { get; set; }
    [JsonPropertyName("ts")] public long? Ts { get; set; }
    [JsonPropertyName("active")] public int? Active { get; set; }
    [JsonPropertyName("list")] public List<MonitorDescriptor>? List { get; set; }
}

public static class FrameCodec
{
    public const int VideoHeaderSize = 15;

    public static byte[] EncodeVideoFrame(
        ushort screenWidth,
        ushort screenHeight,
        ushort imageWidth,
        ushort imageHeight,
        short cursorXNorm,
        short cursorYNorm,
        byte flags,
        byte monitorId,
        ReadOnlySpan<byte> jpegBytes)
    {
        var buffer = new byte[VideoHeaderSize + jpegBytes.Length];
        buffer[0] = ProtocolConstants.MsgTypeVideoFrame;
        BinaryPrimitives.WriteUInt16BigEndian(buffer.AsSpan(1, 2), screenWidth);
        BinaryPrimitives.WriteUInt16BigEndian(buffer.AsSpan(3, 2), screenHeight);
        BinaryPrimitives.WriteUInt16BigEndian(buffer.AsSpan(5, 2), imageWidth);
        BinaryPrimitives.WriteUInt16BigEndian(buffer.AsSpan(7, 2), imageHeight);
        BinaryPrimitives.WriteInt16BigEndian(buffer.AsSpan(9, 2), cursorXNorm);
        BinaryPrimitives.WriteInt16BigEndian(buffer.AsSpan(11, 2), cursorYNorm);
        buffer[13] = flags;
        buffer[14] = monitorId;
        jpegBytes.CopyTo(buffer.AsSpan(VideoHeaderSize));
        return buffer;
    }

    public static byte[] EncodeJsonControl<T>(T message)
    {
        var jsonBytes = JsonSerializer.SerializeToUtf8Bytes(message, ProtocolConstants.JsonOptions);
        var buffer = new byte[1 + jsonBytes.Length];
        buffer[0] = ProtocolConstants.MsgTypeJsonControl;
        Buffer.BlockCopy(jsonBytes, 0, buffer, 1, jsonBytes.Length);
        return buffer;
    }

    public static async Task WriteFrameAsync(Stream stream, byte[] payload, CancellationToken ct)
    {
        if (payload.Length > ProtocolConstants.MaxFrameBytes)
            throw new InvalidOperationException("Frame exceeds maximum allowed size.");

        var header = new byte[4];
        BinaryPrimitives.WriteUInt32BigEndian(header, (uint)payload.Length);
        await stream.WriteAsync(header, ct);
        await stream.WriteAsync(payload, ct);
        await stream.FlushAsync(ct);
    }

    public static async Task<byte[]?> ReadFrameAsync(Stream stream, CancellationToken ct)
    {
        var header = new byte[4];
        var read = await ReadExactAsync(stream, header, ct);
        if (!read) return null;

        var length = BinaryPrimitives.ReadUInt32BigEndian(header);
        if (length == 0 || length > ProtocolConstants.MaxFrameBytes)
            throw new InvalidDataException($"Invalid frame length: {length}");

        var payload = new byte[length];
        var gotPayload = await ReadExactAsync(stream, payload, ct);
        return gotPayload ? payload : null;
    }

    private static async Task<bool> ReadExactAsync(Stream stream, byte[] buffer, CancellationToken ct)
    {
        var offset = 0;
        while (offset < buffer.Length)
        {
            var n = await stream.ReadAsync(buffer.AsMemory(offset, buffer.Length - offset), ct);
            if (n == 0) return false;
            offset += n;
        }
        return true;
    }

    public static string SerializeQrPayload(QrConnectionPayload payload) =>
        JsonSerializer.Serialize(payload, ProtocolConstants.JsonOptions);

    public static QrConnectionPayload? DeserializeQrPayload(string json)
    {
        var parsed = JsonSerializer.Deserialize<QrConnectionPayload>(json, ProtocolConstants.JsonOptions);
        if (parsed is null || parsed.V != ProtocolConstants.ProtocolVersion || parsed.App != ProtocolConstants.AppId)
            return null;
        if (string.IsNullOrWhiteSpace(parsed.Host) || parsed.Port is <= 0 or > 65535)
            return null;
        if (string.IsNullOrWhiteSpace(parsed.Sid) || string.IsNullOrWhiteSpace(parsed.Fp))
            return null;
        return parsed;
    }
}
