using System.Buffers.Binary;
using System.IO;
using System.Net.Security;
using System.Text.Json;

namespace Nexora.Host;

internal static class PresentationProtocol
{
    private const int MaxStateBytes = 512 * 1024;
    private const int MaxPreviewBytes = 4 * 1024 * 1024;
    private static readonly JsonSerializerOptions JsonOptions = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };

    internal static async Task Send(SslStream tls, SemaphoreSlim writeLock, PresentationSnapshot snapshot,
        CancellationToken cancellation)
    {
        byte[] state = EncodeState(snapshot.State);
        byte[] header = new byte[5];
        header[0] = 49;
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(1), state.Length);

        await writeLock.WaitAsync(cancellation);
        try
        {
            // The token belongs to the connection, so an individual command cannot interrupt a frame.
            await tls.WriteAsync(header, cancellation);
            await tls.WriteAsync(state, cancellation);
            int current = snapshot.State.CurrentSlide;
            await WritePreview(tls, 0, current, snapshot.CurrentPreview, cancellation);
            await WritePreview(tls, 1, (long)current + 1, snapshot.NextPreview, cancellation);
            await tls.FlushAsync(cancellation);
        }
        finally { writeLock.Release(); }
    }

    private static byte[] EncodeState(PresentationState state)
    {
        string notes = state.Notes;
        int high = Math.Min(notes.Length, MaxStateBytes);
        byte[] EncodePrefix(int length)
        {
            if (length > 0 && length < notes.Length && char.IsHighSurrogate(notes[length - 1])
                && char.IsLowSurrogate(notes[length]))
                length--;
            return JsonSerializer.SerializeToUtf8Bytes(state with { Notes = notes[..length] }, JsonOptions);
        }

        byte[] json = EncodePrefix(high);
        if (json.Length <= MaxStateBytes) return json;

        // Escaping changes the wire length. Find the longest prefix that fits after JSON encoding.
        int low = 0;
        byte[] best = EncodePrefix(0);
        if (best.Length > MaxStateBytes) throw new InvalidDataException("Presentation metadata exceeds the state limit.");
        while (low + 1 < high)
        {
            int middle = low + (high - low) / 2;
            json = EncodePrefix(middle);
            if (json.Length <= MaxStateBytes)
            {
                low = middle;
                best = json;
            }
            else high = middle;
        }
        return best;
    }

    private static async Task WritePreview(SslStream tls, byte kind, long slideIndex, byte[]? jpeg,
        CancellationToken cancellation)
    {
        if (jpeg is null) return;
        if (jpeg.Length is 0 or > MaxPreviewBytes || slideIndex is < 1 or > ushort.MaxValue)
        {
            slideIndex = 0;
            jpeg = Array.Empty<byte>();
        }

        byte[] header = new byte[8];
        header[0] = 50;
        header[1] = kind;
        BinaryPrimitives.WriteUInt16BigEndian(header.AsSpan(2), (ushort)slideIndex);
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(4), jpeg.Length);
        await tls.WriteAsync(header, cancellation);
        if (jpeg.Length > 0) await tls.WriteAsync(jpeg, cancellation);
    }
}
