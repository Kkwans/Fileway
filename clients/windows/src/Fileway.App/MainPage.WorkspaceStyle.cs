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

    private void PresentPageHeader()
    {
        if (_applicationTitleBar is not { } bar) return;
        var next = CurrentPageHeader();
        if (!ReferenceEquals(_captionHeader, next))
        {
            if (_captionHeader is not null) _captionLayout.Children.Remove(_captionHeader);
            _captionHeader = next;
            next?.MoveToCaption(_captionLayout);
        }
        bar.SetPageActions(next?.ActionRegion,
            NavigationHeader.Visibility == Visibility.Visible ? _navigationRegions : null);
    }

    // Reuse the original controls and command handlers. Only the interactive
    // islands participate in hit testing. Empty caption space stays draggable.
    private void AttachWorkspaceNavigation(WindowTitleBar bar)
    {
        Shell.Children.Remove(NavigationHeader);
        _captionLayout.Children.Add(NavigationHeader);
        _navigationRegions = [NavigationCommands, PathLocationHost, BrowserSearchButton];
        bar.SetBrowserMenu(_captionLayout, [PaneButton, ApplicationMenuButton]);
        ApplyFileStyle();
        UpdateSidebarLayout();
        UpdateApplicationMenus();
    }

    private void RefreshCaptionNavigation(bool browser)
    {
        NavigationHeader.Visibility = browser && _currentPane == MainPane.Browser
            ? Visibility.Visible : Visibility.Collapsed;
        PresentPageHeader();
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
        ContentBackdrop.Visibility = _currentPane == MainPane.Settings ? Visibility.Collapsed : Visibility.Visible;
        var compact = !welcome && _currentPane != MainPane.Settings && rail < 178;
        var textScale = Math.Max(1, _browserTextSettings.TextScaleFactor);
        _captionHeader?.UpdateCaption(inset, textScale);
        var wordmark = !compact && textScale <= 1.2;
        WorkspaceWordmark.Visibility = wordmark ? Visibility.Visible : Visibility.Collapsed;
        ApplicationMenuChevron.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        // Keep navigation in the leading column on every page. The overlay
        // drawer gives its space back to the body, not to the caption.
        ApplicationCommandHost.Width = welcome ? 160 : compact ? Math.Max(72, railWidth) : railWidth;
        ApplicationMenuButton.Margin = compact ? new Thickness(0) : new Thickness(10, 0, 0, 0);
        ApplicationMenuButton.Padding = new Thickness(compact ? 4 : 8, 0, compact ? 4 : 8, 0);
        PaneButton.Width = compact ? 32 : 36;
        PaneButton.Margin = compact ? new Thickness(0) : new Thickness(0, 0, 8, 0);
        // Reserve non-client space even with a long, editable breadcrumb.
        SearchCaptionSlot.Margin = new Thickness(windowWidth >= 1050 ? 76 : 42, 0, 0, 0);
        var room = windowWidth - ApplicationCommandHost.Width - 138;
        var wide = room >= 615 + 180 * (textScale - 1);
        BrowserSearchLabel.Visibility = wide ? Visibility.Visible : Visibility.Collapsed;
        BrowserSearchButton.Width = wide ? Math.Clamp(room * .3, 186, 312) : 40;
        RefreshFolderButton.Visibility = room < 575 ? Visibility.Collapsed : Visibility.Visible;
    }
}
