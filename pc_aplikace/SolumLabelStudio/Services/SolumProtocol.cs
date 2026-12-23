using SolumLabelStudio.Models;
using System.Buffers.Binary;

namespace SolumLabelStudio.Services;

public static class SolumProtocol
{
    public static readonly Guid ServiceUuid = Guid.Parse("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4001");
    public static readonly Guid CommandRxUuid = Guid.Parse("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4002");
    public static readonly Guid ResponseTxUuid = Guid.Parse("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4003");
    public static readonly Guid DisplayStateUuid = Guid.Parse("b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4004");

    public const byte CmdPing = 0x01;
    public const byte CmdGetInfo = 0x02;
    public const byte CmdGetText = 0x05;
    public const byte CmdBitmapBegin = 0x08;
    public const byte CmdBitmapChunk = 0x09;
    public const byte CmdBitmapCommit = 0x0A;
    public const byte CmdBitmapClear = 0x0B;

    public static byte[] BuildRequest(byte commandId, byte sequence, ReadOnlySpan<byte> payload)
    {
        if (payload.Length > ushort.MaxValue)
        {
            throw new ArgumentOutOfRangeException(nameof(payload), "Payload je moc dlouhy.");
        }

        var request = new byte[4 + payload.Length];
        request[0] = commandId;
        request[1] = sequence;
        BinaryPrimitives.WriteUInt16LittleEndian(request.AsSpan(2, 2), (ushort)payload.Length);
        payload.CopyTo(request.AsSpan(4));
        return request;
    }

    public static SolumResponse ParseResponse(ReadOnlySpan<byte> data)
    {
        if (data.Length < 5)
        {
            throw new InvalidOperationException($"Prilis kratka odpoved: {Convert.ToHexString(data)}");
        }

        var payloadLength = BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(3, 2));
        if (data.Length - 5 != payloadLength)
        {
            throw new InvalidOperationException($"Nesedi delka payloadu: cekano {payloadLength}, prislo {data.Length - 5}.");
        }

        return new SolumResponse(data[0], data[1], data[2], data.Slice(5).ToArray());
    }

    public static string StatusName(byte status) => status switch
    {
        0x00 => "OK",
        0x01 => "UNKNOWN_CMD",
        0x02 => "INVALID_LENGTH",
        0x03 => "INVALID_STATE",
        0x04 => "NOT_SUPPORTED_YET",
        0x05 => "INTERNAL_ERROR",
        _ => $"0x{status:X2}"
    };

    public static byte[] BuildBitmapBeginPayload(PanelProfile profile, int bitmapLength)
    {
        if (profile.UsesBigBitmapProtocol)
        {
            var payload = new byte[11];
            BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(0, 2), profile.Width);
            BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(2, 2), profile.Height);
            BinaryPrimitives.WriteUInt32LittleEndian(payload.AsSpan(4, 4), (uint)bitmapLength);
            payload[8] = 0x01;
            payload[9] = 0x00;
            payload[10] = 0x00;
            return payload;
        }

        var smallPayload = new byte[7];
        BinaryPrimitives.WriteUInt16LittleEndian(smallPayload.AsSpan(0, 2), profile.Width);
        BinaryPrimitives.WriteUInt16LittleEndian(smallPayload.AsSpan(2, 2), profile.Height);
        BinaryPrimitives.WriteUInt16LittleEndian(smallPayload.AsSpan(4, 2), checked((ushort)bitmapLength));
        smallPayload[6] = 0x01;
        return smallPayload;
    }
}

public sealed record SolumResponse(byte CommandId, byte Sequence, byte Status, byte[] Payload)
{
    public string StatusName => SolumProtocol.StatusName(Status);
}
