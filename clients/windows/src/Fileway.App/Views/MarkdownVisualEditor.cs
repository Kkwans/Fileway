using System.Text.Json;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.Web.WebView2.Core;

namespace Fileway.App.Views;

internal sealed class MarkdownVisualEditor : IDisposable
{
    private const string Host = "fileway-markdown.local";
    private const string Page = "https://" + Host + "/index.html";
    private static readonly Lazy<Task<CoreWebView2Environment>> Environment = new(() =>
        DocumentWebView.CreateEnvironmentAsync("markdown-editor-webview2"));
    private readonly TaskCompletionSource<bool> _connected = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private CoreWebView2? _core;
    private CoreWebView2Find? _finder;
    private TaskCompletionSource<bool>? _loaded;
    private TaskCompletionSource<string>? _snapshot;
    private TaskCompletionSource<bool>? _format;
    private int _formatRequest;
    private bool _editable;
    internal enum Format { Bold, Italic, OrderedList, BulletList }
    private int _documentId, _requestId;
    private int? _findRequest;
    private bool _findStarted;
    private bool _started, _disposed, _dark;

    internal WebView2 View { get; } = new() { Opacity = 0, IsHitTestVisible = false, IsTabStop = false };
    internal bool IsReady { get; private set; }
    internal bool IsConnected => _connected.Task.IsCompletedSuccessfully && _connected.Task.Result && !_disposed;
    internal event Action<string>? DraftChanged;
    internal event Action? Failed;
    internal event Action? CloseRequested;
    internal event Action? FindRequested;
    internal event Action<int, int, int>? FindResult;
    internal event Action? SaveRequested;
    internal event Action<Uri>? LinkRequested;
    internal event Action? OutlineChanged;
    internal const int MaximumOutlineHeadings = 256;
    private const int MaximumOutlineTitle = 256;
    internal readonly record struct Heading(int Level, string Title);
    internal IReadOnlyList<Heading> Headings { get; private set; } = [];
    internal bool OutlineTruncated { get; private set; }
    internal int OutlineDocument => _documentId;
    private int _outlineDocument;

    internal MarkdownVisualEditor()
    {
        AutomationProperties.SetAutomationId(View, "MarkdownVisualEditor");
        RefreshAccessibilityName();
    }

    internal async Task<bool> LoadAsync(string text, CancellationToken token)
    {
        if (_disposed) return false;
        if (!_started) { _started = true; _ = InitializeAsync(); }
        if (!await _connected.Task.WaitAsync(TimeSpan.FromSeconds(18), token) || _disposed) return false;
        ClearFind();
        _editable = false;
        _format?.TrySetResult(false);
        IsReady = false;
        Headings = [];
        OutlineTruncated = false;
        OutlineChanged?.Invoke();
        _loaded?.TrySetResult(false);
        var load = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        _loaded = load;
        RefreshAccessibilityName();
        Send(new { kind = "load", id = ++_documentId, text, locale = Localization.IsEnglish ? "en-US" : "zh-CN" });
        return await load.Task.WaitAsync(TimeSpan.FromSeconds(12), token);
    }

    private void RefreshAccessibilityName() => AutomationProperties.SetName(View,
        Localization.IsEnglish ? "Markdown reading and editing" : "Markdown 阅读与编辑");

    internal bool JumpToHeading(int index, int document)
    {
        if (_disposed || !IsReady || document != _documentId || document != _outlineDocument ||
            index < 0 || index >= Headings.Count) return false;
        Send(new { kind = "outlineJump", id = document, index });
        return true;
    }

    private void ReadOutline(JsonElement message)
    {
        if (_outlineDocument == _documentId || !message.TryGetProperty("items", out var items) ||
            items.ValueKind != JsonValueKind.Array || items.GetArrayLength() > MaximumOutlineHeadings ||
            !message.TryGetProperty("truncated", out var truncated) ||
            truncated.ValueKind is not (JsonValueKind.True or JsonValueKind.False)) return;
        var headings = new List<Heading>(items.GetArrayLength());
        foreach (var item in items.EnumerateArray())
        {
            if (item.ValueKind != JsonValueKind.Object ||
                !item.TryGetProperty("level", out var level) || level.ValueKind != JsonValueKind.Number ||
                !level.TryGetInt32(out var depth) || depth is < 1 or > 6 ||
                !item.TryGetProperty("title", out var title) || title.ValueKind != JsonValueKind.String ||
                title.GetString() is not { Length: <= MaximumOutlineTitle } label) return;
            headings.Add(new(depth, label));
        }
        Headings = headings;
        OutlineTruncated = truncated.GetBoolean();
        _outlineDocument = _documentId;
        OutlineChanged?.Invoke();
    }

    internal async Task<string> SnapshotAsync(CancellationToken token)
    {
        if (!IsReady || _disposed) throw new InvalidOperationException("Markdown editor is not ready.");
        var snapshot = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
        _snapshot = snapshot;
        Send(new { kind = "snapshot", id = _documentId, request = ++_requestId });
        try { return await snapshot.Task.WaitAsync(TimeSpan.FromSeconds(5), token); }
        finally { if (ReferenceEquals(_snapshot, snapshot)) _snapshot = null; }
    }

    internal void SetEditable(bool value)
    {
        _editable = !_disposed && IsReady && value;
        if (IsReady) Send(new { kind = "editable", id = _documentId, value });
    }

    internal async Task<bool> FormatAsync(Format format, CancellationToken token)
    {
        if (_disposed || !IsReady || !_editable || _format is not null) return false;
        var action = format switch
        {
            Format.Bold => "bold",
            Format.Italic => "italic",
            Format.OrderedList => "ordered",
            Format.BulletList => "bullet",
            _ => null,
        };
        if (action is null) return false;
        var result = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        _format = result;
        Send(new { kind = "format", id = _documentId, request = ++_formatRequest, action });
        try { return await result.Task.WaitAsync(TimeSpan.FromSeconds(5), token); }
        finally { if (ReferenceEquals(result, _format)) _format = null; }
    }

    internal void SetTheme(bool dark)
    {
        _dark = dark;
        if (IsConnected) Send(new { kind = "theme", dark });
    }

    internal void Focus()
    {
        if (!IsReady || _disposed) return;
        View.Focus(FocusState.Programmatic);
        Send(new { kind = "focus", id = _documentId });
    }

    internal async Task FindAsync(string query, int step, int request, CancellationToken token)
    {
        if (!IsReady || _disposed || _core is not { Source: Page } core) return;
        if (_finder is null)
        {
            _finder = core.Find;
            _finder.ActiveMatchIndexChanged += OnFindChanged;
            _finder.MatchCountChanged += OnFindChanged;
        }
        var finder = _finder;
        _findRequest = request;
        if (!_findStarted || step == 0)
        {
            _findStarted = false;
            var options = core.Environment.CreateFindOptions();
            options.FindTerm = query;
            options.SuppressDefaultFindDialog = true;
            options.ShouldHighlightAllMatches = true;
            await finder.StartAsync(options).AsTask(token);
            if (_findRequest != request || _disposed) return;
            _findStarted = true;
        }
        else if (step > 0) finder.FindNext();
        else finder.FindPrevious();
        ReportFind();
    }

    internal void ClearFind()
    {
        if (_findRequest is null) return;
        _findRequest = null;
        _findStarted = false;
        if (!_disposed) _finder?.Stop();
    }

    private void OnFindChanged(CoreWebView2Find sender, object args) => ReportFind();

    private void ReportFind()
    {
        if (_findStarted && !_disposed && _finder is { } finder && _findRequest is { } request && finder.MatchCount >= 0)
            FindResult?.Invoke(request, finder.ActiveMatchIndex, finder.MatchCount);
    }

    private async Task InitializeAsync()
    {
        try
        {
            var assets = Path.Combine(AppContext.BaseDirectory, "Assets", "MarkdownEditor");
            if (!File.Exists(Path.Combine(assets, "index.html"))) { Fail(); return; }
            var environment = await Environment.Value;
            if (_disposed) return;
            await View.EnsureCoreWebView2Async(environment);
            if (_disposed) return;
            var core = View.CoreWebView2;
            _core = core;
            DocumentWebView.UseLocalAssets(core, Host, Page, assets);
            core.NavigationCompleted += (_, args) => { if (!args.IsSuccess) Fail(); };
            core.ProcessFailed += (_, _) => Fail();
            core.WebMessageReceived += Receive;
            View.Source = new Uri(Page);
        }
        catch (Exception error)
        {
            System.Diagnostics.Debug.WriteLine($"Markdown editor initialization: {error.GetType().Name}");
            Fail();
        }
    }

    private void Send<T>(T value)
    {
        if (!_disposed && _core is { Source: Page } core) core.PostWebMessageAsJson(JsonSerializer.Serialize(value));
    }

    private void Receive(CoreWebView2 sender, CoreWebView2WebMessageReceivedEventArgs args)
    {
        if (_disposed || args.Source != Page || sender.Source != Page) return;
        var json = args.WebMessageAsJson;
        if (json.Length > TextWindow.MaximumTextBytes * 6 + 1024) return;
        try
        {
            using var document = JsonDocument.Parse(json);
            var message = document.RootElement;
            if (!message.TryGetProperty("kind", out var kindValue)) return;
            var kind = kindValue.GetString();
            if (kind == "ready") { _connected.TrySetResult(true); SetTheme(_dark); return; }
            if (kind == "close" && IsReady) { CloseRequested?.Invoke(); return; }
            if (kind == "find" && IsReady) { FindRequested?.Invoke(); return; }
            if (kind == "save" && IsReady) { SaveRequested?.Invoke(); return; }
            if (!message.TryGetProperty("id", out var id) || !id.TryGetInt32(out int documentId) || documentId != _documentId) return;
            switch (kind)
            {
                case "loaded":
                    IsReady = true;
                    _loaded?.TrySetResult(true);
                    break;
                case "outline" when IsReady:
                    ReadOutline(message);
                    break;
                case "formatResult" when IsReady:
                    if (message.TryGetProperty("request", out var formatId) && formatId.ValueKind == JsonValueKind.Number &&
                        formatId.TryGetInt32(out var formatting) && formatting == _formatRequest &&
                        message.TryGetProperty("applied", out var applied) &&
                        applied.ValueKind is JsonValueKind.True or JsonValueKind.False)
                        _format?.TrySetResult(applied.GetBoolean());
                    break;
                case "unsupported":
                case "failed":
                    _loaded?.TrySetResult(false);
                    break;
                case "dirty" when IsReady:
                    if (ReadText(message) is { } draft) DraftChanged?.Invoke(draft);
                    break;
                case "snapshot" when IsReady:
                    if (message.TryGetProperty("request", out var request) && request.TryGetInt32(out int requestId) && requestId == _requestId &&
                        ReadText(message) is { } text)
                        _snapshot?.TrySetResult(text);
                    break;
                case "link" when IsReady:
                    if (message.TryGetProperty("url", out var url) && url.GetString() is { Length: <= 4096 } address &&
                        Uri.TryCreate(address, UriKind.Absolute, out var uri) && uri.Scheme is "http" or "https")
                        LinkRequested?.Invoke(uri);
                    break;
            }
        }
        catch (Exception error) when (error is JsonException or InvalidOperationException) { }
    }

    private static string? ReadText(JsonElement message) =>
        message.TryGetProperty("text", out var value) && value.ValueKind == JsonValueKind.String &&
        value.GetString() is { } text && text.Length <= TextWindow.MaximumTextBytes ? text : null;

    private void Fail()
    {
        if (_disposed) return;
        _connected.TrySetResult(false);
        _loaded?.TrySetResult(false);
        _snapshot?.TrySetException(new InvalidOperationException("Markdown editor stopped."));
        _format?.TrySetResult(false);
        IsReady = false;
        Failed?.Invoke();
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _connected.TrySetResult(false);
        _loaded?.TrySetResult(false);
        _snapshot?.TrySetCanceled();
        _format?.TrySetCanceled();
        if (_core is { } core) core.WebMessageReceived -= Receive;
        if (_finder is { } finder)
        {
            finder.ActiveMatchIndexChanged -= OnFindChanged;
            finder.MatchCountChanged -= OnFindChanged;
        }
        View.Close();
    }
}
