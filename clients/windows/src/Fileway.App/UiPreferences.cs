using System.Text.Json;
using Microsoft.UI.Xaml;

namespace Fileway.App;

internal readonly record struct WindowBounds(int X, int Y, int Width, int Height);

internal readonly record struct WindowState(WindowBounds? Bounds, bool Maximized);
internal sealed record CinemaPreferences(WindowBounds? Bounds = null, bool Maximized = false, bool Green = false,
    bool Rotate = true, bool Numbers = false, int PosterWidth = 184, string[]? HomeOrder = null,
    string[]? HiddenRows = null, bool ShowRatings = true);

internal sealed record OfflineCopy(string Work, string Title, string? Season, string Path, long Bytes, long Modified)
{
    public override string ToString() => "OfflineCopy (private destination)";
}

internal enum PopupMaterial { Acrylic, SoftBlur, Solid }

internal static class UiPreferences
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
    };
    private static string? _path;

    private sealed class Preferences
    {
        public string? Theme { get; set; }
        public string? PopupMaterial { get; set; }
        public WindowBounds? Window { get; set; }
        public bool Maximized { get; set; }
        public bool SidebarCollapsed { get; set; }
        public Dictionary<string, CinemaPreferences>? Cinema { get; set; }
        public Dictionary<string, List<OfflineCopy>>? CompletedOriginals { get; set; }
    }

    internal static void Configure(string dataDirectory) =>
        _path = Path.Combine(dataDirectory, "ui-preferences.json");

    internal static string CinemaKey(Fileway.Core.Contracts.AccountKey account)
    {
        var bytes = System.Text.Encoding.UTF8.GetBytes($"{account.ProfileId:N}/{account.SourceRevision:N}/{account.ServerUserId}");
        return Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(bytes));
    }

    internal static CinemaPreferences ReadCinema(string key) =>
        Read().Cinema?.GetValueOrDefault(key) ?? new CinemaPreferences();

    internal static event Action<string, bool>? CinemaNumbersChanged;

    internal static void SetCinemaNumbers(string key, bool numbers)
    {
        var current = ReadCinema(key);
        if (current.Numbers == numbers) return;
        WriteCinema(key, current with { Numbers = numbers });
        CinemaNumbersChanged?.Invoke(key, numbers);
    }

    internal static void WriteCinema(string key, CinemaPreferences value)
    {
        var preferences = Read();
        preferences.Cinema ??= new(StringComparer.Ordinal);
        preferences.Cinema[key] = value;
        Write(preferences);
    }

    internal static IEnumerable<OfflineCopy> OfflineCopies(string key) =>
        Read().CompletedOriginals?.GetValueOrDefault(key)?.Where(x => x is { Bytes: > 0 } &&
            !string.IsNullOrWhiteSpace(x.Path) && !string.IsNullOrWhiteSpace(x.Work)) ?? [];

    internal static void SaveOfflineCopies(string key, List<OfflineCopy> copies)
    {
        var preferences = Read();
        preferences.CompletedOriginals ??= new(StringComparer.Ordinal);
        preferences.CompletedOriginals[key] = copies;
        WriteAtomically(preferences);
    }

    internal static ElementTheme LoadTheme()
    {
        var theme = Read().Theme;
        return Enum.TryParse<ElementTheme>(theme, out var parsed) ? parsed : ElementTheme.Default;
    }

    internal static void SaveTheme(ElementTheme theme)
    {
        var preferences = Read();
        preferences.Theme = theme.ToString();
        Write(preferences);
    }

    internal static PopupMaterial LoadPopupMaterial() =>
        Enum.TryParse<PopupMaterial>(Read().PopupMaterial, out var material) && Enum.IsDefined(material)
            ? material : PopupMaterial.Acrylic;

    internal static void SavePopupMaterial(PopupMaterial material)
    {
        var preferences = Read();
        preferences.PopupMaterial = material.ToString();
        WriteAtomically(preferences);
    }

    internal static WindowState LoadWindowState()
    {
        var preferences = Read();
        return new WindowState(preferences.Window, preferences.Maximized);
    }

    internal static bool LoadSidebarCollapsed() => Read().SidebarCollapsed;

    internal static void SaveSidebarCollapsed(bool collapsed)
    {
        var preferences = Read();
        preferences.SidebarCollapsed = collapsed;
        Write(preferences);
    }

    internal static void SaveWindowState(WindowBounds? bounds, bool maximized)
    {
        var preferences = Read();
        if (bounds is { } saved) preferences.Window = saved;
        preferences.Maximized = maximized;
        Write(preferences);
    }

    private static Preferences Read()
    {
        try
        {
            if (_path is null || !File.Exists(_path)) return new Preferences();
            return JsonSerializer.Deserialize<Preferences>(File.ReadAllText(_path), JsonOptions) ?? new Preferences();
        }
        catch (Exception) { return new Preferences(); }
    }

    private static void Write(Preferences preferences)
    {
        try { WriteAtomically(preferences); }
        catch (Exception) { }
    }

    private static void WriteAtomically(Preferences preferences)
    {
        var path = _path ?? throw new InvalidOperationException("Preferences are not configured.");
        var temporary = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            File.WriteAllText(temporary, JsonSerializer.Serialize(preferences, JsonOptions));
            File.Move(temporary, path, overwrite: true);
        }
        finally
        {
            try { File.Delete(temporary); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }
}
