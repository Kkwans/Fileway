namespace Fileway.Core.Contracts;

public enum BrowserViewMode
{
    Mosaic,
    CompactGrid,
    WindowsIcons,
    Details,
    CompactList,
}

public enum BrowserIconSize
{
    Small,
    Medium,
    Large,
    ExtraLarge,
}

/// <summary>Filters the currently loaded directory; it is not a recursive server search.</summary>
public enum BrowserFileTypeFilter
{
    All,
    Image,
    Audio,
    Video,
    Pdf,
    Markdown,
    Config,
    Code,
}

/// <summary>Account/directory-owned local presentation. The two icon modes retain independent sizes.</summary>
public sealed record BrowserPreferences(
    BrowserViewMode ViewMode = BrowserViewMode.Details,
    BrowserIconSize CompactGridSize = BrowserIconSize.Medium,
    BrowserIconSize WindowsIconSize = BrowserIconSize.Medium,
    BrowserFileTypeFilter TypeFilter = BrowserFileTypeFilter.All,
    FileSortField SortBy = FileSortField.Name,
    bool Descending = false)
{
    private readonly BrowserFileTypeFilter _firstType = TypeFilter;
    private int AdditionalTypes { get; init; }

    /// <summary>Legacy scalar. Assigning it explicitly replaces any multi-selection.</summary>
    public BrowserFileTypeFilter TypeFilter
    {
        get => _firstType;
        init { _firstType = value; AdditionalTypes = 0; }
    }

    /// <summary>Unique selected types in enum order. An empty sequence shows all files.</summary>
    public IEnumerable<BrowserFileTypeFilter> TypeFilters
    {
        get
        {
            if (TypeFilter != BrowserFileTypeFilter.All) yield return TypeFilter;
            if (AdditionalTypes == 0) yield break;
            foreach (var type in Enum.GetValues<BrowserFileTypeFilter>())
                if ((AdditionalTypes & (1 << (int)type)) != 0) yield return type;
        }
    }

    public BrowserPreferences WithTypeFilters(IEnumerable<BrowserFileTypeFilter> filters)
    {
        ArgumentNullException.ThrowIfNull(filters);
        int bits = 0;
        foreach (var type in filters)
        {
            if (!Enum.IsDefined(type)) throw new ArgumentOutOfRangeException(nameof(filters));
            bits |= 1 << (int)type;
        }
        if (bits == 0 || (bits & 1) != 0) return this with { TypeFilter = BrowserFileTypeFilter.All };
        int first = System.Numerics.BitOperations.TrailingZeroCount((uint)bits);
        return this with { TypeFilter = (BrowserFileTypeFilter)first, AdditionalTypes = bits & ~(1 << first) };
    }
}

public interface IBrowserPreferencesService
{
    Task<BrowserPreferences> ReadBrowserPreferencesAsync(RemoteResourceRef directory, CancellationToken cancellationToken);
    Task SaveBrowserPreferencesAsync(RemoteResourceRef directory, BrowserPreferences preferences, CancellationToken cancellationToken);
}
