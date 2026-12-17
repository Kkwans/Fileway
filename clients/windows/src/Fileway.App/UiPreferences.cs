using Microsoft.UI.Xaml;

namespace Fileway.App;

internal enum PopupMaterial { Acrylic, SoftBlur, Solid }

internal static class UiPreferences
{
    private static readonly UiPreferenceStore Store = new();

    internal static void Configure(string dataDirectory) => Store.Configure(dataDirectory);
    internal static string CinemaKey(Fileway.Core.Contracts.AccountKey account) => UiPreferenceStore.CinemaKey(account);
    internal static CinemaPreferences ReadCinema(string key) => Store.ReadCinema(key);
    internal static event Action<string, bool>? CinemaNumbersChanged
    {
        add => Store.CinemaNumbersChanged += value;
        remove => Store.CinemaNumbersChanged -= value;
    }

    internal static bool SetCinemaNumbers(string key, bool numbers) => Store.SetCinemaNumbers(key, numbers);
    internal static bool SaveCinemaDisplay(string key, CinemaPreferences initial, CinemaPreferences edited, out CinemaPreferences? saved) =>
        Store.SaveCinemaDisplay(key, initial, edited, out saved);
    internal static void RememberCinemaWindow(string key, WindowBounds? bounds, bool maximized, bool? changedSource) =>
        Store.RememberCinemaWindow(key, bounds, maximized, changedSource);
    internal static bool TryGetOfflineCopies(string key, out List<OfflineCopy> copies) =>
        Store.TryGetOfflineCopies(key, out copies);
    internal static bool TryRecordOfflineCopy(string key, OfflineCopy copy, out List<OfflineCopy> copies) =>
        Store.TryRecordOfflineCopy(key, copy, out copies);

    internal static ElementTheme LoadTheme() =>
        Enum.TryParse<ElementTheme>(Store.Theme, out var theme) && Enum.IsDefined(theme) ? theme : ElementTheme.Default;
    internal static bool TrySaveTheme(ElementTheme theme) => Store.TrySaveTheme(theme.ToString());

    internal static PopupMaterial LoadPopupMaterial() =>
        Enum.TryParse<PopupMaterial>(Store.PopupMaterial, out var material) && Enum.IsDefined(material)
            ? material : PopupMaterial.Acrylic;
    internal static void SavePopupMaterial(PopupMaterial material) => Store.SavePopupMaterial(material.ToString());

    internal static WindowState LoadWindowState() => Store.LoadWindowState();
    internal static bool LoadSidebarCollapsed() => Store.SidebarCollapsed;
    internal static bool LoadCompactDetailsRows() => Store.CompactDetailsRows;
    internal static bool TrySaveCompactDetailsRows(bool compact) => Store.TrySaveCompactDetailsRows(compact);
    internal static void SaveSidebarCollapsed(bool collapsed) => Store.SaveSidebarCollapsed(collapsed);
    internal static void SaveWindowState(WindowBounds? bounds, bool maximized) => Store.SaveWindowState(bounds, maximized);
}
