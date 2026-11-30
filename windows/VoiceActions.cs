using System.Diagnostics;
using System.IO;
using System.Net.Security;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading.Channels;
using System.Windows;
using System.Windows.Media.Imaging;
using Microsoft.Win32;

namespace Nexora.Host;

internal sealed partial class HostWindow
{
    private const byte VoiceRequest = 46;
    private const byte VoiceCancel = 47;
    private static readonly TimeSpan VoiceHostTimeout = TimeSpan.FromSeconds(12);
    private static readonly VoiceModel Voice = new();

    private sealed record AppSpec(
        string DisplayName,
        string[] ExeNames,
        string[] KnownPaths,
        string[] StartMenuKeywords,
        string? UriScheme = null,
        string? UriLaunch = null,
        string? WebFallbackUrl = null);

    private static readonly Dictionary<string, AppSpec> AppSpecs = new(StringComparer.OrdinalIgnoreCase)
    {
        // Web-capable everyday apps (native desktop first, browser fallback if not installed!)
        ["whatsapp"] = new("WhatsApp",
            new[] { "WhatsApp.exe" },
            new[] { @"%LOCALAPPDATA%\WhatsApp\WhatsApp.exe" },
            new[] { "WhatsApp" },
            UriScheme: "whatsapp", UriLaunch: "whatsapp:",
            WebFallbackUrl: "https://web.whatsapp.com/"),
        ["spotify"] = new("Spotify",
            new[] { "Spotify.exe" },
            new[] { @"%APPDATA%\Spotify\Spotify.exe" },
            new[] { "Spotify" },
            UriScheme: "spotify", UriLaunch: "spotify:",
            WebFallbackUrl: "https://open.spotify.com/"),
        ["discord"] = new("Discord",
            new[] { "Discord.exe" },
            new[] { @"%LOCALAPPDATA%\Discord\Update.exe" },
            new[] { "Discord" },
            UriScheme: "discord", UriLaunch: "discord:",
            WebFallbackUrl: "https://discord.com/app"),
        ["telegram"] = new("Telegram",
            new[] { "Telegram.exe" },
            new[] { @"%APPDATA%\Telegram Desktop\Telegram.exe" },
            new[] { "Telegram" },
            UriScheme: "tg", UriLaunch: "tg:",
            WebFallbackUrl: "https://web.telegram.org/"),
        ["netflix"] = new("Netflix",
            Array.Empty<string>(), Array.Empty<string>(), new[] { "Netflix" },
            UriScheme: "netflix", UriLaunch: "netflix:",
            WebFallbackUrl: "https://www.netflix.com/"),
        ["youtube"] = new("YouTube",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            WebFallbackUrl: "https://www.youtube.com/"),
        ["instagram"] = new("Instagram",
            Array.Empty<string>(), Array.Empty<string>(), new[] { "Instagram" },
            WebFallbackUrl: "https://www.instagram.com/"),
        ["gmail"] = new("Gmail",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            WebFallbackUrl: "https://mail.google.com/"),
        ["chatgpt"] = new("ChatGPT",
            new[] { "ChatGPT.exe" }, Array.Empty<string>(), new[] { "ChatGPT" },
            WebFallbackUrl: "https://chatgpt.com/"),
        ["notion"] = new("Notion",
            new[] { "Notion.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\Notion\Notion.exe" },
            new[] { "Notion" },
            UriScheme: "notion", UriLaunch: "notion:",
            WebFallbackUrl: "https://www.notion.so/"),
        ["github"] = new("GitHub",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            WebFallbackUrl: "https://github.com/"),
        ["twitch"] = new("Twitch",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            WebFallbackUrl: "https://www.twitch.tv/"),
        ["twitter"] = new("X (Twitter)",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            WebFallbackUrl: "https://x.com/"),
        ["linkedin"] = new("LinkedIn",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            WebFallbackUrl: "https://www.linkedin.com/"),
        ["canva"] = new("Canva",
            new[] { "Canva.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\Canva\Canva.exe" },
            new[] { "Canva" },
            WebFallbackUrl: "https://www.canva.com/"),
        ["figma"] = new("Figma",
            new[] { "Figma.exe" },
            new[] { @"%LOCALAPPDATA%\Figma\Figma.exe" },
            new[] { "Figma" },
            UriScheme: "figma", UriLaunch: "figma:",
            WebFallbackUrl: "https://www.figma.com/"),
        ["chrome"] = new("Google Chrome",
            new[] { "chrome.exe" },
            new[] { @"%ProgramFiles%\Google\Chrome\Application\chrome.exe", @"%ProgramFiles(x86)%\Google\Chrome\Application\chrome.exe", @"%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe" },
            new[] { "Google Chrome" }),
        ["edge"] = new("Microsoft Edge",
            new[] { "msedge.exe" },
            new[] { @"%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe", @"%ProgramFiles%\Microsoft\Edge\Application\msedge.exe" },
            new[] { "Microsoft Edge" },
            UriScheme: "microsoft-edge", UriLaunch: "microsoft-edge:"),

        // Developer tools (desktop-only -> clear "Uygulama cihazınızda bulunamadı" if missing!)
        ["vscode"] = new("Visual Studio Code",
            new[] { "Code.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\Microsoft VS Code\Code.exe", @"%ProgramFiles%\Microsoft VS Code\Code.exe" },
            new[] { "Visual Studio Code" },
            UriScheme: "vscode", UriLaunch: "vscode:"),
        ["visual_studio"] = new("Visual Studio",
            new[] { "devenv.exe" },
            new[]
            {
                @"%ProgramFiles%\Microsoft Visual Studio\2022\Community\Common7\IDE\devenv.exe",
                @"%ProgramFiles%\Microsoft Visual Studio\2022\Professional\Common7\IDE\devenv.exe",
                @"%ProgramFiles%\Microsoft Visual Studio\2022\Enterprise\Common7\IDE\devenv.exe",
                @"%ProgramFiles%\Microsoft Visual Studio\18\Community\Common7\IDE\devenv.exe",
                @"%ProgramFiles(x86)%\Microsoft Visual Studio\2019\Community\Common7\IDE\devenv.exe"
            },
            new[] { "Visual Studio 2022", "Visual Studio 2026", "Visual Studio 2019" }),
        ["android_studio"] = new("Android Studio",
            new[] { "studio64.exe" },
            new[] { @"%ProgramFiles%\Android\Android Studio\bin\studio64.exe", @"%LOCALAPPDATA%\Programs\Android Studio\bin\studio64.exe" },
            new[] { "Android Studio" }),
        ["intellij"] = new("IntelliJ IDEA",
            new[] { "idea64.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\IntelliJ IDEA Community Edition\bin\idea64.exe", @"%LOCALAPPDATA%\Programs\IntelliJ IDEA Ultimate\bin\idea64.exe" },
            new[] { "IntelliJ IDEA" }),
        ["pycharm"] = new("PyCharm",
            new[] { "pycharm64.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\PyCharm Community Edition\bin\pycharm64.exe", @"%LOCALAPPDATA%\Programs\PyCharm Professional\bin\pycharm64.exe" },
            new[] { "PyCharm" }),
        ["webstorm"] = new("WebStorm",
            new[] { "webstorm64.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\WebStorm\bin\webstorm64.exe" },
            new[] { "WebStorm" }),
        ["cursor"] = new("Cursor",
            new[] { "Cursor.exe" },
            new[] { @"%LOCALAPPDATA%\Programs\cursor\Cursor.exe" },
            new[] { "Cursor" }),
        ["docker"] = new("Docker Desktop",
            new[] { "Docker Desktop.exe" },
            new[] { @"%ProgramFiles%\Docker\Docker\Docker Desktop.exe" },
            new[] { "Docker Desktop" }),
        ["postman"] = new("Postman",
            new[] { "Postman.exe" },
            new[] { @"%LOCALAPPDATA%\Postman\Postman.exe" },
            new[] { "Postman" }),
        ["git_bash"] = new("Git Bash",
            new[] { "git-bash.exe" },
            new[] { @"%ProgramFiles%\Git\git-bash.exe", @"%ProgramFiles(x86)%\Git\git-bash.exe" },
            new[] { "Git Bash" }),
        ["terminal"] = new("Windows Terminal",
            new[] { "wt.exe", "powershell.exe" },
            new[] { @"%LOCALAPPDATA%\Microsoft\WindowsApps\wt.exe", @"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" },
            new[] { "Windows Terminal", "Terminal" }),
        ["powershell"] = new("PowerShell",
            new[] { "pwsh.exe", "powershell.exe" },
            new[] { @"%ProgramFiles%\PowerShell\7\pwsh.exe", @"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" },
            new[] { "PowerShell" }),
        ["cmd"] = new("Komut İstemi (CMD)",
            new[] { "cmd.exe" },
            new[] { @"%SystemRoot%\System32\cmd.exe" },
            new[] { "Command Prompt", "Komut İstemi" }),
        ["dbeaver"] = new("DBeaver",
            new[] { "dbeaver.exe" },
            new[] { @"%LOCALAPPDATA%\DBeaver\dbeaver.exe", @"%ProgramFiles%\DBeaver\dbeaver.exe" },
            new[] { "DBeaver" }),
        ["pgadmin"] = new("pgAdmin",
            new[] { "pgAdmin4.exe" },
            new[] { @"%ProgramFiles%\pgAdmin 4\runtime\pgAdmin4.exe", @"%LOCALAPPDATA%\Programs\pgAdmin 4\runtime\pgAdmin4.exe" },
            new[] { "pgAdmin" }),
        ["ssms"] = new("SQL Server Management Studio",
            new[] { "Ssms.exe" },
            new[]
            {
                @"%ProgramFiles(x86)%\Microsoft SQL Server Management Studio 20\Common7\IDE\Ssms.exe",
                @"%ProgramFiles(x86)%\Microsoft SQL Server Management Studio 19\Common7\IDE\Ssms.exe",
                @"%ProgramFiles%\Microsoft SQL Server Management Studio 21\Release\Common7\IDE\Ssms.exe"
            },
            new[] { "SQL Server Management Studio" }),
        ["unity"] = new("Unity Hub",
            new[] { "Unity Hub.exe" },
            new[] { @"%ProgramFiles%\Unity Hub\Unity Hub.exe" },
            new[] { "Unity Hub" }),
        ["blender"] = new("Blender",
            new[] { "blender.exe" },
            new[] { @"%ProgramFiles%\Blender Foundation\Blender 4.2\blender.exe", @"%ProgramFiles%\Blender Foundation\Blender 4.3\blender.exe" },
            new[] { "Blender" }),
        ["obsidian"] = new("Obsidian",
            new[] { "Obsidian.exe" },
            new[] { @"%LOCALAPPDATA%\Obsidian\Obsidian.exe", @"%LOCALAPPDATA%\Programs\obsidian\Obsidian.exe" },
            new[] { "Obsidian" }),
        ["github_desktop"] = new("GitHub Desktop",
            new[] { "GitHubDesktop.exe" },
            new[] { @"%LOCALAPPDATA%\GitHubDesktop\GitHubDesktop.exe" },
            new[] { "GitHub Desktop" }),
        ["sublime"] = new("Sublime Text",
            new[] { "sublime_text.exe" },
            new[] { @"%ProgramFiles%\Sublime Text\sublime_text.exe", @"%ProgramFiles%\Sublime Text 3\sublime_text.exe" },
            new[] { "Sublime Text" }),
        ["notepad_plus"] = new("Notepad++",
            new[] { "notepad++.exe" },
            new[] { @"%ProgramFiles%\Notepad++\notepad++.exe", @"%ProgramFiles(x86)%\Notepad++\notepad++.exe" },
            new[] { "Notepad++" }),
        ["mysql_workbench"] = new("MySQL Workbench",
            new[] { "MySQLWorkbench.exe" },
            new[] { @"%ProgramFiles%\MySQL\MySQL Workbench 8.0 CE\MySQLWorkbench.exe", @"%ProgramFiles%\MySQL\MySQL Workbench 8.0\MySQLWorkbench.exe" },
            new[] { "MySQL Workbench" }),
        ["wsl"] = new("WSL",
            new[] { "wsl.exe" },
            new[] { @"%SystemRoot%\System32\wsl.exe" },
            new[] { "Ubuntu", "WSL" }),

        // Everyday Windows, Office & Gaming apps
        ["notepad"] = new("Not Defteri",
            new[] { "notepad.exe" },
            new[] { @"%SystemRoot%\System32\notepad.exe" },
            new[] { "Notepad", "Not Defteri" }),
        ["calculator"] = new("Hesap Makinesi",
            new[] { "calc.exe" },
            new[] { @"%SystemRoot%\System32\calc.exe" },
            new[] { "Calculator", "Hesap Makinesi" },
            UriScheme: "calculator", UriLaunch: "calculator:"),
        ["task_manager"] = new("Görev Yöneticisi",
            new[] { "taskmgr.exe" },
            new[] { @"%SystemRoot%\System32\taskmgr.exe" },
            new[] { "Task Manager", "Görev Yöneticisi" }),
        ["paint"] = new("Paint",
            new[] { "mspaint.exe" },
            new[] { @"%SystemRoot%\System32\mspaint.exe" },
            new[] { "Paint" }),
        ["settings"] = new("Windows Ayarları",
            Array.Empty<string>(), Array.Empty<string>(), Array.Empty<string>(),
            UriScheme: "ms-settings", UriLaunch: "ms-settings:"),
        ["explorer"] = new("Dosya Gezgini",
            new[] { "explorer.exe" },
            new[] { @"%SystemRoot%\explorer.exe" },
            Array.Empty<string>()),
        ["word"] = new("Microsoft Word",
            new[] { "WINWORD.EXE" },
            new[] { @"%ProgramFiles%\Microsoft Office\root\Office16\WINWORD.EXE", @"%ProgramFiles(x86)%\Microsoft Office\root\Office16\WINWORD.EXE" },
            new[] { "Word" }),
        ["excel"] = new("Microsoft Excel",
            new[] { "EXCEL.EXE" },
            new[] { @"%ProgramFiles%\Microsoft Office\root\Office16\EXCEL.EXE", @"%ProgramFiles(x86)%\Microsoft Office\root\Office16\EXCEL.EXE" },
            new[] { "Excel" }),
        ["powerpoint"] = new("Microsoft PowerPoint",
            new[] { "POWERPNT.EXE" },
            new[] { @"%ProgramFiles%\Microsoft Office\root\Office16\POWERPNT.EXE", @"%ProgramFiles(x86)%\Microsoft Office\root\Office16\POWERPNT.EXE" },
            new[] { "PowerPoint" }),
        ["vlc"] = new("VLC Media Player",
            new[] { "vlc.exe" },
            new[] { @"%ProgramFiles%\VideoLAN\VLC\vlc.exe", @"%ProgramFiles(x86)%\VideoLAN\VLC\vlc.exe" },
            new[] { "VLC" }),
        ["steam"] = new("Steam",
            new[] { "steam.exe" },
            new[] { @"%ProgramFiles(x86)%\Steam\steam.exe", @"%ProgramFiles%\Steam\steam.exe" },
            new[] { "Steam" },
            UriScheme: "steam", UriLaunch: "steam://open/main"),
        ["obs"] = new("OBS Studio",
            new[] { "obs64.exe" },
            new[] { @"%ProgramFiles%\obs-studio\bin\64bit\obs64.exe" },
            new[] { "OBS Studio" }),
    };

    private static readonly Dictionary<string, string> AppAliases = new(StringComparer.OrdinalIgnoreCase)
    {
        ["google chrome"] = "chrome",
        ["microsoft edge"] = "edge",
        ["not defteri"] = "notepad",
        ["dosya gezgini"] = "explorer",
        ["hesap makinesi"] = "calculator",
        ["vs code"] = "vscode",
        ["visual studio code"] = "vscode",
        ["task manager"] = "task_manager",
        ["görev yöneticisi"] = "task_manager",
        ["visual studio"] = "visual_studio",
        ["android studio"] = "android_studio",
        ["intellij idea"] = "intellij",
        ["docker desktop"] = "docker",
        ["git bash"] = "git_bash",
        ["github desktop"] = "github_desktop",
        ["sublime text"] = "sublime",
        ["notepad++"] = "notepad_plus",
        ["mysql workbench"] = "mysql_workbench",
        ["ayarlar"] = "settings",
        ["obs studio"] = "obs",
        ["unity hub"] = "unity",
        ["x"] = "twitter",
    };

    private async Task HandleVoice(string transcript, SslStream tls, SemaphoreSlim writeLock,
        ChannelWriter<(int Delta, int? Level)> brightnessWriter,
        CancellationToken voiceCancel, CancellationToken connection)
    {
        string result;
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(connection, voiceCancel);
        timeout.CancelAfter(VoiceHostTimeout);
        try
        {
            var command = await Voice.Interpret(transcript, timeout.Token);
            timeout.Token.ThrowIfCancellationRequested();
            result = await ExecuteVoice(command, brightnessWriter, timeout.Token);
            status.Text = $"Sesli ({Voice.BackendSummary}, {Voice.LastElapsedMs} ms): \"{transcript}\" → {command.Action}";
        }
        catch (OperationCanceledException) when (connection.IsCancellationRequested || voiceCancel.IsCancellationRequested)
        {
            // Explicitly cancelled by phone Stop button or disconnect: do NOT execute or send stale reply.
            return;
        }
        catch (OperationCanceledException)
        {
            result = "Sesli komut zamanında tamamlanamadı.";
        }
        catch (FileNotFoundException)
        {
            result = "GGUF bulunamadı. Host’taki voice-settings.json dosyasını kontrol edin.";
        }
        catch (Exception error)
        {
            Trace.TraceError("Uzam voice command: {0}", error.GetType().Name);
            result = "Sesli komut çalıştırılamadı. Windows Host ayarlarını ve model dosyasını kontrol edin.";
        }

        byte[] payload = Encoding.UTF8.GetBytes(result);
        var header = new byte[] { VoiceRequest, (byte)(payload.Length >> 8), (byte)payload.Length };
        try
        {
            await writeLock.WaitAsync(connection);
            try
            {
                await tls.WriteAsync(header, connection);
                await tls.WriteAsync(payload, connection);
            }
            finally { writeLock.Release(); }
        }
        catch (Exception error) when (error is IOException or OperationCanceledException
            or ObjectDisposedException or SocketException)
        {
            Trace.TraceInformation("Sesli komut yanıtı gönderilemedi.");
        }
    }

    private async Task<string> ExecuteVoice(VoiceCommand command,
        ChannelWriter<(int Delta, int? Level)> brightnessWriter, CancellationToken cancellation)
    {
        cancellation.ThrowIfCancellationRequested();
        const string done = "Sesli komut Windows’a uygulandı.";
        switch (command.Action)
        {
            case "lock_pc":
                return LockWorkStation() ? done : "Windows oturumu kilitlenemedi.";
            case "sleep_pc":
            case "shutdown_pc":
            case "restart_pc":
                string prompt = command.Action switch
                {
                    "sleep_pc" => "Bilgisayar uykuya alınsın mı?",
                    "restart_pc" => "Bilgisayar yeniden başlatılsın mı?",
                    _ => "Bilgisayar kapatılsın mı?"
                };
                if (MessageBox.Show(this, prompt, "Uzam · Sesli komut",
                        MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes)
                    return "Güç işlemi iptal edildi.";
                cancellation.ThrowIfCancellationRequested();
                bool applied = command.Action == "sleep_pc"
                    ? System.Windows.Forms.Application.SetSuspendState(System.Windows.Forms.PowerState.Suspend, false, false)
                    : await RequestShutdown(cancellation, restart: command.Action == "restart_pc");
                return applied ? done : "Windows güç işlemini kabul etmedi.";
            case "schedule_shutdown":
                return await ScheduleShutdown(command.Volume, cancellation);
            case "cancel_shutdown":
                return await CancelScheduledShutdown(cancellation);
            case "set_volume":
                SystemVolume.Set(command.Volume);
                return $"Windows sesi %{command.Volume} olarak ayarlandı.";
            case "volume_up": PressShortcut(0, 0, 0xAF); break;
            case "volume_down": PressShortcut(0, 0, 0xAE); break;
            case "mute_toggle": PressShortcut(0, 0, 0xAD); break;
            case "brightness_up":
                brightnessWriter.TryWrite((15, null));
                return "Ekran parlaklığı artırıldı.";
            case "brightness_down":
                brightnessWriter.TryWrite((-15, null));
                return "Ekran parlaklığı azaltıldı.";
            case "set_brightness":
                brightnessWriter.TryWrite((0, command.Volume));
                return $"Ekran parlaklığı %{command.Volume} olarak ayarlandı.";
            case "media_play_pause": PressShortcut(0, 0, 0xB3); break;
            case "media_next": PressShortcut(0, 0, 0xB0); break;
            case "media_prev": PressShortcut(0, 0, 0xB1); break;
            case "close_window":
                var foreground = GetForegroundWindow();
                if (foreground == IntPtr.Zero || foreground == GetShellWindow())
                    return "Kapatılacak bir pencere bulunamadı.";
                PressShortcut(0x12, 0, 0x73);
                break;
            case "switch_window":
                PressShortcut(0x12, 0, 0x09);
                break;
            case "minimize_window":
                var fgMin = GetForegroundWindow();
                if (fgMin == IntPtr.Zero || fgMin == GetShellWindow())
                    return "Küçültülecek bir pencere bulunamadı.";
                ShowWindowAsync(fgMin, 6);
                break;
            case "show_desktop":
                PressShortcut(0x5B, 0, 0x44);
                break;
            case "fullscreen_toggle":
                PressShortcut(0, 0, 0x7A); // F11
                break;
            case "browser_new_tab":
                PressShortcut(0x11, 0, 0x54);
                break;
            case "browser_close_tab":
                PressShortcut(0x11, 0, 0x57);
                break;
            case "browser_back":
                PressShortcut(0x12, 0, 0x25);
                break;
            case "browser_forward":
                PressShortcut(0x12, 0, 0x27);
                break;
            case "scroll_down":
                mouse_event(0x0800, 0, 0, unchecked((uint)(-5 * 120)), UIntPtr.Zero);
                break;
            case "scroll_up":
                mouse_event(0x0800, 0, 0, unchecked((uint)(5 * 120)), UIntPtr.Zero);
                break;
            case "clipboard_action":
                switch (command.Text)
                {
                    case "copy": PressShortcut(0x11, 0, 0x43); break;
                    case "paste": PressShortcut(0x11, 0, 0x56); break;
                    case "undo": PressShortcut(0x11, 0, 0x5A); break;
                    case "select_all": PressShortcut(0x11, 0, 0x41); break;
                    case "refresh": PressShortcut(0, 0, 0x74); break;
                    default: return "Komut anlaşılamadı.";
                }
                break;
            case "open_folder":
                return OpenKnownFolder(command.Text);
            case "open_app":
                return OpenSmartApp(command.Text);
            case "youtube_search":
                return OpenTarget("https://www.youtube.com/results?search_query=" + Uri.EscapeDataString(command.Text))
                    ? $"YouTube'da arandı: {command.Text}" : "Tarayıcı açılamadı.";
            case "web_search":
                return OpenTarget("https://www.google.com/search?q=" + Uri.EscapeDataString(command.Text))
                    ? done : "Tarayıcı açılamadı.";
            case "type_text":
                TypeText(command.Text, submit: false);
                break;
            case "screenshot":
                byte[] jpeg = await Task.Run(CapturePrimaryScreen, cancellation);
                if (jpeg.Length == 0) return "Windows ekran görüntüsü alamadı.";
                using (var stream = new MemoryStream(jpeg))
                {
                    var image = BitmapFrame.Create(stream, BitmapCreateOptions.None, BitmapCacheOption.OnLoad);
                    System.Windows.Clipboard.SetImage(image);
                }
                return "Ekran görüntüsü Windows panosuna kopyalandı.";
            default:
                return "Komut anlaşılamadı.";
        }
        return done;
    }

    internal string OpenKnownFolder(string folderRaw)
    {
        string key = (folderRaw ?? "").Trim().ToLowerInvariant();
        string? path = key switch
        {
            "downloads" or "indirilenler" => GetDownloadsFolder(),
            "pictures" or "resimler" or "fotoğraflar" => Environment.GetFolderPath(Environment.SpecialFolder.MyPictures),
            "documents" or "belgeler" => Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            "desktop" or "masaüstü" => Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
            "videos" or "videolar" => Environment.GetFolderPath(Environment.SpecialFolder.MyVideos),
            "music" or "müzikler" => Environment.GetFolderPath(Environment.SpecialFolder.MyMusic),
            "c_drive" or "c" => @"C:\",
            "d_drive" or "d" => @"D:\",
            "home" or "kullanıcı" => Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
            _ => null
        };
        if (string.IsNullOrWhiteSpace(path))
            return "Klasör bulunamadı.";
        if (!Directory.Exists(path))
            return $"Klasör cihazınızda bulunamadı: {path}";
        try
        {
            using var _ = Process.Start(new ProcessStartInfo("explorer.exe", $"\"{path}\"") { UseShellExecute = true });
            string label = Path.GetFileName(path.TrimEnd('\\'));
            return $"Klasör açıldı: {(label.Length > 0 ? label : path)}";
        }
        catch (Exception)
        {
            return "Klasör açılamadı.";
        }
    }

    private static string GetDownloadsFolder()
    {
        var downloadsGuid = new Guid("374DE290-123F-4565-9164-39C4925E467B");
        if (SHGetKnownFolderPath(ref downloadsGuid, 0, IntPtr.Zero, out IntPtr pPath) == 0 && pPath != IntPtr.Zero)
        {
            try
            {
                string? result = Marshal.PtrToStringUni(pPath);
                if (!string.IsNullOrWhiteSpace(result)) return result;
            }
            finally { Marshal.FreeCoTaskMem(pPath); }
        }
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    }

    [DllImport("shell32.dll")]
    private static extern int SHGetKnownFolderPath(ref Guid rfid, uint dwFlags, IntPtr hToken, out IntPtr ppszPath);

    internal string OpenSmartApp(string appRaw)
    {
        string key = (appRaw ?? "").Trim().ToLowerInvariant();
        if (key.Length == 0) return "Uygulama cihazınızda bulunamadı.";

        // Graceful fallback if an older v2 model emits a folder name as open_app
        if (key is "downloads" or "indirilenler" or "pictures" or "resimler" or "documents" or "belgeler" or "videos" or "videolar" or "music" or "müzikler")
            return OpenKnownFolder(key);

        if (AppAliases.TryGetValue(key, out string? canonical))
            key = canonical;

        if (!AppSpecs.TryGetValue(key, out AppSpec? spec))
        {
            string display = (appRaw ?? "").Trim();
            // Unknown app name: try Start Menu search before reporting not found
            string? dynamicShortcut = FindStartMenuShortcut(new[] { display });
            if (dynamicShortcut is not null && OpenTarget(dynamicShortcut))
                return $"{display} açıldı.";
            return $"Uygulama cihazınızda bulunamadı: {display}.";
        }

        if (key == "explorer")
            return OpenTarget("shell:MyComputerFolder") ? "Dosya Gezgini açıldı." : "Dosya Gezgini açılamadı.";

        // 1. Try installed desktop app (known paths, App Paths registry, PATH, Start Menu shortcuts, registered URI scheme)
        string? desktopTarget = ResolveInstalledDesktopApp(spec);
        if (desktopTarget is not null && OpenTarget(desktopTarget))
            return $"{spec.DisplayName} açıldı.";

        // 2. If web-capable (WhatsApp, Spotify, Discord, Netflix, etc.), fall back to browser!
        if (!string.IsNullOrWhiteSpace(spec.WebFallbackUrl))
        {
            return OpenTarget(spec.WebFallbackUrl)
                ? $"{spec.DisplayName} cihazda yüklü değil, tarayıcıda açıldı."
                : $"{spec.DisplayName} tarayıcıda açılamadı.";
        }

        // 3. Desktop-only / developer tool not installed -> clear user warning!
        return $"Uygulama cihazınızda bulunamadı: {spec.DisplayName}.";
    }

    private static string? ResolveInstalledDesktopApp(AppSpec spec)
    {
        // a) Check explicit known install paths
        foreach (string template in spec.KnownPaths)
        {
            string expanded = Environment.ExpandEnvironmentVariables(template);
            if (File.Exists(expanded)) return expanded;
        }

        // b) Check Windows App Paths registry & PATH environment
        foreach (string exe in spec.ExeNames)
        {
            string? regPath = LookupAppPathsRegistry(exe);
            if (regPath is not null) return regPath;

            string? pathExe = FindOnPath(exe);
            if (pathExe is not null) return pathExe;
        }

        // c) Check Start Menu shortcuts (.lnk)
        if (spec.StartMenuKeywords.Length > 0)
        {
            string? lnk = FindStartMenuShortcut(spec.StartMenuKeywords);
            if (lnk is not null) return lnk;
        }

        // d) Check registered URI protocol in Registry (ensures we NEVER trigger Windows Store dialog if uninstalled!)
        if (!string.IsNullOrWhiteSpace(spec.UriScheme) && IsUriSchemeRegistered(spec.UriScheme))
            return spec.UriLaunch ?? $"{spec.UriScheme}:";

        return null;
    }

    private static string? LookupAppPathsRegistry(string exeName)
    {
        string subKey = $@"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\{exeName}";
        foreach (var root in new[] { Registry.CurrentUser, Registry.LocalMachine })
        {
            try
            {
                using var key = root.OpenSubKey(subKey);
                if (key?.GetValue(null) is string val)
                {
                    string clean = Environment.ExpandEnvironmentVariables(val.Trim().Trim('"'));
                    if (File.Exists(clean)) return clean;
                }
            }
            catch (Exception) { }
        }
        return null;
    }

    private static string? FindOnPath(string exeName)
    {
        string? pathEnv = Environment.GetEnvironmentVariable("PATH");
        if (string.IsNullOrWhiteSpace(pathEnv)) return null;
        foreach (string dir in pathEnv.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            try
            {
                string candidate = Path.Combine(dir.Trim().Trim('"'), exeName);
                if (File.Exists(candidate)) return candidate;
            }
            catch (Exception) { }
        }
        return null;
    }

    private static string? FindStartMenuShortcut(string[] keywords)
    {
        string[] roots =
        {
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonStartMenu), "Programs"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.StartMenu), "Programs")
        };
        foreach (string root in roots)
        {
            if (!Directory.Exists(root)) continue;
            try
            {
                foreach (string file in Directory.EnumerateFiles(root, "*.lnk", SearchOption.AllDirectories))
                {
                    string name = Path.GetFileNameWithoutExtension(file);
                    if (name.Contains("Uninstall", StringComparison.OrdinalIgnoreCase)
                        || name.Contains("Kaldır", StringComparison.OrdinalIgnoreCase))
                        continue;
                    foreach (string kw in keywords)
                    {
                        if (name.Contains(kw, StringComparison.OrdinalIgnoreCase))
                            return file;
                    }
                }
            }
            catch (Exception) { }
        }
        return null;
    }

    private static bool IsUriSchemeRegistered(string scheme)
    {
        try
        {
            using var hkcu = Registry.CurrentUser.OpenSubKey($@"Software\Classes\{scheme}");
            if (hkcu?.GetValue("URL Protocol") is not null) return true;
        }
        catch (Exception) { }
        try
        {
            using var hkcr = Registry.ClassesRoot.OpenSubKey(scheme);
            if (hkcr?.GetValue("URL Protocol") is not null) return true;
        }
        catch (Exception) { }
        return false;
    }

    private async Task<string> ScheduleShutdown(int minutes, CancellationToken cancellation)
    {
        int seconds = Math.Clamp(minutes, 1, 720) * 60;
        var start = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "shutdown.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true
        };
        start.ArgumentList.Add("/s");
        start.ArgumentList.Add("/t");
        start.ArgumentList.Add(seconds.ToString(System.Globalization.CultureInfo.InvariantCulture));
        try
        {
            using var process = Process.Start(start);
            if (process is not null)
            {
                await process.WaitForExitAsync(cancellation);
                if (process.ExitCode == 0)
                    return $"Bilgisayar {minutes} dakika sonra kapanacak şekilde ayarlandı.";
            }
        }
        catch (Exception) { }
        return "Zamanlı kapatma ayarlanamadı.";
    }

    private async Task<string> CancelScheduledShutdown(CancellationToken cancellation)
    {
        var start = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "shutdown.exe"))
        {
            UseShellExecute = false,
            CreateNoWindow = true
        };
        start.ArgumentList.Add("/a");
        try
        {
            using var process = Process.Start(start);
            if (process is not null)
            {
                await process.WaitForExitAsync(cancellation);
                if (process.ExitCode == 0)
                    return "Zamanlı kapatma iptal edildi.";
                return "Aktif kapatma zamanlayıcısı bulunamadı.";
            }
        }
        catch (Exception) { }
        return "Kapatma zamanlayıcısı iptal edilemedi.";
    }
}
