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
        BrowserCommands.SizeChanged += BrowserCommands_SizeChanged;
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
        _captionHeader?.UpdateCaption(inset);
        // Keep one control in the leading slot for both compact modes.
        // The brand menu lives at the top of the drawer or the icon rail.
        ApplicationCommandHost.Width = welcome ? 160 : compact ? CompactRailWidth : railWidth;
        ApplicationMenuButton.Visibility = compact || IsStartupFailure ? Visibility.Collapsed : Visibility.Visible;
        ApplicationMenuButton.Margin = new Thickness(_currentPane == MainPane.Settings ? 13 : 9, 0, 0, 0);
        WorkspaceWordmark.Visibility = textScale <= 1.5 ? Visibility.Visible : Visibility.Collapsed;
        PaneButton.Width = compact ? 40 : 36;
        PaneButton.Margin = new Thickness(0, 0, compact ? (CompactRailWidth - PaneButton.Width) / 2 : 8, 0);
        if (_currentPane == MainPane.Browser) UpdateFileCaption(windowWidth, railWidth, textScale);
    }

    // The first artwork in the trailing toolbar is inset from its hit target.
    // Share its measured axis with the preview and address bar without putting the
    // list or its scrollbar in the measurement loop.
    private double WorkspaceDetailsWidth(double availableWidth)
    {
        var measured = BrowserCommands.ActualWidth > 0
            ? BrowserCommands.ActualWidth - SortBox.Padding.Left - 2 : 326;
        return Math.Clamp(Math.Round(measured), 276, Math.Clamp(availableWidth - 560, 276, 360));
    }

    private void BrowserCommands_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (_disposed || _currentPane != MainPane.Browser || args.PreviousSize.Width == args.NewSize.Width) return;
        if (WorkspacePreviewPanel.Visibility == Visibility.Visible) UpdateWorkspacePreviewFromLayout();
        UpdateFileCaption(Shell.ActualWidth, SidebarColumn.Width.Value, Math.Max(1, _browserTextSettings.TextScaleFactor));
    }

    private void UpdateFileCaption(double windowWidth, double railWidth, double textScale)
    {
        const double captionButtons = 3 * 46;
        var room = windowWidth - ApplicationCommandHost.Width - captionButtons;
        var content = windowWidth - railWidth - Workspace.Padding.Left - Workspace.Padding.Right;
        // Keep the address bar aligned with the details divider. In compact
        // windows give the recovered keycap space to the path and keep a real
        // drag target between it and the search command.
        var showShortcut = room >= 660 + 120 * (textScale - 1);
        BrowserSearchShortcut.Visibility = showShortcut ? Visibility.Visible : Visibility.Collapsed;
        BrowserSearchButton.Width = showShortcut ? 96 : 40;
        var rightLane = WorkspaceDetailsWidth(content) - captionButtons;
        var dragWidth = showShortcut ? Math.Max(48, rightLane - BrowserSearchButton.Width) : 56;
        SearchCaptionSlot.Margin = new Thickness(dragWidth - NavigationHeader.ColumnSpacing, 0, 0, 0);
        UpdateBrowserSearchLayout(textScale);
    }
}
