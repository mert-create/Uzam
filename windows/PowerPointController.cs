using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Runtime.InteropServices;
using Microsoft.CSharp.RuntimeBinder;

namespace Nexora.Host;

internal sealed record PresentationState(bool PowerPointOpen, bool InSlideShow, string PresentationName,
    int CurrentSlide, int TotalSlides, string ScreenState, string Notes, string SavedFileName = "");

internal sealed record PresentationSnapshot(PresentationState State, byte[]? CurrentPreview, byte[]? NextPreview);

internal static class PowerPointController
{
    private const int Running = 1, BlackScreen = 3, WhiteScreen = 4;
    private static readonly byte[] ShortcutKeys = [0, 0x27, 0x25, 0x74, 0x74, 0x1B, 0x42, 0x57];
    private static readonly PresentationState Closed = new(false, false, "", 0, 0, "normal", "", "");
    private static readonly HashSet<string> AllowedExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".pptx", ".ppt", ".ppsx", ".pps", ".pptm", ".potx", ".odp", ".pdf"
    };
    private static readonly string AppDataDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Uzam");
    private static readonly string SavedFileConfigPath = Path.Combine(AppDataDir, "presentation-file.txt");
    private static readonly string ReceivedSlidesDir = Path.Combine(AppDataDir, "ReceivedSlides");
    private static readonly object SavedFileLock = new();
    private static string? cachedSavedFilePath;
    private static bool savedFileLoaded;

    internal static bool IsAllowedPresentationExtension(string? path)
    {
        string ext = Path.GetExtension(path ?? "");
        return !string.IsNullOrEmpty(ext) && AllowedExtensions.Contains(ext);
    }

    internal static string? GetSavedPresentationPath()
    {
        lock (SavedFileLock)
        {
            if (!savedFileLoaded)
            {
                savedFileLoaded = true;
                try
                {
                    if (File.Exists(SavedFileConfigPath))
                    {
                        string stored = File.ReadAllText(SavedFileConfigPath).Trim();
                        if (!string.IsNullOrEmpty(stored) && File.Exists(stored) && IsAllowedPresentationExtension(stored))
                            cachedSavedFilePath = stored;
                    }
                }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
            if (cachedSavedFilePath is not null && !File.Exists(cachedSavedFilePath))
                cachedSavedFilePath = null;
            return cachedSavedFilePath;
        }
    }

    internal static string GetSavedPresentationName()
    {
        string? path = GetSavedPresentationPath();
        return string.IsNullOrEmpty(path) ? "" : Path.GetFileName(path);
    }

    internal static void SetSavedPresentationPath(string? path)
    {
        lock (SavedFileLock)
        {
            savedFileLoaded = true;
            if (string.IsNullOrWhiteSpace(path) || !File.Exists(path) || !IsAllowedPresentationExtension(path))
            {
                cachedSavedFilePath = null;
                try { if (File.Exists(SavedFileConfigPath)) File.Delete(SavedFileConfigPath); }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
                return;
            }
            cachedSavedFilePath = Path.GetFullPath(path);
            try
            {
                Directory.CreateDirectory(AppDataDir);
                File.WriteAllText(SavedFileConfigPath, cachedSavedFilePath);
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    internal static string PrepareReceivedSlidePath(string rawFileName)
    {
        Directory.CreateDirectory(ReceivedSlidesDir);
        string name = Path.GetFileName(rawFileName.Trim());
        string ext = Path.GetExtension(name);
        if (string.IsNullOrEmpty(ext) || !AllowedExtensions.Contains(ext))
            throw new InvalidDataException("Desteklenmeyen sunum dosya türü.");
        string stem = Path.GetFileNameWithoutExtension(name);
        var clean = new System.Text.StringBuilder(stem.Length);
        foreach (char ch in stem)
        {
            if (Array.IndexOf(Path.GetInvalidFileNameChars(), ch) < 0 && ch != '\\' && ch != '/')
                clean.Append(ch);
        }
        string safeStem = clean.ToString().Trim();
        if (string.IsNullOrEmpty(safeStem)) safeStem = "Sunum";
        if (safeStem.Length > 100) safeStem = safeStem[..100];

        string primary = Path.Combine(ReceivedSlidesDir, safeStem + ext);
        if (!File.Exists(primary)) return primary;
        try
        {
            using var probe = new FileStream(primary, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
            return primary;
        }
        catch (IOException)
        {
            return Path.Combine(ReceivedSlidesDir, $"{safeStem}-{DateTime.Now:HHmmss}{ext}");
        }
    }

    internal static bool OpenSavedPresentationFile()
    {
        string? path = GetSavedPresentationPath();
        return !string.IsNullOrEmpty(path) && OpenPresentationFile(path);
    }

    internal static bool OpenPresentationFile(string path)
    {
        if (string.IsNullOrWhiteSpace(path) || !File.Exists(path) || !IsAllowedPresentationExtension(path))
            return false;
        string fullPath = Path.GetFullPath(path);
        string ext = Path.GetExtension(fullPath);
        return RunOnSta(() => OpenPresentationFileSta(fullPath, ext));
    }

    private static bool OpenPresentationFileSta(string fullPath, string ext)
    {
        bool isPowerPointFile = !ext.Equals(".pdf", StringComparison.OrdinalIgnoreCase);
        if (isPowerPointFile)
        {
            try
            {
                using var objects = new OfficeObjects();
                dynamic? app = objects.GetApplication();
                if (app is not null)
                {
                    try { app.Visible = -1; } catch (Exception err) when (IsOfficeError(err)) { }
                    dynamic presentations = objects.Keep(app.Presentations);
                    int count = (int)presentations.Count;
                    for (int index = 1; index <= count; index++)
                    {
                        dynamic existing = objects.Keep(presentations.Item(index));
                        string existingFull = (string)existing.FullName;
                        if (existingFull.Equals(fullPath, StringComparison.OrdinalIgnoreCase))
                        {
                            ActivatePresentationWindow(objects, app, existing);
                            return true;
                        }
                    }
                    // Open directly inside running PowerPoint instance.
                    dynamic opened = objects.Keep(presentations.Open(fullPath, 0, 0, -1));
                    ActivatePresentationWindow(objects, app, opened);
                    return true;
                }
            }
            catch (Exception error) when (IsOfficeError(error)) { }
        }

        try
        {
            using var started = Process.Start(new ProcessStartInfo(fullPath) { UseShellExecute = true });
            BringOpenedFileToFront(started, isPowerPointFile);
            return true;
        }
        catch (Exception)
        {
            return false;
        }
    }

    private static void ActivatePresentationWindow(OfficeObjects objects, dynamic app, dynamic presentation)
    {
        try
        {
            dynamic windows = objects.Keep(presentation.Windows);
            if ((int)windows.Count > 0)
            {
                dynamic win = objects.Keep(windows.Item(1));
                win.Activate();
            }
        }
        catch (Exception err) when (IsOfficeError(err)) { }
        try { app.Activate(); } catch (Exception err) when (IsOfficeError(err)) { }
        try
        {
            IntPtr hwnd = new IntPtr(Convert.ToInt64(app.HWND));
            if (hwnd != IntPtr.Zero) ForceForegroundWindow(hwnd);
        }
        catch (Exception err) when (IsOfficeError(err)) { }
    }

    private static void BringOpenedFileToFront(Process? started, bool isPowerPointFile)
    {
        long deadline = Environment.TickCount64 + 3500;
        while (Environment.TickCount64 < deadline)
        {
            IntPtr hwnd = IntPtr.Zero;
            if (isPowerPointFile)
            {
                try
                {
                    using var objects = new OfficeObjects();
                    dynamic? app = objects.GetApplication();
                    if (app is not null)
                    {
                        hwnd = new IntPtr(Convert.ToInt64(app.HWND));
                    }
                }
                catch (Exception err) when (IsOfficeError(err)) { }
                if (hwnd == IntPtr.Zero)
                {
                    foreach (var proc in Process.GetProcessesByName("POWERPNT"))
                    {
                        try
                        {
                            if (proc.MainWindowHandle != IntPtr.Zero)
                            {
                                hwnd = proc.MainWindowHandle;
                                break;
                            }
                        }
                        finally { proc.Dispose(); }
                    }
                }
            }
            else if (started is not null)
            {
                try
                {
                    started.Refresh();
                    if (!started.HasExited && started.MainWindowHandle != IntPtr.Zero)
                        hwnd = started.MainWindowHandle;
                }
                catch (InvalidOperationException) { }
            }

            if (hwnd != IntPtr.Zero)
            {
                ForceForegroundWindow(hwnd);
                return;
            }
            Thread.Sleep(150);
        }
    }

    internal static void ClosePresentation(Action<byte, byte, byte> pressShortcut)
    {
        bool closed = RunOnSta(() =>
        {
            try
            {
                using var objects = new OfficeObjects();
                dynamic? app = objects.GetApplication();
                if (app is null) return false;
                dynamic? show = objects.FindSlideShow(app);
                if (show is not null)
                {
                    dynamic view = objects.Keep(show.View);
                    try { view.Exit(); } catch (Exception err) when (IsOfficeError(err)) { }
                }
                dynamic presentations = objects.Keep(app.Presentations);
                int count = (int)presentations.Count;
                if (count > 0)
                {
                    dynamic activePres = objects.Keep(app.ActivePresentation);
                    bool saved = true;
                    try { saved = (int)activePres.Saved != 0; } catch (Exception err) when (IsOfficeError(err)) { }
                    if (!saved)
                    {
                        // Avoid blocking COM forever on a "Save changes?" modal prompt.
                        IntPtr hwnd = IntPtr.Zero;
                        try { hwnd = new IntPtr(Convert.ToInt64(app.HWND)); } catch (Exception err) when (IsOfficeError(err)) { }
                        if (hwnd != IntPtr.Zero)
                        {
                            ForceForegroundWindow(hwnd);
                            PostMessage(hwnd, 0x0010, IntPtr.Zero, IntPtr.Zero);
                            return true;
                        }
                    }
                    activePres.Close();
                }
                if ((int)presentations.Count == 0)
                {
                    try { app.Quit(); } catch (Exception err) when (IsOfficeError(err)) { }
                }
                return true;
            }
            catch (Exception error) when (IsOfficeError(error))
            {
                return false;
            }
        });

        if (!closed)
        {
            // Fallback for PDF or other viewer: Alt+F4 closes the active presentation window.
            pressShortcut(0x12, 0, 0x73);
        }
    }

    private static T RunOnSta<T>(Func<T> work)
    {
        if (Thread.CurrentThread.GetApartmentState() == ApartmentState.STA)
            return work();
        T result = default!;
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try { result = work(); }
            catch (Exception ex) { failure = ex; }
        })
        { IsBackground = true };
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw failure;
        return result;
    }

    private static void ForceForegroundWindow(IntPtr hwnd)
    {
        if (hwnd == IntPtr.Zero) return;
        if (IsIconic(hwnd)) ShowWindow(hwnd, 9); // SW_RESTORE
        else ShowWindow(hwnd, 5); // SW_SHOW
        IntPtr foreground = GetForegroundWindow();
        uint currentThread = GetCurrentThreadId();
        uint fgThread = foreground != IntPtr.Zero ? GetWindowThreadProcessId(foreground, out _) : 0;
        uint targetThread = GetWindowThreadProcessId(hwnd, out _);
        bool attachedFg = fgThread != 0 && fgThread != currentThread && AttachThreadInput(currentThread, fgThread, true);
        bool attachedTarget = targetThread != 0 && targetThread != currentThread && AttachThreadInput(currentThread, targetThread, true);
        try
        {
            BringWindowToTop(hwnd);
            SetForegroundWindow(hwnd);
        }
        finally
        {
            if (attachedTarget) AttachThreadInput(currentThread, targetThread, false);
            if (attachedFg) AttachThreadInput(currentThread, fgThread, false);
        }
    }

    internal static void Act(byte action, Action<byte, byte, byte> pressShortcut)
    {
        if (action is < 1 or > 7) return;
        try
        {
            using var objects = new OfficeObjects();
            dynamic? app = objects.GetApplication();
            if (app is not null && TryShowAction(objects, (object)app, action)) return;
        }
        catch (Exception error) when (IsOfficeError(error)) { }

        pressShortcut(action == 4 ? (byte)0x10 : (byte)0, 0, ShortcutKeys[action]);
    }

    private static bool TryShowAction(OfficeObjects objects, dynamic app, byte action)
    {
        dynamic? show = objects.FindSlideShow(app);
        if (show is null)
        {
            dynamic window = objects.Keep(app.ActiveWindow);
            dynamic presentation = objects.Keep(window.Presentation);
            if (action is 1 or 2)
            {
                dynamic slides = objects.Keep(presentation.Slides);
                int total = (int)slides.Count;
                if (total == 0) return true;
                dynamic editing = objects.Keep(window.View);
                dynamic slide = GetCurrentSlide(objects, (object)window, (object)editing, false);
                int target = Math.Clamp((int)slide.SlideIndex + (action == 1 ? 1 : -1), 1, total);
                editing.GotoSlide(target);
                return true;
            }
            if (action is not (3 or 4)) return false;
            int start = 0;
            if (action == 4)
            {
                dynamic editing = objects.Keep(window.View);
                dynamic slide = GetCurrentSlide(objects, (object)window, (object)editing, false);
                start = (int)slide.SlideIndex;
            }
            dynamic settings = objects.Keep(presentation.SlideShowSettings);
            dynamic started = objects.Keep(settings.Run());
            if (start > 0)
            {
                dynamic running = objects.Keep(started.View);
                running.GotoSlide(start);
            }
            return true;
        }

        dynamic view = objects.Keep(show.View);
        switch (action)
        {
            case 1: view.Next(); break;
            case 2: view.Previous(); break;
            case 3: view.First(); break;
            case 4: break; // Already presenting the current slide.
            case 5: view.Exit(); break;
            case 6:
            case 7:
                int color = action == 6 ? BlackScreen : WhiteScreen;
                view.State = (int)view.State == color ? Running : color;
                break;
            default: return false;
        }
        return true;
    }

    internal static void Goto(int slideNumber, Action<string, bool> typeText)
    {
        if (slideNumber < 1) return;
        try
        {
            using var objects = new OfficeObjects();
            dynamic? app = objects.GetApplication();
            if (app is not null)
            {
                dynamic? show = objects.FindSlideShow(app);
                dynamic window = show ?? objects.Keep(app.ActiveWindow);
                dynamic presentation = objects.Keep(window.Presentation);
                dynamic slides = objects.Keep(presentation.Slides);
                int total = (int)slides.Count;
                if (total > 0)
                {
                    slideNumber = Math.Clamp(slideNumber, 1, total);
                    dynamic view = objects.Keep(window.View);
                    view.GotoSlide(slideNumber);
                    return;
                }
            }
        }
        catch (Exception error) when (IsOfficeError(error)) { }

        typeText(slideNumber.ToString(CultureInfo.InvariantCulture), true);
    }

    internal static PresentationSnapshot Capture((string Name, int Current, int Total)? lastPreview, bool force)
    {
        string savedFileName = GetSavedPresentationName();
        var state = Closed with { SavedFileName = savedFileName };
        try
        {
            using var objects = new OfficeObjects();
            dynamic? app = objects.GetApplication();
            if (app is not null)
            {
                dynamic? show = objects.FindSlideShow(app);
                dynamic window = show ?? objects.Keep(app.ActiveWindow);
                dynamic presentation = objects.Keep(window.Presentation);
                dynamic slides = objects.Keep(presentation.Slides);
                int total = (int)slides.Count;
                state = new(true, show is not null, (string)presentation.Name, 0, total, "normal", "", savedFileName);
                dynamic view = objects.Keep(window.View);
                if (show is not null)
                {
                    string color = (int)view.State switch { BlackScreen => "black", WhiteScreen => "white", _ => "normal" };
                    state = state with { ScreenState = color };
                }

                if (total > 0)
                {
                    dynamic slide = GetCurrentSlide(objects, (object)window, (object)view, show is not null);
                    int current = (int)slide.SlideIndex;
                    state = state with { CurrentSlide = current, Notes = ReadNotes(objects, (object)slide) };
                    if (force || lastPreview != (state.PresentationName, current, total))
                    {
                        dynamic page = objects.Keep(presentation.PageSetup);
                        double ratio = (double)page.SlideWidth / (double)page.SlideHeight;
                        byte[] currentPreview = ExportSlide((object)slide, ratio, 640, 360);
                        byte[] nextPreview = [];
                        if (current > 0 && current < total)
                        {
                            try
                            {
                                dynamic next = objects.Keep(slides.Item(current + 1));
                                nextPreview = ExportSlide((object)next, ratio, 320, 180);
                            }
                            catch (Exception error) when (IsOfficeError(error)) { }
                        }
                        return new(state, currentPreview, nextPreview);
                    }
                }
            }
        }
        catch (Exception error) when (IsOfficeError(error)) { }

        bool clear = force || lastPreview != (state.PresentationName, state.CurrentSlide, state.TotalSlides);
        return new(state, clear ? [] : null, clear ? [] : null);
    }

    private static dynamic GetCurrentSlide(OfficeObjects objects, dynamic window, dynamic view, bool inSlideShow)
    {
        try { return objects.Keep(view.Slide); }
        catch (Exception error) when (!inSlideShow && IsOfficeError(error))
        {
            // In slide sorter view the selection may be the only source of a current slide.
            dynamic selection = objects.Keep(window.Selection);
            dynamic range = objects.Keep(selection.SlideRange);
            return objects.Keep(range.Item(1));
        }
    }

    private static string ReadNotes(OfficeObjects objects, dynamic slide)
    {
        try
        {
            dynamic notes = objects.Keep(slide.NotesPage);
            dynamic shapes = objects.Keep(notes.Shapes);
            int count = (int)shapes.Count;
            for (int index = 1; index <= count; index++)
            {
                try
                {
                    dynamic shape = objects.Keep(shapes.Item(index));
                    if ((int)shape.Type != 14) continue; // msoPlaceholder
                    dynamic format = objects.Keep(shape.PlaceholderFormat);
                    if ((int)format.Type is not (2 or 6)) continue; // Body or vertical body.
                    dynamic frame = objects.Keep(shape.TextFrame);
                    if ((int)frame.HasText == 0) continue;
                    dynamic range = objects.Keep(frame.TextRange);
                    return ((string)range.Text).ReplaceLineEndings("\n").Replace('\v', '\n').TrimEnd();
                }
                catch (Exception error) when (IsOfficeError(error)) { }
            }
        }
        catch (Exception error) when (IsOfficeError(error)) { }
        return "";
    }

    private static byte[] ExportSlide(dynamic slide, double ratio, int maxWidth, int maxHeight)
    {
        string path = Path.Combine(Path.GetTempPath(), $"Uzam-{Guid.NewGuid():N}.jpg");
        try
        {
            int width = Math.Max(1, (int)Math.Round(Math.Min(maxWidth, maxHeight * ratio)));
            int height = Math.Max(1, (int)Math.Round(Math.Min(maxHeight, maxWidth / ratio)));
            slide.Export(path, "JPG", width, height);
            return File.ReadAllBytes(path);
        }
        catch (Exception error) when (IsOfficeError(error) || error is IOException or UnauthorizedAccessException)
        {
            return [];
        }
        finally
        {
            try { File.Delete(path); }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
        }
    }

    private static bool IsOfficeError(Exception error) =>
        error is COMException or RuntimeBinderException or InvalidComObjectException or InvalidCastException;

    private sealed class OfficeObjects : IDisposable
    {
        private readonly Stack<object> acquired = new();

        public dynamic Keep(object? value)
        {
            if (value is null) throw new COMException("PowerPoint object unavailable.");
            if (Marshal.IsComObject(value)) acquired.Push(value);
            return value;
        }

        public dynamic? GetApplication()
        {
            if (CLSIDFromProgID("PowerPoint.Application", out var id) < 0 ||
                GetActiveObject(ref id, IntPtr.Zero, out var app) < 0 || app is null)
                return null;
            return Keep(app);
        }

        public dynamic? FindSlideShow(dynamic app)
        {
            dynamic windows = Keep(app.SlideShowWindows);
            int count = (int)windows.Count;
            if (count == 0) return null;
            dynamic first = Keep(windows.Item(1));
            if (count == 1 || (int)first.Active != 0) return first;
            for (int index = 2; index <= count; index++)
            {
                dynamic window = Keep(windows.Item(index));
                if ((int)window.Active != 0) return window;
            }
            return first;
        }

        public void Dispose()
        {
            while (acquired.TryPop(out var value))
            {
                try { Marshal.ReleaseComObject(value); }
                catch (InvalidComObjectException) { }
            }
        }
    }

    [DllImport("ole32.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
    private static extern int CLSIDFromProgID([MarshalAs(UnmanagedType.LPWStr)] string progId, out Guid clsid);

    [DllImport("oleaut32.dll", ExactSpelling = true)]
    private static extern int GetActiveObject(ref Guid clsid, IntPtr reserved,
        [MarshalAs(UnmanagedType.IUnknown)] out object? application);

    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint processId);

    [DllImport("kernel32.dll")]
    private static extern uint GetCurrentThreadId();

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AttachThreadInput(uint idAttach, uint idAttachTo, [MarshalAs(UnmanagedType.Bool)] bool fAttach);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool IsIconic(IntPtr hWnd);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool BringWindowToTop(IntPtr hWnd);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetForegroundWindow(IntPtr hWnd);

    [DllImport("user32.dll", EntryPoint = "PostMessageW")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool PostMessage(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam);
}
