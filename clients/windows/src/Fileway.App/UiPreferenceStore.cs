using System.Diagnostics.CodeAnalysis;
using System.Text.Json;
using System.Text.Json.Serialization;
using Fileway.Core.Contracts;

namespace Fileway.App;

internal readonly record struct WindowBounds(int X, int Y, int Width, int Height);

internal readonly record struct WindowState(WindowBounds? Bounds, bool Maximized);
internal sealed record CinemaPreferences(WindowBounds? Bounds = null, bool Maximized = false, bool Green = false,
    bool Rotate = true, bool Numbers = false, int PosterWidth = 184, string[]? HomeOrder = null,
    string[]? HiddenRows = null, bool ShowRatings = true)
{
    [JsonExtensionData] public Dictionary<string, JsonElement>? Additional { get; init; }

    // Do not overwrite a change the player made while this dialog was open.
    internal CinemaPreferences MergeDisplay(CinemaPreferences initial, CinemaPreferences edited) => this with
    {
        Rotate = initial.Rotate == edited.Rotate ? Rotate : edited.Rotate,
        Numbers = initial.Numbers == edited.Numbers ? Numbers : edited.Numbers,
        PosterWidth = initial.PosterWidth == edited.PosterWidth ? PosterWidth : edited.PosterWidth,
        HomeOrder = SameRows(initial.HomeOrder, edited.HomeOrder) ? HomeOrder : edited.HomeOrder,
        HiddenRows = SameRows(initial.HiddenRows, edited.HiddenRows) ? HiddenRows : edited.HiddenRows,
        ShowRatings = initial.ShowRatings == edited.ShowRatings ? ShowRatings : edited.ShowRatings,
    };

    private static bool SameRows(string[]? before, string[]? after) =>
        ReferenceEquals(before, after) || before is not null && after is not null && before.SequenceEqual(after, StringComparer.Ordinal);
}

internal sealed record OfflineCopy(string Work, string Title, string? Season, string Path, long Bytes, long Modified)
{
    [JsonExtensionData] public Dictionary<string, JsonElement>? Additional { get; init; }
    public override string ToString() => "OfflineCopy (private destination)";

    // Publication has already been confirmed by the download service. A lost
    // metadata read only prevents recording the local list entry.
    internal static bool TryReadPublishedFile(string work, string title, string? season, string path,
        [NotNullWhen(true)] out OfflineCopy? copy)
    {
        copy = null;
        try
        {
            var file = new FileInfo(path);
            long bytes = file.Length;
            if (bytes <= 0) return false;
            copy = new OfflineCopy(work, title, season, path, bytes, file.LastWriteTimeUtc.Ticks);
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return false;
        }
    }
}

/// <summary>One instance for the application's private data directory, shared by all of its windows.</summary>
internal sealed class UiPreferenceStore
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        AllowDuplicateProperties = false,
    };

    private readonly System.Threading.Lock _gate = new();
    private string? _path;

    private sealed class Preferences
    {
        public string? Theme { get; set; }
        public string? PopupMaterial { get; set; }
        public WindowBounds? Window { get; set; }
        public bool Maximized { get; set; }
        public bool SidebarCollapsed { get; set; }
        public Dictionary<string, CinemaPreferences>? Cinema { get; set; }
        public Dictionary<string, List<OfflineCopy>>? CompletedOriginals { get; set; }
        [JsonExtensionData] public Dictionary<string, JsonElement>? Additional { get; set; }
    }

    internal void Configure(string dataDirectory)
    {
        lock (_gate) _path = Path.Combine(dataDirectory, "ui-preferences.json");
    }

    internal static string CinemaKey(AccountKey account)
    {
        var bytes = System.Text.Encoding.UTF8.GetBytes($"{account.ProfileId:N}/{account.SourceRevision:N}/{account.ServerUserId}");
        return Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(bytes));
    }

    internal event Action<string, bool>? CinemaNumbersChanged;

    private static CinemaPreferences Cinema(Preferences settings, string key) =>
        settings.Cinema?.GetValueOrDefault(key) ?? new CinemaPreferences();

    internal CinemaPreferences ReadCinema(string key) => Cinema(ReadOrDefaults(), key);

    internal bool SetCinemaNumbers(string key, bool numbers) =>
        TryChangeCinema(key, current => current with { Numbers = numbers }, out _);

    // The player can update its episode preference while a display dialog is open.
    // A field the dialog did not edit is never permission to undo a newer value.
    internal bool SaveCinemaDisplay(string key, CinemaPreferences initial, CinemaPreferences edited, out CinemaPreferences? saved) =>
        TryChangeCinema(key, current => current.MergeDisplay(initial, edited), out saved);

    internal void RememberCinemaWindow(string key, WindowBounds? bounds, bool maximized, bool? changedSource) =>
        TryChangeCinema(key, current => current with
        {
            Bounds = bounds ?? current.Bounds, Maximized = maximized, Green = changedSource ?? current.Green,
        }, out _);

    private bool TryChangeCinema(string key, Func<CinemaPreferences, CinemaPreferences> change, out CinemaPreferences? saved)
    {
        saved = null;
        CinemaPreferences? merged = null;
        bool? changedNumbers = null;
        if (!TryUpdate(settings =>
        {
            var current = Cinema(settings, key);
            var next = change(current);
            merged = next;
            if (current == next) return false;
            if (next.Numbers != current.Numbers) changedNumbers = next.Numbers;
            settings.Cinema ??= new(StringComparer.Ordinal);
            settings.Cinema[key] = next;
            return true;
        })) return false;

        saved = merged;
        // Notify only after publication, outside the file lock. Observers can safely re-read it.
        if (changedNumbers is { } numbers) CinemaNumbersChanged?.Invoke(key, numbers);
        return true;
    }

    internal bool TryGetOfflineCopies(string key, out List<OfflineCopy> copies)
    {
        try
        {
            lock (_gate) copies = ValidCopies(ReadStrict(), key);
            return true;
        }
        catch (Exception e) when (IsStorageError(e)) { copies = []; return false; }
    }

    private static List<OfflineCopy> ValidCopies(Preferences settings, string key) =>
        settings.CompletedOriginals?.GetValueOrDefault(key)?.Where(x => x is { Bytes: > 0 } &&
            !string.IsNullOrWhiteSpace(x.Path) && !string.IsNullOrWhiteSpace(x.Work)).ToList() ?? [];

    // The view may have opened before a different window finished downloading.
    // Never replace the whole persisted index with a view's potentially stale list.
    internal bool TryRecordOfflineCopy(string key, OfflineCopy copy, out List<OfflineCopy> copies)
    {
        List<OfflineCopy> merged = [];
        bool saved = TryUpdate(settings =>
        {
            settings.CompletedOriginals ??= new(StringComparer.Ordinal);
            var entries = settings.CompletedOriginals.GetValueOrDefault(key) ?? [];
            entries.RemoveAll(x => x != null && string.Equals(x.Path, copy.Path, StringComparison.OrdinalIgnoreCase));
            entries.Insert(0, copy);
            settings.CompletedOriginals[key] = entries;
            merged = ValidCopies(settings, key);
            return true;
        });
        copies = saved ? merged : [];
        return saved;
    }

    internal string? Theme => ReadOrDefaults().Theme;
    internal string? PopupMaterial => ReadOrDefaults().PopupMaterial;
    internal bool SidebarCollapsed => ReadOrDefaults().SidebarCollapsed;
    internal WindowState LoadWindowState()
    {
        var settings = ReadOrDefaults();
        return new WindowState(settings.Window, settings.Maximized);
    }

    internal bool TrySaveTheme(string theme) => TryUpdate(settings => { settings.Theme = theme; return true; });
    internal void SaveSidebarCollapsed(bool collapsed) => TryUpdate(settings => { settings.SidebarCollapsed = collapsed; return true; });
    internal void SaveWindowState(WindowBounds? bounds, bool maximized) =>
        TryUpdate(settings =>
        {
            if (bounds is { } saved) settings.Window = saved;
            settings.Maximized = maximized;
            return true;
        });

    // This call already has a user-facing error/rollback path. Do not suppress its failure.
    internal void SavePopupMaterial(string material) =>
        Update(settings => { settings.PopupMaterial = material; return true; });

    private static bool IsStorageError(Exception error) =>
        error is IOException or UnauthorizedAccessException or JsonException or InvalidDataException or InvalidOperationException or NotSupportedException;

    private Preferences ReadOrDefaults()
    {
        try { lock (_gate) return ReadStrict(); }
        catch (Exception e) when (IsStorageError(e)) { return new Preferences(); }
    }

    // Only a genuinely missing file may start a new document. In particular, File.Exists is
    // not a read test: it can also return false on access errors. A read fallback is display-only.
    private Preferences ReadStrict()
    {
        var path = _path ?? throw new InvalidOperationException("Preferences are not configured.");
        try
        {
            using var input = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            return JsonSerializer.Deserialize<Preferences>(input, JsonOptions)
                ?? throw new InvalidDataException("The preferences document is empty.");
        }
        catch (FileNotFoundException) { return new Preferences(); }
    }

    private bool TryUpdate(Func<Preferences, bool> change)
    {
        try { Update(change); return true; }
        catch (Exception e) when (IsStorageError(e)) { return false; }
    }

    private void Update(Func<Preferences, bool> change)
    {
        // App holds the data-directory writer lease. Keep one read/mutate/publish section
        // inside that process, including main-window and player changes to unrelated keys.
        lock (_gate)
        {
            var path = _path ?? throw new InvalidOperationException("Preferences are not configured.");
            var settings = ReadStrict();
            if (!change(settings)) return;
            var temporary = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
            bool created = false;
            try
            {
                using (var output = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                {
                    created = true;
                    JsonSerializer.Serialize(output, settings, JsonOptions);
                }
                File.Move(temporary, path, overwrite: true);
                created = false;
            }
            finally
            {
                if (created)
                {
                    try { File.Delete(temporary); }
                    catch (IOException) { }
                    catch (UnauthorizedAccessException) { }
                }
            }
        }
    }
}
