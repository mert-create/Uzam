using System.Buffers.Binary;
using System.IO;
using System.Net.Security;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.CSharp.RuntimeBinder;

namespace Nexora.Host;

internal static class FileTransfer
{
    internal const byte Start = 43;
    internal const byte Cancel = 44;
    private const int ChunkSize = 65536;

    internal static async Task SendSelected(SslStream tls, SemaphoreSlim writeLock, TcpClient client,
        CancellationToken cancellation, CancellationToken connection, IntPtr foreground)
    {
        string result = "";
        try
        {
            try
            {
                cancellation.ThrowIfCancellationRequested();
                var files = SelectedFiles(foreground);
                if (files.Count == 0)
                {
                    result = "Öndeki Dosya Gezgini penceresinde bir veya birkaç dosya seçin.";
                }
                else
                {
                    await Task.Run(() => SendFiles(tls, writeLock, files, cancellation, connection), cancellation);
                }
            }
            catch (OperationCanceledException) when (cancellation.IsCancellationRequested)
            {
                result = "Aktarım iptal edildi.";
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException
                or COMException or RuntimeBinderException or ArgumentException or OverflowException)
            {
                result = "Seçili dosyalar okunamadı veya aktarım yarıda kaldı.";
            }

            await WriteFrame(tls, writeLock, TextFrame(5, result), 4 + Encoding.UTF8.GetByteCount(result), connection);
        }
        catch (Exception error) when (error is IOException or SocketException or OperationCanceledException
            or ObjectDisposedException)
        {
            client.Close();
        }
    }

    private static async Task SendFiles(SslStream tls, SemaphoreSlim writeLock, List<FileInfo> files,
        CancellationToken cancellation, CancellationToken connection)
    {
        var lengths = files.Select(file => file.Length).ToArray();
        var batch = new byte[14] { Start, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 };
        BinaryPrimitives.WriteInt32BigEndian(batch.AsSpan(2), files.Count);
        BinaryPrimitives.WriteInt64BigEndian(batch.AsSpan(6), lengths.Sum());
        await WriteFrame(tls, writeLock, batch, batch.Length, connection);
        var chunk = new byte[ChunkSize + 6];
        chunk[0] = Start;
        chunk[1] = 3;
        for (int index = 0; index < files.Count; index++)
        {
            cancellation.ThrowIfCancellationRequested();
            var file = files[index];
            long length = lengths[index];
            using var input = new FileStream(file.FullName, FileMode.Open, FileAccess.Read, FileShare.Read,
                ChunkSize, FileOptions.Asynchronous | FileOptions.SequentialScan);
            if (input.Length != length) throw new IOException("Dosya değişti.");

            int nameSize = Encoding.UTF8.GetByteCount(file.Name);
            byte[] metadata = TextFrame(2, file.Name, sizeof(long));
            BinaryPrimitives.WriteInt64BigEndian(metadata.AsSpan(4 + nameSize), length);
            await WriteFrame(tls, writeLock, metadata, metadata.Length, connection);

            long remaining = length;
            while (remaining > 0)
            {
                int count = await input.ReadAsync(chunk.AsMemory(6, (int)Math.Min(ChunkSize, remaining)), cancellation);
                if (count == 0) throw new EndOfStreamException();
                BinaryPrimitives.WriteInt32BigEndian(chunk.AsSpan(2), count);
                await WriteFrame(tls, writeLock, chunk, 6 + count, connection);
                remaining -= count;
            }

            cancellation.ThrowIfCancellationRequested();
            await WriteFrame(tls, writeLock, new byte[] { Start, 4 }, 2, connection);
        }
    }

    private static byte[] TextFrame(byte type, string message, int extraBytes = 0)
    {
        byte[] text = Encoding.UTF8.GetBytes(message);
        var frame = new byte[4 + text.Length + extraBytes];
        frame[0] = Start;
        frame[1] = type;
        BinaryPrimitives.WriteUInt16BigEndian(frame.AsSpan(2), (ushort)text.Length);
        text.CopyTo(frame, 4);
        return frame;
    }

    private static async Task WriteFrame(SslStream tls, SemaphoreSlim writeLock, byte[] frame, int length,
        CancellationToken connection)
    {
        await writeLock.WaitAsync(connection);
        try { await tls.WriteAsync(frame.AsMemory(0, length), connection); }
        finally { writeLock.Release(); }
    }

    private static List<FileInfo> SelectedFiles(IntPtr foreground)
    {
        var className = new StringBuilder(64);
        GetClassName(foreground, className, className.Capacity);
        if (className.ToString() is not ("CabinetWClass" or "ExploreWClass")) return [];
        var tab = FindWindowEx(foreground, IntPtr.Zero, "ShellTabWindowClass", null);
        var shellType = Type.GetTypeFromProgID("Shell.Application");
        if (shellType is null || Activator.CreateInstance(shellType) is not { } shell) return [];
        dynamic browsers = ((dynamic)shell).Windows();
        foreach (dynamic browser in browsers)
        {
            if (new IntPtr(Convert.ToInt64(browser.HWND)) != foreground) continue;
            if (tab != IntPtr.Zero && GetBrowserTab((object)browser) != tab) continue;
            dynamic selection = browser.Document.SelectedItems();
            var files = new List<FileInfo>();
            foreach (dynamic item in selection)
            {
                if (!item.IsFileSystem || item.IsFolder) continue;
                string path = item.Path;
                if (Path.IsPathFullyQualified(path)) files.Add(new FileInfo(path));
            }
            return files;
        }
        return [];
    }

    internal static IntPtr GetBrowserTab(object browser)
    {
        if (browser is not BrowserServiceProvider provider) return IntPtr.Zero;
        var shellBrowser = new Guid("000214E2-0000-0000-C000-000000000046");
        if (provider.QueryService(ref shellBrowser, ref shellBrowser, out var service) != 0
            || service is not OleWindow window || window.GetWindow(out var tab) != 0)
            return IntPtr.Zero;
        return tab;
    }

    [ComImport, Guid("6D5140C1-7436-11CE-8034-00AA006009FA"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface BrowserServiceProvider
    {
        [PreserveSig]
        int QueryService(ref Guid service, ref Guid interfaceId, [MarshalAs(UnmanagedType.Interface)] out object value);
    }

    [ComImport, Guid("00000114-0000-0000-C000-000000000046"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface OleWindow
    {
        [PreserveSig]
        int GetWindow(out IntPtr window);
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetClassName(IntPtr window, StringBuilder className, int capacity);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr FindWindowEx(IntPtr parent, IntPtr after, string className, string? title);
}
