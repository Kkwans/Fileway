using Fileway.App.Controls;
using Fileway.App.MediaSurfaces;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Automation;
using Windows.Foundation;

namespace Fileway.App;

public sealed partial class MainPage
{
    private readonly HashSet<BrowserFileTypeFilter> _typeFilters = [];
    private readonly Dictionary<(AccountKey Account, string WirePath), BrowserFileTypeFilter[]> _directoryTypeFilters = [];
    private readonly Dictionary<InfoBar, (long Callback, int StatusRow)> _noticeLayouts = [];
    private Canvas? _compactNoticeLayer;
    private bool _observingCompactNoticeLayout;
    private bool _typeFiltersEdited;
    private PlayerSettingsWindow? _detailsPopup;
    private StackPanel? _typeFilterOptions;
    private StackPanel? _sortOptions;

    private bool _browserEnglish;
    private string BrowserText(string key) => Localization.T(key, _browserEnglish);

    private void LocalizeBrowserCommands()
    {
        void Describe(FrameworkElement control, string label, string tip)
        {
            AutomationProperties.SetName(control, BrowserText(label));
            ToolTipService.SetToolTip(control, tip);
        }

        NewButtonLabel.Text = BrowserText("新建");
        UploadFileButtonLabel.Text = BrowserText("上传");
        DownloadFileButtonLabel.Text = BrowserText("下载");
        Describe(NewButton, "新建", NewButtonLabel.Text);
        Describe(UploadFileButton, "上传文件", BrowserText("上传文件或文件夹"));
        Describe(DownloadFileButton, "下载", BrowserText("下载所选项目"));
        Describe(MoreBrowserActionsButton, "更多文件操作", BrowserText("更多文件操作"));
        NewFolderMenuItem.Text = BrowserText("文件夹");
        NewFileMenuItem.Text = BrowserText("空文件");
        ChooseUploadFileItem.Text = BrowserText("选择文件…");
        ChooseUploadFolderItem.Text = BrowserText("选择文件夹…");
        BrowserDetailsItem.Text = BrowserText("详细信息");
        LastResultsButton.Text = BrowserText("上次操作的完整结果");
        UpdateDownloadAvailability();

        Describe(BackButton, "返回", BrowserText("返回") + " (Alt+Left)");
        ForwardButton.Text = BrowserText("前进");
        AutomationProperties.SetName(ForwardButton, ForwardButton.Text);
        Describe(UpButton, "上一级", BrowserText("上一级") + " (Alt+Up)");
        Describe(RefreshFolderButton, "刷新目录", BrowserText("刷新") + " (F5)");
        Describe(EditPathButton, "编辑路径", BrowserText("编辑路径") + " (Ctrl+L)");
        Describe(PathEditSurface, "编辑路径", BrowserText("编辑路径") + " (Ctrl+L)");
        Describe(PathBox, "目录路径，按 Enter 导航，Esc 取消", BrowserText("Enter 导航，Esc 取消"));
        PathBox.PlaceholderText = BrowserText("输入目录路径");
        AutomationProperties.SetName(PathBreadcrumb, BrowserText("目录导航"));

        BrowserSearchText.Text = BrowserText("搜索文件");
        SearchBox.PlaceholderText = BrowserText("输入文件名筛选当前列表");
        LabelNameFilterClear();
        CloseBrowserSearchButton.Content = BrowserText("收起");
        Describe(CloseBrowserSearchButton, "关闭文件搜索", BrowserText("收起") + " (Esc)");
        SearchSubfoldersLabel.Text = BrowserText("搜索此处及子目录");
        Describe(SearchSubfoldersButton, "搜索此处及子目录", SearchSubfoldersLabel.Text + " (Enter)");
        ClearBrowserFiltersButton.Content = BrowserText("清除筛选");
        ClearBrowserNameFilterLabel.Text = BrowserText("清除");
        Describe(ClearBrowserNameFilterButton, "清除名称筛选", BrowserText("清除名称筛选"));
        UpdateActiveNameFilter();
        RetryLoadButton.Content = BrowserText("重新加载");
        UpdateBrowserSearch();
        if (_session is not null && EmptyState.Visibility == Visibility.Visible) UpdateBrowserEmptyState();
        UpdateSearchLabel();

        ListNameHeader.Text = BrowserText("名称");
        ListTypeHeader.Text = BrowserText("类型");
        ListSizeHeader.Text = BrowserText("大小");
        ListModifiedHeader.Text = BrowserText("修改时间");
        AutomationProperties.SetName(FileList, BrowserText("文件列表"));
        AutomationProperties.SetName(SortBox, BrowserText("文件排序"));
        AutomationProperties.SetName(TypeFilterBox, BrowserText("文件类型筛选，可多选"));
        AutomationProperties.SetName(ViewOptionsButton, BrowserText("文件布局"));
        SortTitle.Text = BrowserText("排序");
        TypeFilterTitle.Text = BrowserText("此目录 · 可多选");
        IconSizeTitle.Text = BrowserText("图标大小");
        foreach (var (choice, key) in _browserChoiceLabels)
            choice.Content = BrowserText(key);
        UpdateViewLabel();
        RefreshTypeFilterLabel();
        UpdateSortMenu();
        UpdateFileCommandLabels();
    }

    private void UpdateSearchLabel()
    {
        if (BrowserSearchPopup.IsOpen) SearchSubfoldersButton.IsEnabled = CanSearchSubfolders;
        var label = BrowserText(string.IsNullOrWhiteSpace(SearchBox.Text) ? "筛选与搜索文件" : "筛选与搜索文件（已筛选）");
        AutomationProperties.SetName(BrowserSearchButton, label);
        ToolTipService.SetToolTip(BrowserSearchButton, label + " (Ctrl+F)");
    }

    private void UpdateActiveNameFilter()
    {
        if (BrowserActiveNameFilter is null) return;
        var query = SearchBox.Text;
        bool active = BrowserReady && !string.IsNullOrWhiteSpace(query);
        BrowserActiveNameFilter.Visibility = active ? Visibility.Visible : Visibility.Collapsed;
        if (!active)
        {
            BrowserActiveNameFilterText.Text = BrowserActiveNameFilterCount.Text = "";
            ToolTipService.SetToolTip(BrowserActiveNameFilterText, null);
            return;
        }

        var culture = System.Globalization.CultureInfo.CurrentCulture;
        var caption = string.Format(culture, BrowserText("名称含“{0}”"), query);
        var count = string.Format(culture, BrowserText("已加载 {0:N0} 项 · 匹配 {1:N0} 项"), _items.Count, _rows.Count);
        if (BrowserActiveNameFilterText.Text != caption)
        {
            BrowserActiveNameFilterText.Text = caption;
            ToolTipService.SetToolTip(BrowserActiveNameFilterText, caption);
        }
        if (BrowserActiveNameFilterCount.Text != count) BrowserActiveNameFilterCount.Text = count;
    }

    private void ClearBrowserNameFilter_Click(object sender, RoutedEventArgs args)
    {
        if (!BrowserReady || string.IsNullOrWhiteSpace(SearchBox.Text)) return;
        // Focus a stable main-shell control before the focused strip collapses.
        // Do not open the popup or write the directory's independent type preference.
        BrowserSearchButton.Focus(FocusState.Keyboard);
        SearchBox.Text = "";
        ApplyFilter();
    }

    private void UpdateViewLabel()
    {
        var active = _browserPreferences.ViewMode switch
        {
            BrowserViewMode.Mosaic => MosaicViewItem,
            BrowserViewMode.CompactGrid => CompactGridViewItem,
            BrowserViewMode.WindowsIcons => WindowsIconsViewItem,
            BrowserViewMode.CompactList => CompactListViewItem,
            _ => DetailsViewItem,
        };
        ViewOptionsButton.Content = active.Content;
        AutomationProperties.SetHelpText(ViewOptionsButton, active.Content?.ToString() ?? "");
    }

    // Keep each original XAML label, not its previous translation. Changing
    // languages must not replace controls or disturb focus, tags and checks.
    private readonly List<(ToggleButton Choice, string Key)> _browserChoiceLabels = [];

    private void RegisterChoiceLabels(Panel panel)
    {
        foreach (var child in panel.Children)
            if (child is ToggleButton { Content: string label } choice) _browserChoiceLabels.Add((choice, label));
            else if (child is Panel nested) RegisterChoiceLabels(nested);
    }

    private void InitializePresentation()
    {
        BrowserBody.Children.Remove(DetailsPanel);
        DetailsPanel.Width = 420;
        DetailsPanel.Height = 480;
        DetailsPanel.MaxHeight = 560;
        DetailsPanel.Padding = new Thickness(20, 16, 20, 18);
        DetailsPanel.BorderThickness = new Thickness(0);
        Notice.IsOpen = false;
        Controls.FloatingNotice.Attach(LoginNotice, automatic: false);
        foreach (var bar in FeedbackLayout.Children.OfType<InfoBar>())
        {
            Controls.FloatingNotice.Attach(bar, automatic: false, survivesReparenting: true);
            var callback = bar.RegisterPropertyChangedCallback(InfoBar.IsOpenProperty, (_, _) =>
            {
                bar.Visibility = bar.IsOpen ? Visibility.Visible : Visibility.Collapsed;
                PlaceCompactNotice();
                if (!bar.IsOpen && (_pendingDownloadNotices.Count != 0 || _pendingDownloadError is not null ||
                    _pendingBatchDownloadNotices.Count != 0))
                    DispatcherQueue.TryEnqueue(RenderDownloadNotice);
            });
            _noticeLayouts.Add(bar, (callback, Grid.GetRow(bar)));
        }
        AttachChoices(ViewOptionsButton);
        _typeFilterOptions = (TypeFilterBox.Flyout as Flyout)?.Content as StackPanel;
        AttachChoices(TypeFilterBox);
        _sortOptions = (SortBox.Flyout as Flyout)?.Content as StackPanel;
        AttachChoices(SortBox);
        UpdateSortMenu();
    }

    private void AttachChoices(DropDownButton button)
    {
        if (button.Flyout is not Flyout { Content: FrameworkElement content } flyout) return;
        if (content is Panel choices) RegisterChoiceLabels(choices);
        content.Margin = new Thickness(0); content.MinWidth = 152; content.Width = double.NaN;
        flyout.Placement = FlyoutPlacementMode.BottomEdgeAlignedLeft;
        Controls.SurfaceStyles.Apply(flyout);
        flyout.Opening += (_, _) =>
        {
            if (content is Panel panel)
                foreach (var choice in panel.Children.OfType<ToggleButton>()) Controls.SurfaceStyles.Soften(choice, "ToggleButton", ActualTheme);
        };
    }

    private static void ConfigurePopupMaterial(FlyoutBase flyout) => Controls.SurfaceStyles.Attach(flyout);

    private bool ShowToast(InfoBar bar, string key, bool repeat = false)
    {
        if (_disposed) return false;
        var hasLayout = _noticeLayouts.TryGetValue(bar, out var layout);
        var refined = ReferenceEquals(bar, Notice) || ReferenceEquals(bar, ReceiptWarning) || ReferenceEquals(bar, LoginNotice);
        var message = refined && !string.IsNullOrWhiteSpace(bar.Message);
        var action = refined && (HasNoticeContent(bar.ActionButton) || HasNoticeContent(bar.Content));
        var routine = bar.Severity is InfoBarSeverity.Informational or InfoBarSeverity.Success;
        var keepOpen = refined && (!routine || message || action);
        // Transfer-progress and result queues retain their existing compact
        // actions, tooltip, lifetime and deduplication behavior.
        var compact = hasLayout && _compactNoticeLayer is not null &&
            (!refined || routine && !message && !action && CompactNoticeTitleFits(bar));
        if (compact && _noticeLayouts.Keys.Any(other =>
                other != bar && other.IsOpen && Controls.FloatingNotice.IsCompact(other) &&
                Controls.FloatingNotice.IsInteracting(other)))
        {
            bar.IsOpen = false;
            return false;
        }
        if (hasLayout)
        {
            if (compact && !refined)
            {
                AutomationProperties.SetHelpText(bar, bar.Message);
                ToolTipService.SetToolTip(bar, string.IsNullOrWhiteSpace(bar.Message) ? null : bar.Message);
                if (string.IsNullOrWhiteSpace(bar.Title)) bar.Title = bar.Message;
            }
            Panel destination = compact ? _compactNoticeLayer! : FeedbackLayout;
            if (bar.Parent is Panel parent && !ReferenceEquals(parent, destination))
            {
                parent.Children.Remove(bar);
                if (compact) bar.Template = (ControlTemplate)Resources[refined ? "RefinedCompactNoticeTemplate" : "CompactNoticeTemplate"];
                else bar.ClearValue(Control.TemplateProperty);
                destination.Children.Add(bar);
            }
            Grid.SetRow(bar, layout.StatusRow);
            bar.HorizontalAlignment = HorizontalAlignment.Left;
            bar.VerticalAlignment = compact ? VerticalAlignment.Top : VerticalAlignment.Stretch;
            bar.Margin = compact ? new Thickness(0) : new Thickness(16, 0, 16, 8);
            bar.MaxWidth = compact ? 400 : 580;
        }
        // Transfer snapshots refresh their bytes frequently. A dismissed toast
        // must not reappear on every tick; only a new task/stage opens it again.
        var shown = refined
            ? Controls.FloatingNotice.ShowRefined(bar, key, repeat, compact, keepOpen)
            : Controls.FloatingNotice.Show(bar, key, repeat, compact);
        if (shown && compact)
            foreach (var other in _noticeLayouts.Keys)
                if (other != bar && other.IsOpen && Controls.FloatingNotice.IsCompact(other))
                    other.IsOpen = false;
        if (hasLayout) PlaceCompactNotice();
        return shown;
    }

    private static bool HasNoticeContent(object? value) =>
        value is not null && value is not FrameworkElement { Visibility: Visibility.Collapsed };

    private bool CompactNoticeTitleFits(InfoBar bar)
    {
        if (_compactNoticeLayer is not { ActualWidth: >= 232, ActualHeight: > 0 } layer ||
            _applicationTitleBar is not { } titleBar || _browserTextSettings.TextScaleFactor > 1.15 ||
            string.IsNullOrWhiteSpace(bar.Title) || bar.Title.Contains('\n') || bar.Title.Contains('\r'))
            return false;
        var slot = titleBar.GetNoticeSlot(layer);
        // Budget against the minimum centered width, not today's wider slot:
        // border, padding, icon, text margins and a real 32-DIP close target.
        var titleRoom = Math.Min(232, slot.Width) - 84;
        if (titleRoom <= 0) return false;
        var text = new TextBlock
        {
            Text = bar.Title,
            FontFamily = bar.FontFamily,
            FontSize = 13,
            FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
            TextWrapping = TextWrapping.NoWrap,
        };
        text.Measure(new Size(double.PositiveInfinity, double.PositiveInfinity));
        return text.DesiredSize.Width <= titleRoom && text.DesiredSize.Height <= 26;
    }

    private void CompactNoticeLayoutUpdated(object? sender, object args) => PlaceCompactNotice();

    private void PlaceCompactNotice()
    {
        if (_disposed || _compactNoticeLayer is not { } layer || _applicationTitleBar is not { } titleBar) return;
        var notice = layer.Children.OfType<InfoBar>().LastOrDefault(bar => bar.IsOpen);
        var observe = notice is not null;
        if (observe != _observingCompactNoticeLayout)
        {
            if (observe) layer.LayoutUpdated += CompactNoticeLayoutUpdated;
            else layer.LayoutUpdated -= CompactNoticeLayoutUpdated;
            _observingCompactNoticeLayout = observe;
        }
        titleBar.SetNoticeRegion(notice);
        if (notice is null || layer.ActualWidth <= 24 || layer.ActualHeight <= 0) return;

        var slot = titleBar.GetNoticeSlot(layer);
        var windowCenter = layer.ActualWidth / 2;
        var centeredWidth = 2 * Math.Min(windowCenter - slot.Left, slot.Right - windowCenter);
        var maxWidth = Math.Min(slot.Width, Math.Clamp(centeredWidth, 232, 300));
        if (notice.MaxWidth != maxWidth) notice.MaxWidth = maxWidth;
        notice.Measure(new Size(double.PositiveInfinity, double.PositiveInfinity));
        var size = notice.DesiredSize;
        var center = Math.Clamp(windowCenter, slot.Left + maxWidth / 2, slot.Left + (slot.Width - maxWidth / 2));
        var position = new Point(center - size.Width / 2, slot.Top + Math.Max(0, (slot.Height - size.Height) / 2));
        if (Canvas.GetLeft(notice) != position.X) Canvas.SetLeft(notice, position.X);
        if (Canvas.GetTop(notice) != position.Y) Canvas.SetTop(notice, position.Y);
    }

    private static void ResetToast(InfoBar bar) => Controls.FloatingNotice.Reset(bar);

    private void DisposePresentation()
    {
        CloseCinema();
        _detailsPopup?.Dispose(); _detailsPopup = null;

        if (_compactNoticeLayer is { } layer && _observingCompactNoticeLayout)
            layer.LayoutUpdated -= CompactNoticeLayoutUpdated;
        _applicationTitleBar?.SetNoticeRegion(null);
        Controls.FloatingNotice.Detach(LoginNotice);
        foreach (var (bar, layout) in _noticeLayouts)
        {
            bar.UnregisterPropertyChangedCallback(InfoBar.IsOpenProperty, layout.Callback);
            Controls.FloatingNotice.Detach(bar);
            _compactNoticeLayer?.Children.Remove(bar);
        }
        _compactNoticeLayer = null;
        _observingCompactNoticeLayout = false;
        _noticeLayouts.Clear();
    }

    private void TypeFilter_Click(object sender, RoutedEventArgs args)
    {
        if (_applyingPreferences || !BrowserReady || sender is not ToggleButton { Tag: string tag } item ||
            !Enum.TryParse<BrowserFileTypeFilter>(tag, out var value) || !Enum.IsDefined(value)) return;
        if (value == BrowserFileTypeFilter.All) _typeFilters.Clear();
        else if (item.IsChecked == true) _typeFilters.Add(value);
        else _typeFilters.Remove(value);
        CommitTypeFilters();
    }

    private void ClearBrowserFilters_Click(object sender, RoutedEventArgs args)
    {
        if (!BrowserReady || LoadingRing.IsActive || _loadStateTitle is not null ||
            _rows.Count > 0 || _items.Count == 0) return;
        SearchBox.Text = "";
        if (_typeFilters.Count > 0)
        {
            _typeFilters.Clear();
            CommitTypeFilters();
        }
        else ApplyFilter();
        ActiveFiles.Focus(FocusState.Keyboard);
    }

    private void CommitTypeFilters()
    {
        _pendingVisit = null;
        _typeFiltersEdited = true;
        ++_preferenceRevision;
        _browserPreferences = _browserPreferences.WithTypeFilters(_typeFilters);
        if (_directory is { } directory)
        {
            var key = (directory.Account, directory.WirePath);
            if (_directoryTypeFilters.Count >= 128 && !_directoryTypeFilters.ContainsKey(key))
                _directoryTypeFilters.Remove(_directoryTypeFilters.Keys.First());
            _directoryTypeFilters[key] = _typeFilters.ToArray();
        }
        UpdateTypeFilterMenu(); ApplyFilter(); QueuePreferenceSave();
    }

    private void RestoreDirectoryTypeFilters(RemoteResourceRef directory)
    {
        _typeFiltersEdited = _directoryTypeFilters.TryGetValue((directory.Account, directory.WirePath), out var filters);
        _typeFilters.Clear();
        if (filters is not null) _typeFilters.UnionWith(filters);
    }

    private void UpdateTypeFilterMenu()
    {
        if (!_typeFiltersEdited)
        {
            _typeFilters.Clear();
            _typeFilters.UnionWith(_browserPreferences.TypeFilters);
        }
        else
        {
            // A later view/sort save must include the same directory filters shown on screen.
            _browserPreferences = _browserPreferences.WithTypeFilters(_typeFilters);
        }
        RefreshTypeFilterLabel();
    }

    private void RefreshTypeFilterLabel()
    {
        if (_typeFilterOptions is not { } panel) return;
        var labels = new List<string>();
        foreach (var item in panel.Children.OfType<ToggleButton>())
        {
            if (item.Tag is not string tag || !Enum.TryParse<BrowserFileTypeFilter>(tag, out var value)) continue;
            item.IsChecked = value == BrowserFileTypeFilter.All ? _typeFilters.Count == 0 : _typeFilters.Contains(value);
            item.ContentTemplate = item.IsChecked == true ? (DataTemplate)Resources["CheckedBrowserTypeLabel"] : null;
            AutomationProperties.SetName(item, item.Content?.ToString() ?? "");
            if (value != BrowserFileTypeFilter.All && item.IsChecked == true) labels.Add(item.Content?.ToString() ?? "");
        }
        TypeFilterBox.Content = labels.Count switch
        {
            0 => BrowserText("全部类型"),
            1 => labels[0],
            _ => _browserEnglish ? $"{labels.Count} types" : $"{labels.Count} 种类型",
        };
        var tip = labels.Count == 0 ? BrowserText("显示全部类型，可多选") : string.Join(_browserEnglish ? ", " : "、", labels);
        ToolTipService.SetToolTip(TypeFilterBox, tip);
        AutomationProperties.SetHelpText(TypeFilterBox, tip);
    }

    private bool MatchesTypeFilters(RemoteFile file) => _typeFilters.Count == 0 || _typeFilters.Any(type => FileRow.MatchesType(file, type));

    private void PresentationSettings_Click(object sender, RoutedEventArgs args)
    {
        Settings_Click(sender, args);
        SettingsPane.ShowAppearance();
    }
}
