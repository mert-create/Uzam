using System.IO;
using System.Net.Security;
using System.Net.Sockets;
using System.Threading.Channels;

namespace Nexora.Host;

internal sealed class PresentationSession : IAsyncDisposable
{
    private readonly SslStream tls;
    private readonly SemaphoreSlim writeLock;
    private readonly TcpClient client;
    private readonly CancellationToken connection;
    private readonly Action<byte, byte, byte> pressShortcut;
    private readonly Action<string, bool> typeText;
    private readonly Func<CancellationToken, Task> closeAllAndShutdown;
    private readonly SemaphoreSlim updateLock = new(1, 1);
    private readonly Channel<Func<Task>> commandQueue = Channel.CreateUnbounded<Func<Task>>(
        new UnboundedChannelOptions { SingleReader = true, SingleWriter = false });
    private readonly Task commandWorker;
    private readonly object watchGate = new();
    private PresentationState? lastState;
    private long? retryPreviewAt;
    private CancellationTokenSource? watchLifetime;
    private Task watcher = Task.CompletedTask;

    internal PresentationSession(SslStream tls, SemaphoreSlim writeLock, TcpClient client,
        CancellationToken connection, Action<byte, byte, byte> pressShortcut, Action<string, bool> typeText,
        Func<CancellationToken, Task> closeAllAndShutdown)
    {
        this.tls = tls;
        this.writeLock = writeLock;
        this.client = client;
        this.connection = connection;
        this.pressShortcut = pressShortcut;
        this.typeText = typeText;
        this.closeAllAndShutdown = closeAllAndShutdown;
        commandWorker = Task.Run(RunCommandWorker);
    }

    internal void EnqueueAction(byte action, byte param)
    {
        if (action == 10)
        {
            // Cancel watcher immediately so closing PresentationActivity never stalls anything.
            CancelWatchNoWait();
            return;
        }
        commandQueue.Writer.TryWrite(() => HandleActionInternal(action, param));
    }

    internal void EnqueueGotoSlide(int slideNumber) =>
        commandQueue.Writer.TryWrite(() => Update(connection, change: () => PowerPointController.Goto(slideNumber, typeText)));

    internal void EnqueueOpenUploadedFile(string path) =>
        commandQueue.Writer.TryWrite(() => Update(connection, change: () => PowerPointController.OpenPresentationFile(path), force: true));

    internal void EnqueueRefresh() =>
        commandQueue.Writer.TryWrite(() => Update(connection, force: false));

    private async Task RunCommandWorker()
    {
        try
        {
            await foreach (var work in commandQueue.Reader.ReadAllAsync(connection).ConfigureAwait(false))
            {
                try { await work().ConfigureAwait(false); }
                catch (OperationCanceledException) when (connection.IsCancellationRequested) { break; }
                catch (Exception error) when (error is IOException or SocketException or ObjectDisposedException)
                {
                    client.Close();
                    break;
                }
                catch (Exception) { }
            }
        }
        catch (OperationCanceledException) when (connection.IsCancellationRequested) { }
    }

    private async Task HandleActionInternal(byte action, byte param)
    {
        switch (action)
        {
            case >= 1 and <= 7:
                await Update(connection, change: () => PowerPointController.Act(action, pressShortcut)).ConfigureAwait(false);
                break;
            case 8:
                await Update(connection, force: param == 1).ConfigureAwait(false);
                break;
            case 9:
                await Update(connection, force: true).ConfigureAwait(false);
                StartWatching();
                break;
            case 11:
                await Update(connection, change: () => PowerPointController.OpenSavedPresentationFile(), force: true).ConfigureAwait(false);
                break;
            case 12:
                await Update(connection, change: () => PowerPointController.ClosePresentation(pressShortcut), force: true).ConfigureAwait(false);
                break;
            case 13:
                await closeAllAndShutdown(connection).ConfigureAwait(false);
                break;
        }
    }

    private void StartWatching()
    {
        lock (watchGate)
        {
            if (watchLifetime is not null || connection.IsCancellationRequested) return;
            watchLifetime = CancellationTokenSource.CreateLinkedTokenSource(connection);
            watcher = Task.Run(() => Watch(watchLifetime.Token));
        }
    }

    private void CancelWatchNoWait()
    {
        lock (watchGate)
        {
            if (watchLifetime is null) return;
            try { watchLifetime.Cancel(); } catch (ObjectDisposedException) { }
            watchLifetime = null;
        }
    }

    private async Task Update(CancellationToken cancellation, Action? change = null, bool force = false,
        bool poll = false)
    {
        // Keep the COM operation, its snapshot and the cache update in the same order on the wire.
        await updateLock.WaitAsync(cancellation).ConfigureAwait(false);
        try
        {
            if (change is not null)
            {
                await Task.Run(change, cancellation).ConfigureAwait(false);
                await Task.Delay(120, cancellation).ConfigureAwait(false);
            }

            (string, int, int)? lastPreview = lastState is null ? null :
                (lastState.PresentationName, lastState.CurrentSlide, lastState.TotalSlides);
            bool retry = retryPreviewAt is long due && Environment.TickCount64 >= due;
            var snapshot = await Task.Run(() => PowerPointController.Capture(lastPreview, force || retry),
                cancellation).ConfigureAwait(false);
            cancellation.ThrowIfCancellationRequested();
            if (poll && snapshot.State == lastState && !retry) return;

            // Stopping a watch may discard a capture, but must never interrupt a TLS frame.
            await PresentationProtocol.Send(tls, writeLock, snapshot, connection).ConfigureAwait(false);
            lastState = snapshot.State;
            if (snapshot.CurrentPreview is not null || snapshot.NextPreview is not null)
            {
                // PowerPoint can reject Export while it is busy changing slides.
                int slide = lastState.CurrentSlide;
                bool missing = slide is > 0 and <= ushort.MaxValue && snapshot.CurrentPreview is { Length: 0 }
                    || slide is > 0 and < ushort.MaxValue && slide < lastState.TotalSlides && snapshot.NextPreview is { Length: 0 };
                retryPreviewAt = missing ? Environment.TickCount64 + 5000 : null;
            }
        }
        finally { updateLock.Release(); }
    }

    private async Task Watch(CancellationToken cancellation)
    {
        try
        {
            while (true)
            {
                await Task.Delay(750, cancellation).ConfigureAwait(false);
                await Update(cancellation, poll: true).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException) when (cancellation.IsCancellationRequested) { }
        catch (Exception error) when (error is IOException or SocketException or ObjectDisposedException)
        {
            client.Close();
        }
    }

    public async ValueTask DisposeAsync()
    {
        commandQueue.Writer.TryComplete();
        CancellationTokenSource? cts;
        Task currentWatcher;
        lock (watchGate)
        {
            cts = watchLifetime;
            watchLifetime = null;
            currentWatcher = watcher;
        }
        try
        {
            if (cts is not null)
            {
                cts.Cancel();
                cts.Dispose();
            }
            // Wait briefly for in-flight COM tasks without hanging shutdown forever.
            await Task.WhenAny(Task.WhenAll(currentWatcher, commandWorker), Task.Delay(1500)).ConfigureAwait(false);
        }
        finally
        {
            updateLock.Dispose();
        }
    }
}
