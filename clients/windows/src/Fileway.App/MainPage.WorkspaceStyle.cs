using Fileway.App.Controls;
using Fileway.App.Controls.Settings;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private readonly Grid _captionLayout = new();
    private FwPageHeader? _captionHeader;
    private IReadOnlyList<FrameworkElement> _navigationRegions = [];

    private FwPageHeader? CurrentPageHeader() => _currentPane switch
    {
        MainPane.Recent => RecentPane.CaptionHeader,
        MainPane.Search => SearchPane.CaptionHeader,
        MainPane.Tasks => NasTasksPane.CaptionHeader,
        MainPane.Trash => TrashPane.CaptionHeader,
        MainPane.Transfers => TransfersPanel.CaptionHeader,
        MainPane.Storage => _storageAnalysisView?.CaptionHeader,
        MainPane.Collections => CollectionsPanel.CaptionHeader,
        MainPane.LocalServer => LocalServerPane.CaptionHeader,
        MainPane.Settings => SettingsPane.CaptionHeader,
        MainPane.ServerUsers => _serverUsersView?.CaptionHeader,
        _ => null,
    };

    private void PresentPageHeader(bool menuOpen)
    {
        if (_applicationTitleBar is not { } bar) return;
        var next = CurrentPageHeader();
        if (!ReferenceEquals(_captionHeader, next))
        {
            if (_captionHeader is not null) _captionLayout.Children.Remove(_captionHeader);
            _captionHeader = next;
            next?.MoveToCaption(_captionLayout);
        }
        if (next is not null)
            next.Visibility = menuOpen ? Visibility.Collapsed : Visibility.Visible;
        bar.SetPageActions(menuOpen ? null : next?.ActionRegion,
            NavigationHeader.Visibility == Visibility.Visible ? _navigationRegions : null);
    }

    // Reuse the original controls and command handlers. Only the interactive
    // islands participate in hit testing. Empty caption space stays draggable.
    private void AttachWorkspaceNavigation(WindowTitleBar bar)
    {
        Shell.Children.Remove(NavigationHeader);
        _captionLayout.Children.Add(NavigationHeader);
        _navigationRegions = [NavigationCommands, PathLocationHost, BrowserSearchButton];
        bar.SetBrowserMenu(_captionLayout, [PaneButton, ApplicationMenuButton, ApplicationMenus]);
        ApplyFileStyle();
        UpdateSidebarLayout();
        UpdateApplicationMenus();
    }

    private void RefreshCaptionNavigation(bool browser)
    {
        bool menuOpen = ApplicationMenus.Visibility == Visibility.Visible;
        NavigationHeader.Visibility = browser && _currentPane == MainPane.Browser && !menuOpen
            ? Visibility.Visible : Visibility.Collapsed;
        PresentPageHeader(menuOpen);
        var rail = SidebarColumn.Width.IsAbsolute ? SidebarColumn.Width.Value : 0;
        UpdateCaptionLayout(Shell.ActualWidth, rail);
    }

    private void UpdateCaptionLayout(double windowWidth, double rail)
    {
        if (_applicationTitleBar is not { } bar || WorkspaceIdentity == null) return;
        bool welcome = _currentPane is MainPane.Connection or MainPane.StartupFailure;
        var railWidth = rail;
        var inset = 24d;
        if (_currentPane == MainPane.Settings)
        {
            var layout = SettingsControl.ReadingLayout(windowWidth);
            railWidth = layout.Rail;
            inset = Math.Max(layout.Gutter, (windowWidth - railWidth - layout.Lane) / 2);
        }
        bar.SetWorkspaceFrame(!welcome, railWidth);
        var compact = !welcome && _currentPane != MainPane.Settings && rail < 178;
        var textScale = Math.Max(1, _browserTextSettings.TextScaleFactor);
        _captionHeader?.UpdateCaption(inset, textScale);
        var wordmark = !compact && textScale <= 1.35;
        WorkspaceWordmark.Visibility = wordmark ? Visibility.Visible : Visibility.Collapsed;
        var controls = PaneButton.Visibility == Visibility.Visible ? 80 : 40;
        WorkspaceIdentity.Width = wordmark ? Math.Max(112, railWidth - controls) : 56;
        ApplicationCommandHost.MinWidth = Math.Max(railWidth, 0);
        // Reserve non-client space even with a long, editable breadcrumb.
        SearchCaptionSlot.Margin = new Thickness(windowWidth >= 1050 ? 76 : 42, 0, 0, 0);
        var room = windowWidth - Math.Max(railWidth, 136) - 138;
        var wide = room >= 615 + 180 * (textScale - 1);
        BrowserSearchLabel.Visibility = wide ? Visibility.Visible : Visibility.Collapsed;
        BrowserSearchButton.MinWidth = wide ? Math.Clamp(room * .3, 186, 312) : 40;
        RefreshFolderButton.Visibility = room < 575 ? Visibility.Collapsed : Visibility.Visible;
    }
}
