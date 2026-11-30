using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using LLama;
using LLama.Common;
using LLama.Native;

namespace Nexora.Host;

internal sealed record VoiceCommand(string Action, int Volume = 0, string Text = "");

internal sealed class VoiceModel : IDisposable
{
    private const uint ContextTokens = 512;
    private const int MaxGeneratedTokens = 64;

    private readonly SemaphoreSlim queue = new(1, 1);
    private LLamaWeights? weights;
    private LLamaContext? context;
    private SafeLLamaSamplerChainHandle? sampler;
    private StreamingTokenDecoder? decoder;
    private int systemTokenCount;
    private bool nativeConfigured;
    private bool warmedUp;

    internal string BackendSummary { get; private set; } = "Yüklenmedi";
    internal string LastRawOutput { get; private set; } = "";
    internal long LastElapsedMs { get; private set; }

    // Exact system prompt used during Qwen 2.5 3B v2 fine-tuning (dataset_v2.jsonl)
    private const string Instructions =
        "Sen bir PC Remote sesli komut dönüştürücüsüsün. Kullanıcının Türkçe sesli komutunu yalnızca geçerli bir JSON nesnesine çevir. Açıklama ekleme.";

    private static readonly Regex WakePrefix = new(
        @"^\s*(?:hey\s+)?(?:jarvis|carvis|cervis|carviz)[\s,.:;!?-]*",
        RegexOptions.IgnoreCase | RegexOptions.Compiled);

    internal async Task WarmUpAsync(CancellationToken cancellation)
    {
        try
        {
            await queue.WaitAsync(cancellation).ConfigureAwait(false);
            try
            {
                await Task.Run(() =>
                {
                    EnsureLoaded(cancellation);
                    if (!warmedUp)
                    {
                        RunInferenceCore("sesi kıs", cancellation);
                        warmedUp = true;
                    }
                }, cancellation).ConfigureAwait(false);
            }
            finally { queue.Release(); }
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            Trace.TraceWarning("Uzam voice warmup skipped: {0}: {1}", error.GetType().Name, error.Message);
        }
    }

    private void EnsureLoaded(CancellationToken cancellation)
    {
        cancellation.ThrowIfCancellationRequested();
        if (weights is not null && context is not null && sampler is not null && decoder is not null)
            return;

        var settingsPath = Path.Combine(AppContext.BaseDirectory, "voice-settings.json");
        using var settings = JsonDocument.Parse(File.ReadAllText(settingsPath));
        string? configured = settings.RootElement.GetProperty("modelPath").GetString();
        if (string.IsNullOrWhiteSpace(configured)) throw new InvalidDataException("Model yolu boş.");
        string path = Path.GetFullPath(Environment.ExpandEnvironmentVariables(configured), AppContext.BaseDirectory);
        if (!File.Exists(path)) throw new FileNotFoundException("GGUF modeli bulunamadı.", path);
        bool useGpu = !settings.RootElement.TryGetProperty("useGpu", out var gpu) || gpu.GetBoolean();

        if (!nativeConfigured)
        {
            if (useGpu)
            {
                string nativeRoot = Path.Combine(AppContext.BaseDirectory, "runtimes", "win-x64", "native");
                string vulkanDir = Path.Combine(nativeRoot, "vulkan");
                string cpuDll = File.Exists(Path.Combine(vulkanDir, "ggml-cpu.dll"))
                    ? Path.Combine(vulkanDir, "ggml-cpu.dll")
                    : Path.Combine(nativeRoot, "avx2", "ggml-cpu.dll");
                if (Directory.Exists(vulkanDir))
                {
                    foreach (string dll in new[]
                    {
                        Path.Combine(vulkanDir, "ggml-base.dll"),
                        cpuDll,
                        Path.Combine(vulkanDir, "ggml-vulkan.dll"),
                        Path.Combine(vulkanDir, "ggml.dll"),
                        Path.Combine(vulkanDir, "llama.dll")
                    })
                    {
                        if (File.Exists(dll))
                            NativeLibrary.TryLoad(dll, out _);
                    }
                }
            }
            nativeConfigured = true;
        }

        int cpuThreads = Math.Max(4, Environment.ProcessorCount / 2);
        ModelParams chosenParams;
        if (useGpu)
        {
            try
            {
                chosenParams = new ModelParams(path)
                {
                    ContextSize = ContextTokens,
                    BatchSize = 256,
                    GpuLayerCount = 99,
                    Threads = cpuThreads
                };
                weights = LLamaWeights.LoadFromFile(chosenParams);
                context = weights.CreateContext(chosenParams);
                BackendSummary = "GPU (Vulkan)";
            }
            catch (Exception error)
            {
                Trace.TraceWarning("GPU yükleme başarısız, CPU'ya düşülüyor: {0}", error.Message);
                context?.Dispose();
                weights?.Dispose();
                context = null;
                weights = null;
                chosenParams = LoadCpu(path, cpuThreads);
            }
        }
        else
        {
            chosenParams = LoadCpu(path, cpuThreads);
        }

        _ = chosenParams;
        sampler = SafeLLamaSamplerChainHandle.Create(LLamaSamplerChainParams.Default());
        sampler.AddGreedySampler();
        decoder = new StreamingTokenDecoder(context!);

        // Pre-fill the fixed fine-tuned ChatML system prompt once into GPU KV cache
        string systemPrompt = $"<|im_start|>system\n{Instructions}<|im_end|>\n";
        LLamaToken[] systemTokens = context!.Tokenize(systemPrompt, addBos: false, special: true);
        context.NativeHandle.MemoryClear(true);
        var sysBatch = new LLamaBatch();
        for (int i = 0; i < systemTokens.Length; i++)
            sysBatch.Add(systemTokens[i], i, LLamaSeqId.Zero, false);
        var decodeResult = context.Decode(sysBatch);
        if (decodeResult != DecodeResult.Ok)
            throw new InvalidOperationException($"Sistem promptu çözümlenemedi: {decodeResult}");
        systemTokenCount = systemTokens.Length;
    }

    private ModelParams LoadCpu(string path, int cpuThreads)
    {
        var cpuParams = new ModelParams(path)
        {
            ContextSize = ContextTokens,
            BatchSize = 256,
            GpuLayerCount = 0,
            Threads = cpuThreads
        };
        weights = LLamaWeights.LoadFromFile(cpuParams);
        context = weights.CreateContext(cpuParams);
        BackendSummary = "CPU";
        return cpuParams;
    }

    internal async Task<VoiceCommand> Interpret(string text, CancellationToken cancellation)
    {
        await queue.WaitAsync(cancellation).ConfigureAwait(false);
        try
        {
            return await Task.Run(() =>
            {
                var watch = Stopwatch.StartNew();
                EnsureLoaded(cancellation);
                var result = RunInferenceCore(text, cancellation);
                warmedUp = true;
                LastElapsedMs = watch.ElapsedMilliseconds;
                Trace.TraceInformation("Uzam voice [{0}] ({1}ms): \"{2}\" -> {3}",
                    BackendSummary, LastElapsedMs, text, LastRawOutput);
                return result;
            }, cancellation).ConfigureAwait(false);
        }
        finally { queue.Release(); }
    }

    private VoiceCommand RunInferenceCore(string text, CancellationToken cancellation)
    {
        string trimmed = WakePrefix.Replace(text ?? "", "").Trim();
        if (trimmed.Length == 0)
        {
            LastRawOutput = "";
            return new VoiceCommand("unknown");
        }

        string clean = trimmed
            .Replace("<|", "‹|", StringComparison.Ordinal)
            .Replace("|>", "|›", StringComparison.Ordinal);

        string userTurn = $"<|im_start|>user\n{clean}<|im_end|>\n<|im_start|>assistant\n";
        LLamaToken[] userTokens = context!.Tokenize(userTurn, addBos: false, special: true);
        int maxUserTokens = (int)ContextTokens - systemTokenCount - MaxGeneratedTokens - 4;
        if (userTokens.Length > maxUserTokens)
            userTokens = userTokens[..maxUserTokens];

        // Keep cached system prompt KV entries [0 .. systemTokenCount-1], discard prior user turn
        context.NativeHandle.MemorySequenceRemove(LLamaSeqId.Zero, systemTokenCount, -1);
        sampler!.Reset();
        decoder!.Reset();

        var batch = new LLamaBatch();
        int pos = systemTokenCount;
        for (int i = 0; i < userTokens.Length; i++)
            batch.Add(userTokens[i], pos++, LLamaSeqId.Zero, i == userTokens.Length - 1);

        cancellation.ThrowIfCancellationRequested();
        var decodeStatus = context.Decode(batch);
        if (decodeStatus != DecodeResult.Ok)
        {
            LastRawOutput = "";
            return new VoiceCommand("unknown");
        }

        int logitIndex = userTokens.Length - 1;
        var output = new StringBuilder(128);

        for (int step = 0; step < MaxGeneratedTokens; step++)
        {
            cancellation.ThrowIfCancellationRequested();
            LLamaToken next = sampler.Sample(context.NativeHandle, logitIndex);
            if (next.IsEndOfGeneration(weights!.NativeHandle))
                break;

            decoder.Add(next);
            string piece = decoder.Read();
            if (piece.Length > 0)
            {
                output.Append(piece);
                if (piece.Contains('\n'))
                    break;
                if (TryExtractFirstJsonObject(output.ToString(), out string completeJson))
                {
                    LastRawOutput = completeJson;
                    return Parse(completeJson);
                }
            }

            cancellation.ThrowIfCancellationRequested();
            batch.Clear();
            batch.Add(next, pos++, LLamaSeqId.Zero, true);
            if (context.Decode(batch) != DecodeResult.Ok)
                break;
            logitIndex = 0;
        }

        string raw = output.ToString();
        int stop = raw.IndexOf("<|im_end|>", StringComparison.Ordinal);
        if (stop >= 0) raw = raw[..stop];
        LastRawOutput = raw.Trim();
        return Parse(LastRawOutput);
    }

    internal static bool TryExtractFirstJsonObject(string text, out string json)
    {
        int start = text.IndexOf('{');
        if (start < 0)
        {
            json = "";
            return false;
        }

        int depth = 0;
        bool inString = false;
        bool escape = false;

        for (int i = start; i < text.Length; i++)
        {
            char c = text[i];
            if (inString)
            {
                if (escape) { escape = false; continue; }
                if (c == '\\') { escape = true; continue; }
                if (c == '"') inString = false;
                continue;
            }

            if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    json = text[start..(i + 1)];
                    return true;
                }
            }
        }

        json = "";
        return false;
    }

    internal static VoiceCommand Parse(string json)
    {
        try
        {
            string target = TryExtractFirstJsonObject(json, out string extracted) ? extracted : json;
            using var document = JsonDocument.Parse(target, new JsonDocumentOptions { MaxDepth = 4 });
            var root = document.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return new("unknown");
            var keys = new HashSet<string>(StringComparer.Ordinal);
            foreach (var property in root.EnumerateObject())
                if (!keys.Add(property.Name)) return new("unknown");
            if (!root.TryGetProperty("action", out var action) || action.ValueKind != JsonValueKind.String)
                return new("unknown");
            return action.GetString() switch
            {
                "set_volume" when keys.Count == 2 && root.TryGetProperty("value", out var value)
                    && value.ValueKind == JsonValueKind.Number && value.TryGetInt32(out int level)
                    && level is >= 0 and <= 100 => new("set_volume", level),
                "set_brightness" when keys.Count == 2 && root.TryGetProperty("value", out var bVal)
                    && bVal.ValueKind == JsonValueKind.Number && bVal.TryGetInt32(out int bLevel)
                    && bLevel is >= 0 and <= 100 => new("set_brightness", bLevel),
                "schedule_shutdown" when keys.Count == 2 && root.TryGetProperty("minutes", out var mVal)
                    && mVal.ValueKind == JsonValueKind.Number && mVal.TryGetInt32(out int minutes)
                    && minutes is >= 1 and <= 720 => new("schedule_shutdown", minutes),
                "open_app" => WithText(root, keys.Count, "open_app", "app", 64),
                "open_folder" => WithText(root, keys.Count, "open_folder", "folder", 64),
                "youtube_search" => WithText(root, keys.Count, "youtube_search", "query", 400),
                "web_search" => WithText(root, keys.Count, "web_search", "query", 400),
                "type_text" => WithText(root, keys.Count, "type_text", "text", 500),
                "clipboard_action" when WithText(root, keys.Count, "clipboard_action", "op", 32) is { Action: "clipboard_action", Text: "copy" or "paste" or "undo" or "select_all" or "refresh" } clip => clip,
                "lock_pc" or "sleep_pc" or "shutdown_pc" or "restart_pc" or "cancel_shutdown"
                    or "volume_up" or "volume_down" or "mute_toggle"
                    or "brightness_up" or "brightness_down"
                    or "media_play_pause" or "media_next" or "media_prev"
                    or "close_window" or "switch_window" or "minimize_window" or "show_desktop"
                    or "fullscreen_toggle" or "browser_new_tab" or "browser_close_tab"
                    or "browser_back" or "browser_forward" or "scroll_down" or "scroll_up"
                    or "screenshot" when keys.Count == 1 => new(action.GetString()!),
                _ => new("unknown")
            };
        }
        catch (JsonException) { return new("unknown"); }
    }

    private static VoiceCommand WithText(JsonElement root, int count, string action, string key, int max)
    {
        if (count == 2 && root.TryGetProperty(key, out var item) && item.ValueKind == JsonValueKind.String
            && item.GetString() is { } text && text.Length <= max && !string.IsNullOrWhiteSpace(text)
            && !text.Any(char.IsControl))
            return new(action, Text: text);
        return new("unknown");
    }

    public void Dispose()
    {
        sampler?.Dispose();
        context?.Dispose();
        weights?.Dispose();
    }
}
