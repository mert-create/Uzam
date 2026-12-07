using System.Buffers.Binary;
using System.IO;
using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;
using System.Text;
using System.Threading.Channels;
using System.Windows;
using System.Windows.Controls;

namespace Nexora.Host;

internal static class Program
{
    [STAThread]
    private static void Main() => new Application().Run(new HostWindow());
}

internal sealed partial class HostWindow : Window
{
    private const int Port = 47832;
    private const byte ShortcutProtocol = 25;
    private const byte CaptureScreenCommand = 41;
    private const byte EnterCommand = 42;
    private const int MaxScreenshotBytes = 16 * 1024 * 1024;
    private const byte SwitchWindowCommand = 45;
    private const byte TaskViewCommand = 48;
    private const byte PresentationActionCommand = 49;
    private const byte PresentationGotoSlideCommand = 50;
    private const byte PresentationUploadFileCommand = 51;
    private const int MaxPresentationFileBytes = 150 * 1024 * 1024;
    private static readonly HashSet<string> BrowserProcesses = new(StringComparer.OrdinalIgnoreCase)
    {
        "chrome", "msedge", "firefox", "brave", "opera", "opera_gx", "vivaldi",
        "chromium", "waterfox", "librewolf", "zen", "thorium", "floorp", "arc", "iexplore"
    };
    private static readonly (byte Modifier, byte Key)[] KeyboardShortcuts =
    {
        (0x11, 0x5A), (0x11, 0x59), (0x11, 0x58), (0x11, 0x43), (0x11, 0x56), (0x11, 0x41),
        (0x11, 0x53), (0x11, 0x46), (0x11, 0x50), (0x11, 0x54), (0x12, 0x09), (0x5B, 0x44)
    };
    private readonly TextBlock status = new() { TextWrapping = TextWrapping.Wrap, Margin = new(0, 16, 0, 12) };
    private readonly CancellationTokenSource windowLifetime = new();
    private CancellationTokenSource? session;
    private PresentationSession? activePresentation;

    public HostWindow()
    {
        Title = IsRunningElevated() ? "Uzam (Yönetici)" : "Uzam";
        Icon = System.Windows.Media.Imaging.BitmapFrame.Create(new Uri("pack://application:,,,/mert.ico"));
        Width = 480;
        Height = 280;
        var panel = new StackPanel { Margin = new(24) };
        panel.Children.Add(new TextBlock { Text = "Telefonu bağla", FontSize = 24 });
        panel.Children.Add(status);
        var toggle = new Button { Content = "Dinlemeyi başlat", Padding = new(12, 6, 12, 6) };
        panel.Children.Add(toggle);
        var usb = new Button { Content = "USB’yi hazırla", Padding = new(12, 6, 12, 6), Margin = new(0, 8, 0, 0) };
        var usbStatus = new TextBlock { TextWrapping = TextWrapping.Wrap, Margin = new(0, 6, 0, 0) };
        panel.Children.Add(usb);
        panel.Children.Add(usbStatus);
        var slideRow = new Grid { Margin = new(0, 12, 0, 0) };
        slideRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        slideRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var pickSlide = new Button { Content = "Sunum dosyası seç", Padding = new(12, 6, 12, 6) };
        var clearSlide = new Button { Content = "Temizle", Padding = new(10, 6, 10, 6), Margin = new(8, 0, 0, 0) };
        Grid.SetColumn(pickSlide, 0);
        Grid.SetColumn(clearSlide, 1);
        slideRow.Children.Add(pickSlide);
        slideRow.Children.Add(clearSlide);
        var slideStatus = new TextBlock { TextWrapping = TextWrapping.Wrap, Margin = new(0, 6, 0, 0) };
        void RefreshSlideStatus()
        {
            string savedName = PowerPointController.GetSavedPresentationName();
            slideStatus.Text = string.IsNullOrEmpty(savedName)
                ? "Hazır sunum seçilmedi."
                : $"Hazır sunum: {savedName}";
            clearSlide.IsEnabled = !string.IsNullOrEmpty(savedName);
        }
        RefreshSlideStatus();
        pickSlide.Click += (_, _) =>
        {
            var picker = new Microsoft.Win32.OpenFileDialog
            {
                Title = "Sunum dosyası seç",
                Filter = "Sunum dosyaları (*.pptx;*.ppt;*.ppsx;*.pps;*.pptm;*.potx;*.odp;*.pdf)|*.pptx;*.ppt;*.ppsx;*.pps;*.pptm;*.potx;*.odp;*.pdf|Tüm dosyalar (*.*)|*.*"
            };
            if (picker.ShowDialog(this) == true)
            {
                if (PowerPointController.IsAllowedPresentationExtension(picker.FileName))
                    PowerPointController.SetSavedPresentationPath(picker.FileName);
                else
                    MessageBox.Show(this, "Desteklenen sunum formatı seçin (.pptx, .ppt, .ppsx, .odp, .pdf).",
                        "Sunum dosyası", MessageBoxButton.OK, MessageBoxImage.Information);
                RefreshSlideStatus();
                activePresentation?.EnqueueRefresh();
            }
        };
        clearSlide.Click += (_, _) =>
        {
            PowerPointController.SetSavedPresentationPath(null);
            RefreshSlideStatus();
            activePresentation?.EnqueueRefresh();
        };
        panel.Children.Add(slideRow);
        panel.Children.Add(slideStatus);
        Height = 435;
        MinHeight = 415;
        usb.Click += async (_, _) =>
        {
            usb.IsEnabled = false;
            usbStatus.Text = "USB kontrol ediliyor…";
            try
            {
                await PrepareUsb();
                if (session is null)
                    toggle.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                usbStatus.Text = session is not null
                    ? "USB hazır. Telefonda USB’ye basın."
                    : "USB tüneli hazır. Dinleyici durumunu yukarıdan kontrol edin.";
            }
            catch (Exception error) { usbStatus.Text = error.Message; }
            finally { usb.IsEnabled = true; }
        };
        Content = panel;
        status.Text = "Bağlantı kapalı.";
        _ = Voice.WarmUpAsync(windowLifetime.Token);
        Closed += (_, _) =>
        {
            session?.Cancel();
            windowLifetime.Cancel();
        };
        toggle.Click += async (_, _) =>
        {
            if (session is not null)
            {
                session.Cancel();
                toggle.IsEnabled = false;
                return;
            }

            using var lifetime = new CancellationTokenSource();
            session = lifetime;
            toggle.Content = "Dinlemeyi durdur";
            try { await Listen(lifetime.Token); }
            catch (OperationCanceledException) when (lifetime.IsCancellationRequested)
            { status.Text = "Bağlantı kapalı."; }
            catch (SocketException error) when (error.SocketErrorCode == SocketError.AddressAlreadyInUse)
            { status.Text = $"Port {Port} kullanımda. Önce açık olan diğer Uzam penceresini kapatıp tekrar deneyin."; }
            catch (Exception error) { status.Text = error.Message; }
            finally
            {
                session = null;
                toggle.Content = "Dinlemeyi başlat";
                toggle.IsEnabled = true;
            }
        };
    }

    private static async Task PrepareUsb()
    {
        var sdkRoots = new[]
        {
            Environment.GetEnvironmentVariable("ANDROID_HOME"),
            Environment.GetEnvironmentVariable("ANDROID_SDK_ROOT"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Android", "Sdk")
        };
        var adb = sdkRoots.Where(root => !string.IsNullOrWhiteSpace(root))
            .Select(root => Path.Combine(root!, "platform-tools", "adb.exe"))
            .FirstOrDefault(File.Exists) ?? "adb.exe";
        var start = new ProcessStartInfo(adb)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardError = true
        };
        foreach (var argument in new[] { "-d", "reverse", $"tcp:{Port}", $"tcp:{Port}" })
            start.ArgumentList.Add(argument);

        Process process;
        try { process = Process.Start(start)!; }
        catch (System.ComponentModel.Win32Exception error) when (error.NativeErrorCode is 2 or 3)
        { throw new InvalidOperationException("ADB bulunamadı. Android SDK Platform-Tools’u kurun.", error); }
        using (process)
        using (var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(15)))
        {
            var stderr = process.StandardError.ReadToEndAsync(timeout.Token);
            try
            {
                await process.WaitForExitAsync(timeout.Token);
                var detail = (await stderr).Trim();
                if (process.ExitCode == 0) return;
                if (detail.Contains("unauthorized", StringComparison.OrdinalIgnoreCase))
                    throw new InvalidOperationException("Telefonun kilidini açıp USB hata ayıklama iznini onaylayın.");
                throw new InvalidOperationException($"USB hazırlanamadı. Veri kablosunu ve USB hata ayıklamayı kontrol edin. {detail}");
            }
            catch (OperationCanceledException)
            {
                try { process.Kill(); } catch (InvalidOperationException) { }
                throw new TimeoutException("ADB yanıt vermedi. Telefonun bağlantısını kontrol edip tekrar deneyin.");
            }
        }
    }

    private async Task Listen(CancellationToken cancellation)
    {
        var addresses = NetworkInterface.GetAllNetworkInterfaces()
            .Where(adapter => adapter.OperationalStatus == OperationalStatus.Up)
            .SelectMany(adapter => adapter.GetIPProperties().UnicastAddresses)
            .Select(address => address.Address)
            .Where(address => address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(address));
        var endpoint = $"Telefonun adres alanına girin: {string.Join(", ", addresses)} (port {Port})";
        var listener = new TcpListener(IPAddress.Any, Port);
        listener.Start(4);
        try
        {
            while (true)
            {
                status.Text = endpoint;
                using var client = await listener.AcceptTcpClientAsync(cancellation);
                try { await Control(client, cancellation); }
                catch (Exception error) when (error is IOException or SocketException or System.Security.Authentication.AuthenticationException or OperationCanceledException)
                {
                    cancellation.ThrowIfCancellationRequested();
                    status.Text = "Bağlantı sona erdi.";
                    await Task.Delay(700, cancellation);
                }
            }
        }
        finally { listener.Stop(); }
    }

    private void SetStatus(string text)
    {
        if (Dispatcher.CheckAccess()) status.Text = text;
        else Dispatcher.BeginInvoke(() => status.Text = text);
    }

    private async Task Control(TcpClient client, CancellationToken cancellation)
    {
        client.NoDelay = true;
        try
        {
            client.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.KeepAlive, true);
            client.Client.SetSocketOption(SocketOptionLevel.Tcp, SocketOptionName.TcpKeepAliveTime, 10);
            client.Client.SetSocketOption(SocketOptionLevel.Tcp, SocketOptionName.TcpKeepAliveInterval, 2);
            client.Client.SetSocketOption(SocketOptionLevel.Tcp, SocketOptionName.TcpKeepAliveRetryCount, 3);
        }
        catch (SocketException) { }

        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest("CN=Uzam", key, HashAlgorithmName.SHA256);
        using var generated = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-1), DateTimeOffset.UtcNow.AddHours(1));
        using var cert = ImportServerCertificate(generated);
        using var tls = new SslStream(client.GetStream());
        using var pairing = CancellationTokenSource.CreateLinkedTokenSource(cancellation);
        pairing.CancelAfter(TimeSpan.FromSeconds(60));
        await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions { ServerCertificate = cert }, pairing.Token);

        var buffer = new byte[3];
        await tls.ReadExactlyAsync(buffer.AsMemory(0, 1), pairing.Token);
        if (buffer[0] is >= 2 and <= ShortcutProtocol)
        {
            await tls.WriteAsync(buffer.AsMemory(0, 1), pairing.Token);
        }
        else if (buffer[0] != 1)
        {
            return;
        }

        var code = Convert.ToHexString(SHA256.HashData(cert.RawData).AsSpan(0, 12));
        var approved = MessageBox.Show(this,
            $"Telefondaki kodla karşılaştırın:\n\n{code}\n\nKod aynıysa ve bağlantıyı siz başlattıysanız onaylayın.",
            "Telefon eşleştirme", MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.Yes)
            == MessageBoxResult.Yes;
        pairing.Token.ThrowIfCancellationRequested();
        await tls.WriteAsync(new byte[] { approved ? (byte)1 : (byte)0 }, pairing.Token);
        if (!approved) return;

        string endpointText = $"Telefon bağlı · {client.Client.RemoteEndPoint}";
        SetStatus(endpointText);
        bool dragging = false;
        bool uipiWarned = false;
        using var writeLock = new SemaphoreSlim(1, 1);
        using var transferLifetime = CancellationTokenSource.CreateLinkedTokenSource(cancellation);
        var presentation = new PresentationSession(tls, writeLock, client, transferLifetime.Token,
            PressShortcut, TypeText, CloseAllAppsAndShutdown);
        activePresentation = presentation;
        CancellationTokenSource? fileCancellation = null;
        Task fileTransfer = Task.CompletedTask;
        CancellationTokenSource? voiceCancellation = null;
        Task voiceRequest = Task.CompletedTask;
        Task screenshotTask = Task.CompletedTask;
        Task linkTask = Task.CompletedTask;
        using var brightnessLifetime = CancellationTokenSource.CreateLinkedTokenSource(cancellation);
        var brightness = Channel.CreateBounded<(int Delta, int? Level)>(16);
        var brightnessWorker = RunBrightnessQueue(brightness.Reader, brightnessLifetime.Token);
        var reader = new BufferedTlsReader(tls);
        try
        {
            // Run the entire input/packet loop off the WPF UI thread so mouse movement
            // never waits on WPF Dispatcher scheduling or slow background commands.
            await Task.Run(async () =>
            {
                while (true)
                {
                    await reader.ReadExactlyAsync(buffer, 3, cancellation).ConfigureAwait(false);
                    cancellation.ThrowIfCancellationRequested();
                    switch (buffer[0])
                    {
                        case 1:
                        {
                            int dx = (sbyte)buffer[1];
                            int dy = (sbyte)buffer[2];
                            // Coalesce any additional mouse moves already sitting in the read buffer.
                            while (reader.Available >= 3 && reader.PeekByte() == 1)
                            {
                                reader.ReadBuffered3(buffer);
                                dx += (sbyte)buffer[1];
                                dy += (sbyte)buffer[2];
                            }
                            if (dx != 0 || dy != 0)
                            {
                                if (MoveMouse(dx, dy))
                                {
                                    if (uipiWarned)
                                    {
                                        uipiWarned = false;
                                        SetStatus(endpointText);
                                    }
                                }
                                else if (!uipiWarned)
                                {
                                    uipiWarned = true;
                                    SetStatus("Yönetici penceresi önde: Windows imleç kontrolünü engelliyor.");
                                }
                            }
                            break;
                        }
                        case 2:
                            if (dragging)
                            {
                                mouse_event(4, 0, 0, 0, UIntPtr.Zero);
                                dragging = false;
                            }
                            Click(2, 4);
                            break;
                        case 3:
                            Click(8, 16);
                            break;
                        case 4:
                            mouse_event(0x0800, 0, 0, unchecked((uint)((sbyte)buffer[1] * 120)), UIntPtr.Zero);
                            break;
                        case 5:
                            PressControlTab((sbyte)buffer[1] < 0 ? (byte)0x10 : (byte)0);
                            break;
                        case 6:
                            PressControlTab(0x12); // Ctrl+Alt+Tab keeps the app switcher open.
                            break;
                        case 7:
                            PressShortcut(0x5B, 0, 0x44);
                            break;
                        case 8:
                            OpenTarget("https://web.whatsapp.com/");
                            break;
                        case 9:
                            OpenTarget("shell:Downloads");
                            break;
                        case 10:
                            OpenTarget("https://www.youtube.com/");
                            break;
                        case 11:
                            PressShortcut(0, 0, 0xAD);
                            break;
                        case 12:
                            PressShortcut(0, 0, 0xB3);
                            break;
                        case 13:
                            if (!LockWorkStation()) SetStatus("Windows oturumu kilitlenemedi.");
                            break;
                        case 14:
                        case 18:
                        case 22:
                            int length = (buffer[1] << 8) | buffer[2];
                            if (length is 0 or > 2048) return;
                            string value = await ReadTextPayload(reader, length, cancellation).ConfigureAwait(false);
                            if (buffer[0] == 14) OpenWebShortcut(value);
                            else TypeText(value, submit: buffer[0] == 22);
                            break;
                        case 15:
                            if (dragging)
                            {
                                mouse_event(4, 0, 0, 0, UIntPtr.Zero);
                                dragging = false;
                            }
                            CloseForegroundTabOrWindow();
                            break;
                        case 23:
                            if (dragging)
                            {
                                mouse_event(4, 0, 0, 0, UIntPtr.Zero);
                                dragging = false;
                            }
                            PressShortcut(0x12, 0, 0x73);
                            break;
                        case 24:
                            HandleBackForward(forward: false, youtubeSeek: buffer[1] == 1);
                            break;
                        case 25:
                            PressShortcut(0, 0, 0x46);
                            break;
                        case 26:
                            PressShortcut(0x5B, 0x10, 0x53);
                            break;
                        case 27:
                            PressShortcut(0, 0, 0xAE);
                            break;
                        case 28:
                            PressShortcut(0, 0, 0xAF);
                            break;
                        case 29 or 30:
                            brightness.Writer.TryWrite((buffer[0] == 30 ? 10 : -10, null));
                            break;
                        case 33:
                            HandleBackForward(forward: true, youtubeSeek: buffer[1] == 1);
                            break;
                        case 34:
                            PressShortcut(0x5B, 0x11, 0x56);
                            break;
                        case 36:
                            MaximizeForegroundWindow();
                            break;
                        case 37:
                            PressShortcut(0, 0, 0x74);
                            break;
                        case 38:
                            PressShortcut(0x11, 0x10, 0x54);
                            break;
                        case 35:
                            bool volumeUp = (sbyte)buffer[1] > 0;
                            if (IsWindowSwitcherActive())
                                PressShortcut(0, 0, volumeUp ? (byte)0x27 : (byte)0x25);
                            else
                                PressControlTab(volumeUp ? (byte)0x10 : (byte)0);
                            break;
                        case 32:
                            PressShortcut(0x11, 0, 0x54);
                            break;
                        case CaptureScreenCommand:
                            if (screenshotTask.IsCompleted)
                            {
                                screenshotTask = Task.Run(async () =>
                                {
                                    try { await SendScreenshot(tls, writeLock, transferLifetime.Token).ConfigureAwait(false); }
                                    catch (Exception error) when (error is IOException or SocketException or ObjectDisposedException)
                                    { client.Close(); }
                                    catch (OperationCanceledException) { }
                                });
                            }
                            break;
                        case EnterCommand:
                            PressShortcut(0, 0, 0x0D);
                            break;
                        case SwitchWindowCommand:
                            bool forward = (sbyte)buffer[1] > 0;
                            if (IsWindowSwitcherActive())
                                PressShortcut(0, 0, forward ? (byte)0x27 : (byte)0x25);
                            else
                                PressShortcut(0x12, forward ? (byte)0 : (byte)0x10, 0x1B);
                            break;
                        case TaskViewCommand:
                            PressShortcut(0x5B, 0, 0x09);
                            break;
                        case PresentationActionCommand:
                            presentation.EnqueueAction(buffer[1], buffer[2]);
                            break;
                        case PresentationGotoSlideCommand:
                            int slideNumber = (buffer[1] << 8) | buffer[2];
                            if (slideNumber >= 1) presentation.EnqueueGotoSlide(slideNumber);
                            break;
                        case PresentationUploadFileCommand:
                            if (buffer[1] != 1) return;
                            string? uploadedPath = await ReceivePresentationFile(reader, cancellation).ConfigureAwait(false);
                            if (uploadedPath is null) return;
                            SetStatus($"Sunum dosyası açılıyor · {Path.GetFileName(uploadedPath)}");
                            presentation.EnqueueOpenUploadedFile(uploadedPath);
                            break;
                        case VoiceRequest:
                            int voiceSize = (buffer[1] << 8) | buffer[2];
                            if (voiceSize is < 1 or > 2048) return;
                            string transcript = await ReadTextPayload(reader, voiceSize, cancellation).ConfigureAwait(false);
                            voiceCancellation?.Cancel();
                            var previousVoice = voiceRequest;
                            var nextVoiceCts = CancellationTokenSource.CreateLinkedTokenSource(transferLifetime.Token);
                            voiceCancellation = nextVoiceCts;
                            voiceRequest = Task.Run(async () =>
                            {
                                try { await previousVoice.ConfigureAwait(false); } catch (Exception) { }
                                await HandleVoice(transcript, tls, writeLock, brightness.Writer,
                                    nextVoiceCts.Token, transferLifetime.Token).ConfigureAwait(false);
                            });
                            break;
                        case VoiceCancel:
                            voiceCancellation?.Cancel();
                            SetStatus("Sesli komut telefondan durduruldu.");
                            break;
                        case FileTransfer.Start:
                            if (!fileTransfer.IsCompleted) break;
                            fileCancellation?.Dispose();
                            fileCancellation = CancellationTokenSource.CreateLinkedTokenSource(transferLifetime.Token);
                            var transferFg = GetForegroundWindow();
                            var transferCts = fileCancellation;
                            fileTransfer = Task.Run(() => FileTransfer.SendSelected(tls, writeLock, client,
                                transferCts.Token, transferLifetime.Token, transferFg));
                            break;
                        case FileTransfer.Cancel:
                            fileCancellation?.Cancel();
                            break;
                        case 40:
                            if (linkTask.IsCompleted)
                            {
                                linkTask = Task.Run(async () =>
                                {
                                    try
                                    {
                                        await writeLock.WaitAsync(transferLifetime.Token).ConfigureAwait(false);
                                        try { await SendBrowserLink(tls, transferLifetime.Token).ConfigureAwait(false); }
                                        finally { writeLock.Release(); }
                                    }
                                    catch (Exception error) when (error is IOException or SocketException or ObjectDisposedException)
                                    { client.Close(); }
                                    catch (OperationCanceledException) { }
                                });
                            }
                            break;
                        case 39 when buffer[1] <= 100:
                            brightness.Writer.TryWrite((0, buffer[1]));
                            break;
                        case 31:
                            PressShortcut(0, 0, 0x1B);
                            break;
                        case 16:
                            _ = Task.Run(() => RequestShutdown(transferLifetime.Token));
                            break;
                        case 17 when buffer[1] < KeyboardShortcuts.Length:
                            var (modifier, virtualKey) = KeyboardShortcuts[buffer[1]];
                            PressShortcut(modifier, 0, virtualKey);
                            break;
                        case 19 when !dragging:
                            mouse_event(2, 0, 0, 0, UIntPtr.Zero);
                            dragging = true;
                            break;
                        case 20 when dragging:
                            mouse_event(4, 0, 0, 0, UIntPtr.Zero);
                            dragging = false;
                            break;
                        case 19 or 20:
                            break;
                        case 21:
                            Click(2, 4);
                            Click(2, 4);
                            break;
                        default:
                            return;
                    }
                }
            }, cancellation);
        }
        finally
        {
            if (activePresentation == presentation) activePresentation = null;
            if (dragging) mouse_event(4, 0, 0, 0, UIntPtr.Zero);
            brightnessLifetime.Cancel();
            transferLifetime.Cancel();
            voiceCancellation?.Cancel();
            try
            {
                await Task.WhenAll(fileTransfer, voiceRequest, screenshotTask, linkTask,
                    presentation.DisposeAsync().AsTask());
            }
            catch (Exception) { }
            finally
            {
                fileCancellation?.Dispose();
                voiceCancellation?.Dispose();
            }
            await brightnessWorker;
        }
    }

    private static X509Certificate2 ImportServerCertificate(X509Certificate2 generated)
    {
        // Schannel needs a user key container for the server's private key.
        // Without PersistKeySet, disposing the imported certificate deletes the container.
        var pfx = generated.Export(X509ContentType.Pfx);
        try
        {
            return new X509Certificate2(pfx, (string?)null, X509KeyStorageFlags.UserKeySet);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(pfx);
        }
    }

    private sealed class BufferedTlsReader(SslStream stream)
    {
        private readonly byte[] buf = new byte[4096];
        private int offset;
        private int count;

        public int Available => count - offset;
        public byte PeekByte() => buf[offset];

        public void ReadBuffered3(byte[] dst)
        {
            dst[0] = buf[offset++];
            dst[1] = buf[offset++];
            dst[2] = buf[offset++];
        }

        public ValueTask ReadExactlyAsync(byte[] dst, int length, CancellationToken cancellation)
        {
            if (Available >= length)
            {
                Buffer.BlockCopy(buf, offset, dst, 0, length);
                offset += length;
                return ValueTask.CompletedTask;
            }
            return ReadExactlySlowAsync(dst, length, cancellation);
        }

        private async ValueTask ReadExactlySlowAsync(byte[] dst, int length, CancellationToken cancellation)
        {
            int written = 0;
            while (written < length)
            {
                if (Available == 0)
                {
                    offset = 0;
                    count = await stream.ReadAsync(buf, cancellation).ConfigureAwait(false);
                    if (count == 0) throw new EndOfStreamException();
                }
                int take = Math.Min(Available, length - written);
                Buffer.BlockCopy(buf, offset, dst, written, take);
                offset += take;
                written += take;
            }
        }

        public async ValueTask<int> ReadSomeAsync(byte[] dst, int maxLength, CancellationToken cancellation)
        {
            if (Available > 0)
            {
                int take = Math.Min(Available, maxLength);
                Buffer.BlockCopy(buf, offset, dst, 0, take);
                offset += take;
                return take;
            }
            int read = await stream.ReadAsync(dst.AsMemory(0, maxLength), cancellation).ConfigureAwait(false);
            if (read == 0) throw new EndOfStreamException();
            return read;
        }
    }

    private static bool MoveMouse(int dx, int dy)
    {
        var input = new NativeInput[]
        {
            new()
            {
                Type = 0, // INPUT_MOUSE
                Data = new InputData
                {
                    Mouse = new MouseInput { X = dx, Y = dy, Flags = 0x0001 } // MOUSEEVENTF_MOVE
                }
            }
        };
        return SendInput(1, input, Marshal.SizeOf<NativeInput>()) == 1;
    }

    private static void Click(uint down, uint up)
    {
        mouse_event(down, 0, 0, 0, UIntPtr.Zero);
        mouse_event(up, 0, 0, 0, UIntPtr.Zero);
    }

    private static async Task<string> ReadTextPayload(BufferedTlsReader reader, int length, CancellationToken cancellation)
    {
        var payload = new byte[length];
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellation);
        timeout.CancelAfter(TimeSpan.FromSeconds(5));
        await reader.ReadExactlyAsync(payload, length, timeout.Token).ConfigureAwait(false);
        return Encoding.UTF8.GetString(payload);
    }

    private static async Task<string?> ReceivePresentationFile(BufferedTlsReader reader, CancellationToken cancellation)
    {
        var meta = new byte[2];
        await reader.ReadExactlyAsync(meta, 2, cancellation).ConfigureAwait(false);
        int nameLength = BinaryPrimitives.ReadUInt16BigEndian(meta);
        if (nameLength is 0 or > 255) return null;

        var nameBytes = new byte[nameLength];
        await reader.ReadExactlyAsync(nameBytes, nameLength, cancellation).ConfigureAwait(false);
        string fileName = Encoding.UTF8.GetString(nameBytes);

        var sizeBytes = new byte[4];
        await reader.ReadExactlyAsync(sizeBytes, 4, cancellation).ConfigureAwait(false);
        int fileSize = BinaryPrimitives.ReadInt32BigEndian(sizeBytes);
        if (fileSize is <= 0 or > MaxPresentationFileBytes) return null;
        if (!PowerPointController.IsAllowedPresentationExtension(fileName)) return null;

        string destPath = PowerPointController.PrepareReceivedSlidePath(fileName);
        string tempPath = destPath + $".{Guid.NewGuid():N}.part";
        var chunk = new byte[65536];
        try
        {
            await using (var output = new FileStream(tempPath, FileMode.Create, FileAccess.Write, FileShare.None,
                chunk.Length, FileOptions.Asynchronous | FileOptions.SequentialScan))
            {
                int remaining = fileSize;
                while (remaining > 0)
                {
                    int toRead = Math.Min(chunk.Length, remaining);
                    int read = await reader.ReadSomeAsync(chunk, toRead, cancellation).ConfigureAwait(false);
                    await output.WriteAsync(chunk.AsMemory(0, read), cancellation).ConfigureAwait(false);
                    remaining -= read;
                }
                await output.FlushAsync(cancellation).ConfigureAwait(false);
            }
            File.Move(tempPath, destPath, overwrite: true);
            return destPath;
        }
        catch
        {
            try { if (File.Exists(tempPath)) File.Delete(tempPath); } catch (IOException) { }
            throw;
        }
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern uint GetClipboardSequenceNumber();

    private async Task SendScreenshot(SslStream tls, SemaphoreSlim writeLock, CancellationToken cancellation)
    {
        byte[] payload = await Task.Run(CapturePrimaryScreen, cancellation);
        var header = new byte[5];
        header[0] = CaptureScreenCommand;
        System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(1), payload.Length);
        await writeLock.WaitAsync(cancellation);
        try
        {
            await tls.WriteAsync(header, cancellation);
            if (payload.Length != 0) await tls.WriteAsync(payload, cancellation);
        }
        finally { writeLock.Release(); }
    }

    private static byte[] CapturePrimaryScreen()
    {
        var screen = System.Windows.Forms.Screen.PrimaryScreen;
        if (screen is null) return Array.Empty<byte>();
        var bounds = screen.Bounds;
        try
        {
            using var bitmap = new System.Drawing.Bitmap(bounds.Width, bounds.Height,
                System.Drawing.Imaging.PixelFormat.Format24bppRgb);
            using (var graphics = System.Drawing.Graphics.FromImage(bitmap))
                graphics.CopyFromScreen(bounds.Location, System.Drawing.Point.Empty, bounds.Size);
            using var encoded = new MemoryStream();
            bitmap.Save(encoded, System.Drawing.Imaging.ImageFormat.Jpeg);
            return encoded.Length <= MaxScreenshotBytes ? encoded.ToArray() : Array.Empty<byte>();
        }
        catch (Exception error) when (error is System.ComponentModel.Win32Exception or ExternalException
            or ArgumentException)
        {
            return Array.Empty<byte>();
        }
    }

    private async Task SendBrowserLink(SslStream tls, CancellationToken cancellation)
    {
        string address = "";
        var window = GetForegroundWindow();
        if (GetWindowProcessName(window) is { } name && BrowserProcesses.Contains(name))
        {
            try
            {
                var previous = await Dispatcher.InvokeAsync(() => System.Windows.Clipboard.GetDataObject());
                uint before = GetClipboardSequenceNumber();
                PressShortcut(0x11, 0, 0x4C);
                await Task.Delay(100, cancellation).ConfigureAwait(false);
                if (window == GetForegroundWindow())
                {
                    PressShortcut(0x11, 0, 0x43);
                    for (int attempt = 0; attempt < 10 && GetClipboardSequenceNumber() == before; attempt++)
                        await Task.Delay(30, cancellation).ConfigureAwait(false);
                    uint copied = GetClipboardSequenceNumber();
                    if (copied != before && window == GetForegroundWindow())
                    {
                        address = await Dispatcher.InvokeAsync(() =>
                        {
                            try { return System.Windows.Clipboard.GetText().Trim(); }
                            finally
                            {
                                if (GetClipboardSequenceNumber() == copied)
                                {
                                    if (previous is null) System.Windows.Clipboard.Clear();
                                    else System.Windows.Clipboard.SetDataObject(previous, true);
                                }
                            }
                        });
                    }
                    if (window == GetForegroundWindow()) PressShortcut(0, 0, 0x1B);
                }
            }
            catch (System.Runtime.InteropServices.ExternalException) { address = ""; }
        }

        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri)
            || uri.Scheme is not ("http" or "https") || uri.Host.Length == 0 || uri.UserInfo.Length != 0)
            address = "";

        byte[] payload = System.Text.Encoding.UTF8.GetBytes(address);
        if (payload.Length > 2048) payload = Array.Empty<byte>();
        await tls.WriteAsync(new byte[] { 40, (byte)(payload.Length >> 8), (byte)payload.Length }, cancellation).ConfigureAwait(false);
        await tls.WriteAsync(payload, cancellation).ConfigureAwait(false);
    }

    private void OpenWebShortcut(string address)
    {
        if (Uri.TryCreate(address, UriKind.Absolute, out var uri)
            && uri.Scheme is "https" or "http"
            && uri.Host.Length > 0 && uri.UserInfo.Length == 0)
        {
            OpenTarget(uri.AbsoluteUri);
        }
    }

    private void TypeText(string text, bool submit)
    {
        const uint Unicode = 4, KeyUp = 2;
        var inputs = new NativeInput[text.Length * 2 + (submit ? 2 : 0)];
        for (int index = 0; index < text.Length; index++)
        {
            inputs[index * 2] = UnicodeInput(text[index], Unicode);
            inputs[index * 2 + 1] = UnicodeInput(text[index], Unicode | KeyUp);
        }
        if (submit)
        {
            inputs[^2] = new NativeInput { Type = 1, Data = new InputData { Keyboard = new KeyboardInput { VirtualKey = 0x0D } } };
            inputs[^1] = new NativeInput { Type = 1, Data = new InputData { Keyboard = new KeyboardInput { VirtualKey = 0x0D, Flags = KeyUp } } };
        }

        if (SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<NativeInput>()) != inputs.Length)
            SetStatus("Metin odaktaki uygulamaya gönderilemedi.");
    }

    private static NativeInput UnicodeInput(char character, uint flags) => new()
    {
        Type = 1,
        Data = new InputData { Keyboard = new KeyboardInput { Scan = character, Flags = flags } }
    };

    [StructLayout(LayoutKind.Sequential)]
    private struct NativeInput
    {
        public uint Type;
        public InputData Data;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputData
    {
        [FieldOffset(0)] public KeyboardInput Keyboard;
        // Keep the union the same size as Windows INPUT on x86 and x64.
        [FieldOffset(0)] public MouseInput Mouse;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KeyboardInput
    {
        public ushort VirtualKey, Scan;
        public uint Flags, Time;
        public UIntPtr ExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MouseInput
    {
        public int X, Y;
        public uint Data, Flags, Time;
        public UIntPtr ExtraInfo;
    }

    [DllImport("user32.dll")]
    private static extern uint SendInput(uint count, [In] NativeInput[] inputs, int size);

    private async Task RunBrightnessQueue(ChannelReader<(int Delta, int? Level)> reader, CancellationToken cancellation)
    {
        try
        {
            await foreach (var request in reader.ReadAllAsync(cancellation))
                await AdjustBrightness(request.Delta, request.Level, cancellation);
        }
        catch (OperationCanceledException) when (cancellation.IsCancellationRequested) { }
    }

    private async Task AdjustBrightness(int delta, int? level, CancellationToken cancellation)
    {
        var start = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "WindowsPowerShell", "v1.0", "powershell.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true
        };
        foreach (var argument in new[] { "-NoProfile", "-NonInteractive", "-Command" })
            start.ArgumentList.Add(argument);

        string target = level?.ToString(System.Globalization.CultureInfo.InvariantCulture) ?? $"[int]$monitor.CurrentBrightness + ({delta})";
        start.ArgumentList.Add($$"""
            $ErrorActionPreference = 'Stop'
            $monitor = Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightness |
                Where-Object Active | Select-Object -First 1
            if ($null -eq $monitor) { exit 2 }
            $method = Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightnessMethods |
                Where-Object { $_.InstanceName -eq $monitor.InstanceName } | Select-Object -First 1
            if ($null -eq $method) { exit 2 }
            $target = [Math]::Max(0, [Math]::Min(100, {{target}}))
            $level = $monitor.Level | Sort-Object { [Math]::Abs([int]$_ - $target) } | Select-Object -First 1
            if ({{delta}} -ne 0 -and $level -eq $monitor.CurrentBrightness) {
                $level = $monitor.Level | Where-Object { ([int]$_ - [int]$monitor.CurrentBrightness) * ({{delta}}) -gt 0 } |
                    Sort-Object { [Math]::Abs([int]$_ - $target) } | Select-Object -First 1
            }
            if ($null -eq $level) { exit 0 }
            $result = Invoke-CimMethod -InputObject $method -MethodName WmiSetBrightness -Arguments @{
                Timeout = [uint32]0
                Brightness = [byte]$level
            }
            if ($result.ReturnValue -ne 0) { exit 1 }
            """);
        try
        {
            using var process = Process.Start(start);
            if (process is not null)
            {
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellation);
                timeout.CancelAfter(TimeSpan.FromSeconds(6));
                try { await process.WaitForExitAsync(timeout.Token); }
                catch (OperationCanceledException)
                {
                    try { process.Kill(); }
                    catch (InvalidOperationException) { }
                    catch (System.ComponentModel.Win32Exception) { }
                    cancellation.ThrowIfCancellationRequested();
                    SetStatus("Ekran parlaklığı işlemi zamanında tamamlanmadı.");
                    return;
                }
                if (process.ExitCode == 0) return;
            }
        }
        catch (System.ComponentModel.Win32Exception) { }
        SetStatus("Windows bu ekranın parlaklığını değiştiremedi.");
    }

    private async Task CloseAllAppsAndShutdown(CancellationToken cancellation)
    {
        SetStatus("Uygulamalar kapatılıyor ve bilgisayar kapanıyor…");
        int selfPid = Environment.ProcessId;
        await Task.Run(() =>
        {
            foreach (var proc in Process.GetProcesses())
            {
                try
                {
                    if (proc.Id == selfPid || proc.MainWindowHandle == IntPtr.Zero) continue;
                    if (proc.ProcessName.Equals("explorer", StringComparison.OrdinalIgnoreCase)) continue;
                    proc.CloseMainWindow();
                }
                catch (Exception) { }
                finally { proc.Dispose(); }
            }
        }, cancellation).ConfigureAwait(false);
        try { await Task.Delay(900, cancellation).ConfigureAwait(false); } catch (OperationCanceledException) { }
        await RequestShutdown(cancellation, restart: false, force: true).ConfigureAwait(false);
    }

    private async Task<bool> RequestShutdown(CancellationToken cancellation, bool restart = false, bool force = false)
    {
        var start = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "shutdown.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true
        };
        start.ArgumentList.Add(restart ? "/r" : "/s");
        if (force) start.ArgumentList.Add("/f");
        start.ArgumentList.Add("/t");
        start.ArgumentList.Add("0");
        try
        {
            using var process = Process.Start(start);
            if (process is not null)
            {
                await process.WaitForExitAsync(cancellation).ConfigureAwait(false);
                if (process.ExitCode == 0) return true;
            }
        }
        catch (System.ComponentModel.Win32Exception)
        {
            SetStatus("Windows kapatma komutunu başlatamadı.");
            return false;
        }
        SetStatus("Windows kapatma komutunu kabul etmedi.");
        return false;
    }

    private bool OpenTarget(string target)
    {
        try
        {
            using var browser = Process.Start(new ProcessStartInfo(target)
            {
                UseShellExecute = true
            });
            return true;
        }
        catch (System.ComponentModel.Win32Exception)
        {
            SetStatus("Kısayol Windows’ta açılamadı.");
            return false;
        }
    }

    private static void MaximizeForegroundWindow()
    {
        var window = GetForegroundWindow();
        if (window == IntPtr.Zero || window == GetShellWindow() || IsZoomed(window)) return;
        bool canMaximize = (GetWindowLong(window, -16) & 0x00010000) != 0;
        if (canMaximize && window == GetForegroundWindow()) ShowWindowAsync(window, 3);
    }

    [DllImport("user32.dll")]
    private static extern bool IsZoomed(IntPtr window);

    [DllImport("user32.dll", EntryPoint = "GetWindowLongW")]
    private static extern int GetWindowLong(IntPtr window, int index);

    [DllImport("user32.dll")]
    private static extern bool ShowWindowAsync(IntPtr window, int command);

    private void CloseForegroundTabOrWindow()
    {
        var window = GetForegroundWindow();
        if (window == IntPtr.Zero || window == GetShellWindow()) return;
        var root = GetAncestor(window, 2); // GA_ROOT
        if (root != IntPtr.Zero) window = root;
        if (window == GetShellWindow()) return;

        // Never close Uzam Host itself or Windows shell/taskbar windows.
        GetWindowThreadProcessId(window, out uint pid);
        if (pid == Environment.ProcessId) return;
        var cls = new StringBuilder(64);
        GetClassName(window, cls, cls.Capacity);
        if (cls.ToString() is "Shell_TrayWnd" or "Progman" or "WorkerW") return;

        var processName = GetWindowProcessName(window);
        var currentFg = GetForegroundWindow();
        var currentRoot = currentFg == IntPtr.Zero ? IntPtr.Zero : GetAncestor(currentFg, 2);
        if (window != currentFg && window != currentRoot) return;
        if (processName is not null && BrowserProcesses.Contains(processName))
        {
            PressShortcut(0x11, 0, 0x57);
        }
        else if (!PostMessage(window, 0x0010, IntPtr.Zero, IntPtr.Zero))
        {
            SetStatus("Öndeki pencereye kapatma isteği gönderilemedi.");
        }
    }

    private static bool IsRunningElevated()
    {
        try
        {
            using var identity = WindowsIdentity.GetCurrent();
            return new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator);
        }
        catch (Exception) { return false; }
    }

    private static string? GetWindowProcessName(IntPtr window)
    {
        GetWindowThreadProcessId(window, out uint processId);
        if (processId == 0) return null;
        IntPtr handle = OpenProcess(0x1000, false, processId); // PROCESS_QUERY_LIMITED_INFORMATION
        if (handle != IntPtr.Zero)
        {
            try
            {
                var path = new StringBuilder(512);
                int length = path.Capacity;
                if (QueryFullProcessImageName(handle, 0, path, ref length) && length > 0)
                    return Path.GetFileNameWithoutExtension(path.ToString(0, length));
            }
            finally { CloseHandle(handle); }
        }
        try
        {
            using var process = Process.GetProcessById((int)processId);
            return process.ProcessName;
        }
        catch (ArgumentException) { return null; }
        catch (InvalidOperationException) { return null; }
        catch (System.ComponentModel.Win32Exception) { return null; }
    }

    [DllImport("user32.dll")]
    private static extern IntPtr GetAncestor(IntPtr window, uint flags);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern IntPtr OpenProcess(uint desiredAccess, [MarshalAs(UnmanagedType.Bool)] bool inheritHandle, uint processId);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool QueryFullProcessImageName(IntPtr process, uint flags, StringBuilder exeName, ref int size);

    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CloseHandle(IntPtr handle);

    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    private static extern IntPtr GetShellWindow();

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);

    [DllImport("user32.dll", EntryPoint = "PostMessageW")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool PostMessage(IntPtr window, uint message, IntPtr wParam, IntPtr lParam);

    private static bool IsWindowSwitcherActive()
    {
        var className = new System.Text.StringBuilder(128);
        GetClassName(GetForegroundWindow(), className, className.Capacity);
        return className.ToString() is "MultitaskingViewFrame" or "TaskSwitcherWnd" or "XamlExplorerHostIslandWindow";
    }

    [System.Runtime.InteropServices.DllImport("user32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
    private static extern int GetClassName(IntPtr window, System.Text.StringBuilder className, int capacity);

    private static void HandleBackForward(bool forward, bool youtubeSeek)
    {
        byte arrowKey = forward ? (byte)0x27 : (byte)0x25;
        if (youtubeSeek && IsYouTubeForeground())
        {
            PressShortcut(0, 0, arrowKey);
        }
        else
        {
            PressShortcut(0x12, 0, arrowKey);
        }
    }

    private static bool IsYouTubeForeground()
    {
        var window = GetForegroundWindow();
        if (window == IntPtr.Zero) return false;
        var processName = GetWindowProcessName(window);
        if (processName is null || !BrowserProcesses.Contains(processName)) return false;
        var titleBuf = new StringBuilder(512);
        int len = GetWindowText(window, titleBuf, titleBuf.Capacity);
        if (len <= 0) return false;
        string title = titleBuf.ToString(0, len);
        return title.Equals("YouTube", StringComparison.OrdinalIgnoreCase)
            || title.StartsWith("YouTube -", StringComparison.OrdinalIgnoreCase)
            || title.StartsWith("YouTube —", StringComparison.OrdinalIgnoreCase)
            || title.Contains(" - YouTube", StringComparison.OrdinalIgnoreCase)
            || title.Contains(" — YouTube", StringComparison.OrdinalIgnoreCase)
            || title.Contains(") YouTube", StringComparison.OrdinalIgnoreCase);
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetWindowText(IntPtr window, StringBuilder title, int maxCount);

    private static void PressControlTab(byte modifier) => PressShortcut(0x11, modifier, 0x09);

    private static void PressShortcut(byte primaryModifier, byte modifier, byte key)
    {
        int count = 2 + (primaryModifier != 0 ? 2 : 0) + (modifier != 0 ? 2 : 0);
        var inputs = new NativeInput[count];
        int i = 0;
        if (primaryModifier != 0) inputs[i++] = KeyInput(primaryModifier, keyUp: false);
        if (modifier != 0) inputs[i++] = KeyInput(modifier, keyUp: false);
        inputs[i++] = KeyInput(key, keyUp: false);
        inputs[i++] = KeyInput(key, keyUp: true);
        if (modifier != 0) inputs[i++] = KeyInput(modifier, keyUp: true);
        if (primaryModifier != 0) inputs[i++] = KeyInput(primaryModifier, keyUp: true);
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<NativeInput>());
    }

    private static NativeInput KeyInput(byte virtualKey, bool keyUp)
    {
        const uint ExtendedKey = 0x0001, KeyUp = 0x0002;
        uint flags = (IsExtendedKey(virtualKey) ? ExtendedKey : 0u) | (keyUp ? KeyUp : 0u);
        return new NativeInput
        {
            Type = 1, // INPUT_KEYBOARD
            Data = new InputData
            {
                Keyboard = new KeyboardInput
                {
                    VirtualKey = virtualKey,
                    Scan = (ushort)MapVirtualKey(virtualKey, 0),
                    Flags = flags
                }
            }
        };
    }

    private static bool IsExtendedKey(byte vk) =>
        vk is (>= 0x21 and <= 0x28) or 0x2D or 0x2E or 0x5B or 0x5C or 0xA3 or 0xA5 or (>= 0xAD and <= 0xB3);

    [DllImport("user32.dll")]
    private static extern uint MapVirtualKey(uint code, uint mapType);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool LockWorkStation();

    [DllImport("user32.dll")]
    private static extern void keybd_event(byte key, byte scan, uint flags, UIntPtr extraInfo);

    [DllImport("user32.dll")]
    private static extern void mouse_event(uint flags, int dx, int dy, uint data, UIntPtr extraInfo);
}

