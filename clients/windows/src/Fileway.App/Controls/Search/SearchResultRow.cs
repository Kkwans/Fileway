using System.Globalization;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;

namespace Fileway.App.Controls.Search;

/// <summary>A display projection which retains the controller's exact, original search hit.</summary>
public sealed class SearchResultRow
{
    public SearchResultRow(SearchHit hit)
    {
        ArgumentNullException.ThrowIfNull(hit);
        Hit = hit;
        DisplayDirectory = FileLocationPresentation.SearchDirectory(hit.RelativeDisplayPath, hit.DisplayName);
        var kind = hit.IsDirectory ? "文件夹" : DownloadPresentationPolicy.FormatBytes(hit.Size);
        Summary = hit.Modified is { } modified ? kind + " · " + FormatModified(modified) : kind;
    }

    public SearchHit Hit { get; }
    public string Name => Hit.DisplayName;
    public string DisplayPath => Hit.RelativeDisplayPath;
    public string DisplayDirectory { get; }
    public string Size => Hit.IsDirectory ? "—" : DownloadPresentationPolicy.FormatBytes(Hit.Size);
    public string Modified => Hit.Modified is { } value ? FormatModified(value) : "—";
    internal static int TypeOf(SearchHit hit)
    {
        if (hit.IsDirectory) return 1;
        var extension = Path.GetExtension(hit.DisplayName);
        if (FileTypePresentation.IsImage(extension, null)) return 2;
        if (FileTypePresentation.IsVideo(extension, null)) return 3;
        if (FileRow.AudioExtensions.Contains(extension)) return 4;
        if (extension.Equals(".pdf", StringComparison.OrdinalIgnoreCase)) return 5;
        return FileRow.TextExtensions.Contains(extension) ? 6 : 7;
    }
    public string Glyph => Hit.IsDirectory ? "\uE8B7" : "\uE7C3";
    public string IconName => FileTypePresentation.ResolveIconName(Name, Hit.IsDirectory);
    public string Summary { get; }
    public bool HasIdentity => Hit.PathConfidence is SearchPathConfidence.ServerWire or SearchPathConfidence.LegacyUtf8
        && Hit.Resource is { WirePath.Length: > 0 };
    public string IdentityHint => HasIdentity ? "" : "仅展示 · 资源路径待确认，无法打开";
    public Visibility IdentityVisibility => HasIdentity ? Visibility.Collapsed : Visibility.Visible;
    public string AccessibleName => $"{Name}，{DisplayDirectory}，{Summary}，{(HasIdentity ? "打开前核对当前资源" : IdentityHint)}";
    public override string ToString() => "SearchResultRow (resource redacted)";

    private static string FormatModified(DateTimeOffset modified)
    {
        try { return modified.ToLocalTime().ToString("g", CultureInfo.CurrentCulture); }
        catch (Exception) { return modified.ToUniversalTime().ToString("u", CultureInfo.InvariantCulture); }
    }
}
