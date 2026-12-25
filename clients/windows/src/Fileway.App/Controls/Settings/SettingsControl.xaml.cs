using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls.Settings;

internal readonly record struct SettingsAccess(
    bool Connected, bool Connecting, bool CanOpenConnection, bool HasStorage, bool CanCache,
    bool CanConfigure, bool CanManageUsers, bool CanManageShares);

public sealed partial class SettingsControl : UserControl
{
    internal FwPageHeader CaptionHeader => SettingsHeader;
    private bool _loading;
    private int _lastTab;
    private SettingsAccess? _access;
    private string? _backLabel;
    private bool _popupMaterialFallback;
    private readonly Windows.UI.ViewManagement.UISettings _textSettings = new();
    private (bool TwoColumns, bool StackedRows, double ControlWidth)? _layoutState;

    public event EventHandler? CloseRequested;
    internal event EventHandler? OpenConnectionRequested;
    public event EventHandler? OpenWithRequested;
    public event EventHandler? StorageRequested;
    public event EventHandler? CacheGalleryRequested;
    public event EventHandler? ServerToolsRequested;
    public event EventHandler? ServerSettingsRequested;
    public event EventHandler? ServerUsersRequested;
    public event EventHandler? ServerSharesRequested;
    public event EventHandler? LocalServerRequested;
    public event EventHandler? AboutRequested;
    public event EventHandler<ElementTheme>? ThemeRequested;
    public event EventHandler<bool>? TrayRequested;
    internal event EventHandler<PopupMaterial>? PopupMaterialRequested;

    public SettingsControl()
    {
        InitializeComponent();
        SettingsHeader.BodyHost = CaptionHost;
        ActualThemeChanged += (_, _) =>
        {
            if (LightPreview.Content != null) UpdatePreviews();
        };
        Tint.ColorChanged += (_, args) => { if (!_loading) Save(() => PresentationPreferences.ShellTint = args.NewColor); };
        ReduceMotion.Toggled += (_, _) => { if (!_loading) Save(() => PresentationPreferences.ReduceMotion = ReduceMotion.IsOn); };
        LineNumbers.Toggled += (_, _) => { if (!_loading) Save(() => PresentationPreferences.CodeLineNumbers = LineNumbers.IsOn); };
        ThumbnailSlider.ValueChanged += (_, args) =>
        {
            ThumbnailValue.Text = $"{(int)args.NewValue} DIP";
            if (!_loading) Save(() => PresentationPreferences.ImageThumbnailHeight = (int)args.NewValue);
        };
        MaterialBox.SelectionChanged += (_, _) =>
        {
            if (_loading) return;
            Save(() => PresentationPreferences.ShellMaterial = MaterialBox.SelectedIndex);
            UpdateTint();
            ToneBox.IsEnabled = MaterialBox.SelectedIndex == 0;
        };
        ToneBox.SelectionChanged += (_, _) =>
        {
            if (_loading) return;
            Save(() => PresentationPreferences.ShellTone = ToneBox.SelectedIndex);
            UpdateTint();
        };
        PopupMaterialBox.SelectionChanged += (_, _) =>
        {
            if (_loading || PopupMaterialBox.SelectedIndex < 0) return;
            PopupMaterialError.IsOpen = false;
            PopupMaterialRequested?.Invoke(this, (PopupMaterial)PopupMaterialBox.SelectedIndex);
            RefreshPopupMaterialFallback();
        };
        Loaded += (_, _) =>
        {
            PopupMaterials.Changed += RefreshPopupMaterialFallback;
            _textSettings.TextScaleFactorChanged += SettingsTextScaleChanged;
            RefreshPopupMaterialFallback();
            UpdateLayoutForWidth(CaptionHost.ActualWidth, _textSettings.TextScaleFactor);
        };
        Unloaded += (_, _) =>
        {
            PopupMaterials.Changed -= RefreshPopupMaterialFallback;
            _textSettings.TextScaleFactorChanged -= SettingsTextScaleChanged;
        };
        TraySwitch.Toggled += (_, _) =>
        {
            if (_loading) return;
            TrayRequested?.Invoke(this, TraySwitch.IsOn);
        };
        ToastSlider.ValueChanged += (_, args) =>
        {
            ToastValue.Text = $"{(int)args.NewValue} 秒";
            if (_loading) return;
            Save(() => PresentationPreferences.ToastSeconds = (int)args.NewValue);
        };
        ControlsSlider.ValueChanged += (_, args) =>
        {
            ControlsValue.Text = $"{(int)args.NewValue} 秒";
            if (_loading) return;
            Save(() => PresentationPreferences.ControlsHideSeconds = (int)args.NewValue);
        };
        RememberPlayerSwitch.Toggled += (_, _) =>
        {
            if (_loading) return;
            Save(() => PresentationPreferences.RememberPlayerSize = RememberPlayerSwitch.IsOn);
        };
    }

    internal void Initialize(ElementTheme theme, bool closeToTray, PopupMaterial popupMaterial)
    {
        LightPreview.Content ??= Preview(ElementTheme.Light);
        DarkPreview.Content ??= Preview(ElementTheme.Dark);
        SystemPreview.Content ??= Preview(ElementTheme.Default);
        SetThemeChoice(theme);
        _loading = true;
        ReadPresentationSettings();
        PopupMaterialBox.SelectedIndex = (int)popupMaterial;
        PopupMaterialError.IsOpen = false;
        TraySwitch.IsOn = closeToTray;
        FindPreference.Text = "";
        UpdateSections();
        _loading = false;
        RefreshPopupMaterialFallback();
    }

    internal void SetThemeChoice(ElementTheme theme)
    {
        var choice = theme switch { ElementTheme.Light => LightChoice, ElementTheme.Dark => DarkChoice, _ => SystemChoice };
        var wasLoading = _loading;
        _loading = true;
        try { choice.IsChecked = true; }
        finally { _loading = wasLoading; }
        UpdatePreviews();
    }

    private void ReadPresentationSettings()
    {
        Tint.Color = PresentationPreferences.ShellTint;
        ThumbnailSlider.Value = PresentationPreferences.ImageThumbnailHeight;
        ThumbnailValue.Text = $"{(int)ThumbnailSlider.Value} DIP";
        LineNumbers.IsOn = PresentationPreferences.CodeLineNumbers;
        ReduceMotion.IsOn = PresentationPreferences.ReduceMotion;
        MaterialBox.SelectedIndex = PresentationPreferences.ShellMaterial;
        ToneBox.SelectedIndex = PresentationPreferences.ShellTone;
        UpdateTint();
        ToastSlider.Value = PresentationPreferences.ToastSeconds;
        ControlsSlider.Value = PresentationPreferences.ControlsHideSeconds;
        ToastValue.Text = $"{(int)ToastSlider.Value} 秒";
        ControlsValue.Text = $"{(int)ControlsSlider.Value} 秒";
        RememberPlayerSwitch.IsOn = PresentationPreferences.RememberPlayerSize;
    }

    internal void SetCloseBehavior(bool closeToTray, bool available)
    {
        if (TraySwitch.IsEnabled != available)
        {
            var wasFocused = XamlRoot is { } root &&
                ReferenceEquals(Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(root), TraySwitch);
            TraySwitch.IsEnabled = available;
            UpdateSections(resetScroll: false);
            if (wasFocused && !available && TrayRow.Visibility == Visibility.Collapsed && Visibility == Visibility.Visible)
                FindPreference.Focus(FocusState.Keyboard);
            string hint = available ? "" : "系统托盘当前不可用，关闭窗口将退出应用。";
            AutomationProperties.SetHelpText(TraySwitch, hint);
            ToolTipService.SetToolTip(TraySwitch, available ? null : hint);
        }
        if (TraySwitch.IsOn == closeToTray) return;
        var wasLoading = _loading;
        _loading = true;
        try { TraySwitch.IsOn = closeToTray; }
        finally { _loading = wasLoading; }
    }

    internal void ShowPopupMaterialSaveError(PopupMaterial currentMaterial)
    {
        var wasLoading = _loading;
        _loading = true;
        try { PopupMaterialBox.SelectedIndex = (int)currentMaterial; }
        finally { _loading = wasLoading; }
        PopupMaterialError.IsOpen = true;
        RefreshPopupMaterialFallback();
    }

    private void RefreshPopupMaterialFallback()
    {
        var usesFallback = PopupMaterialBox.SelectedIndex >= 0
            && PopupMaterialBox.SelectedIndex != (int)PopupMaterial.Solid
            && PopupMaterials.Effective == PopupMaterial.Solid;
        var visibility = usesFallback ? Visibility.Visible : Visibility.Collapsed;
        var explanation = usesFallback
            ? $"{PopupMaterials.FallbackReason ?? "系统正在限制透明效果"}。菜单和播放器面板暂用实色，条件恢复后自动使用所选材质。"
            : "";
        if (_popupMaterialFallback == usesFallback && PopupMaterialFallback.Text == explanation) return;
        _popupMaterialFallback = usesFallback;
        PopupMaterialFallback.Visibility = visibility;
        PopupMaterialFallback.Text = explanation;
        UpdateMaterialHintVisibility();
        ToolTipService.SetToolTip(PopupMaterialFallback, usesFallback ? explanation : null);
        AutomationProperties.SetHelpText(PopupMaterialBox, usesFallback ? explanation : "");
        if (usesFallback)
            FrameworkElementAutomationPeer.FromElement(PopupMaterialFallback)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
    }

    internal bool FocusServerUsers() => ServerUsersButton.Visibility == Visibility.Visible && ServerUsersButton.Focus(FocusState.Keyboard);

    internal void Context(SettingsAccess access, string backLabel)
    {
        if (_access == access && _backLabel == backLabel) return;
        _access = access;
        _backLabel = backLabel;
        LeaveSettings.Content = backLabel;
        ToolTipService.SetToolTip(LeaveSettings, "离开设置，" + backLabel);
        AutomationProperties.SetName(LeaveSettings, "离开设置，" + backLabel);

        var current = access.Connected && !access.Connecting;
        var storage = current && access.HasStorage;
        var gallery = current && access.CanCache;
        int tools = (storage ? 1 : 0) + (access.CanConfigure ? 1 : 0)
            + (access.CanManageUsers ? 1 : 0) + (access.CanManageShares ? 1 : 0);
        var open = !current && !access.Connecting && access.CanOpenConnection;
        var focused = XamlRoot is { } root ? Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(root) as Button : null;
        var restoreFocus = false;
        void Available(Button button, bool allowed)
        {
            if (focused == button && !allowed) restoreFocus = true;
            button.IsEnabled = allowed;
        }

        Available(OpenConnection, open);
        Available(ServerToolsButton, storage);
        Available(Gallery, gallery);
        Available(ServerSettingsButton, current && access.CanConfigure);
        Available(ServerUsersButton, current && access.CanManageUsers);
        Available(ServerSharesButton, current && access.CanManageShares);

        GalleryHint.Text = current ? "当前账号或服务器不支持缓存图库。" : "缓存图库需要连接有下载权限的账号。";
        ToolTipService.SetToolTip(Gallery, gallery ? "管理本机缓存缩略图" : null);
        (ConnectionHeading.Text, ConnectionExplanation.Text) = access.Connecting
            ? ("正在连接服务器", "")
            : current
                ? tools > 0
                    ? ("已连接服务器", "")
                    : ("已连接服务器", "当前账号没有可用的管理工具。")
                : open
                    ? ("尚未连接服务器", "连接后可在这里管理存储、用户与分享。")
                    : ("连接服务暂不可用", "请返回连接页查看连接状态。");
        Show(ConnectionExplanation, ConnectionExplanation.Text.Length != 0);
        UpdateSections(resetScroll: false);
        if (restoreFocus && Visibility == Visibility.Visible)
        {
            if (string.IsNullOrWhiteSpace(FindPreference.Text)) FocusBackButton();
            else FindPreference.Focus(FocusState.Keyboard);
        }
    }

    internal void FocusBackButton() => LeaveSettings.Focus(FocusState.Keyboard);

    internal void ClearAccess()
    {
        if (_access is not null) Context(default, _backLabel ?? string.Empty);
    }

    private void OpenConnection_Click(object sender, RoutedEventArgs args)
    {
        if (OpenConnection.IsEnabled) OpenConnectionRequested?.Invoke(this, EventArgs.Empty);
    }

    private void Save(Action update)
    {
        try { update(); PopupMaterialError.IsOpen = false; }
        catch (Exception)
        {
            _loading = true;
            try { ReadPresentationSettings(); }
            finally { _loading = false; }
            PopupMaterialError.IsOpen = true;
        }
    }

    internal bool FocusSearch()
    {
        if (!FindPreference.Focus(FocusState.Keyboard)) return false;
        FindPreference.SelectAll();
        return true;
    }

    internal void ShowAppearance()
    {
        FindPreference.Text = "";
        _lastTab = 0;
        UpdateSections();
    }

    private void Tab_Click(object sender, RoutedEventArgs args)
    {
        _lastTab = ReferenceEquals(sender, AppearanceTab) ? 0 : ReferenceEquals(sender, BrowseMediaTab) ? 1 : 2;
        FindPreference.Text = "";
        UpdateSections();
        var active = _lastTab switch { 0 => Section0, 1 => Section1, _ => Section2 };
        PaneMotion.Reveal(active, compact: true);
    }

    private Viewbox Preview(ElementTheme theme)
    {
        var template = (DataTemplate)Resources["AppearanceSample"];
        Grid Sample(ElementTheme requested)
        {
            var sample = (Grid)template.LoadContent();
            sample.RequestedTheme = requested;
            return sample;
        }

        var scene = Sample(theme == ElementTheme.Default ? ElementTheme.Light : theme);
        var layers = new Grid { Width = scene.Width, Height = scene.Height, CornerRadius = new CornerRadius(8) };
        layers.Children.Add(scene);
        if (theme == ElementTheme.Default)
        {
            var split = scene.ColumnDefinitions[0].Width.Value;
            var dark = Sample(ElementTheme.Dark);
            dark.Clip = new Microsoft.UI.Xaml.Media.RectangleGeometry
            {
                Rect = new Windows.Foundation.Rect(split, 0, scene.Width - split, scene.Height),
            };
            layers.Children.Add(dark);
        }

        return new Viewbox
        {
            Child = layers,
            Stretch = Microsoft.UI.Xaml.Media.Stretch.Uniform,
            IsHitTestVisible = false,
        };
    }

    private void Preview_Click(object sender, RoutedEventArgs args)
    {
        if (sender is Button button) (button.Tag switch { "1" => LightChoice, "2" => DarkChoice, _ => SystemChoice }).IsChecked = true;
    }

    private void ThemeChoice_Checked(object sender, RoutedEventArgs args)
    {
        if (_loading || sender is not RadioButton { Tag: string key }) return;
        ThemeRequested?.Invoke(this, key switch { "1" => ElementTheme.Light, "2" => ElementTheme.Dark, _ => ElementTheme.Default });
        UpdatePreviews();
    }

    private void UpdatePreviews()
    {
        foreach (var (choice, preview) in new[] { (LightChoice, LightPreview), (DarkChoice, DarkPreview), (SystemChoice, SystemPreview) })
        {
            choice.FontWeight = choice.IsChecked == true ? Microsoft.UI.Text.FontWeights.Bold : Microsoft.UI.Text.FontWeights.Normal;
            preview.BorderThickness = new Thickness(2);
            preview.BorderBrush = ThemePalette.Brush(choice.IsChecked == true ? "FwPrimaryButtonBackgroundBrush" : "FwStrokeBrush", ActualTheme);
        }
    }

    private void UpdateTint()
    {
        var focused = XamlRoot is { } root ? Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(root) as DependencyObject : null;
        ToneBox.IsEnabled = MaterialBox.SelectedIndex == 0;
        if (!_loading)
        {
            UpdateSections(resetScroll: false);
            RestoreHiddenFocus(focused);
        }
    }

    private bool HasCustomTint => ToneBox.IsEnabled && ToneBox.SelectedIndex == 3;

    private void RestoreHiddenFocus(DependencyObject? focused)
    {
        for (var node = focused; node is not null && node != this; node = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(node))
        {
            if (node != ToneRow && node != Tint) continue;
            if (node is UIElement { Visibility: Visibility.Collapsed } &&
                !string.IsNullOrWhiteSpace(FindPreference.Text) && Visibility == Visibility.Visible)
                FindPreference.Focus(FocusState.Keyboard);
            return;
        }
    }

    private void UpdateMaterialHintVisibility() =>
        Show(MaterialHint, _popupMaterialFallback && PopupMaterialRow.Visibility == Visibility.Visible);

    private void FindPreference_Changed(object sender, TextChangedEventArgs args)
    {
        if (!_loading) UpdateSections();
    }

    private sealed record SearchRow(int Tab, FrameworkElement Row, string Terms, Button? Gate = null);

    private SearchRow[]? _searchRows;

    private SearchRow[] SearchRows() => _searchRows ??=
    [
        new(0, ThemeGallery, $"主题 {LightChoice.Content} {DarkChoice.Content} {SystemChoice.Content}"),
        Setting(0, MaterialRow, $"窗口与材质 任意底色 {ChoiceNames(MaterialBox)}"),
        Setting(0, ToneRow, $"窗口与材质 自定义色 自动取色 {ChoiceNames(ToneBox)}"),
        new(0, Tint, "自定义窗口底色 自定义取色 颜色选择器"),
        Setting(0, PopupMaterialRow, $"窗口与材质 菜单材质 实时模糊 柔和模糊 透明 {ChoiceNames(PopupMaterialBox)}"),
        Setting(0, TrayRow, $"交互 系统托盘 {TraySwitch.OnContent} {TraySwitch.OffContent}"),
        Setting(0, ToastRow, "交互 提示 通知"),
        Setting(0, MotionRow, "交互 动效 动画"),
        Setting(1, LineNumberRow, "文档 代码预览 行号"),
        Action(1, FileOpenSettings, "文档 预览应用 外部打开"),
        Action(1, LocalCache, "缓存占用 磁盘缓存 默认下载目录 自动续传"),
        Action(1, Gallery, "本机缩略图", restricted: true),
        Setting(1, PlayerSizeRow, "播放器 再次打开视频保留上次窗口大小 记住上次窗口大小"),
        Setting(1, PlaybackTimeoutRow, "播放器 自动隐藏"),
        Setting(1, ThumbnailRow, "图片查看器 缩略图高度"),
        new(2, ConnectionCard, $"{OpenConnection.Content} 连接服务器", OpenConnection),
        Action(2, ServerToolsButton, "容量分析 重复文件 服务器存储", restricted: true),
        Action(2, ServerUsersButton, "访问范围 权限", restricted: true),
        Action(2, ServerSettingsButton, "服务器管理 服务器设置 服务端设置 全局策略", restricted: true),
        Action(2, ServerSharesButton, "分享 链接 到期 撤销", restricted: true),
        Action(2, LocalService, "本地服务器 共享目录 自启 局域网 部署"),
        Action(2, AppInfo, "版本 构建 更新 开源许可 关于"),
    ];

    private static SearchRow Setting(int tab, Grid row, string aliases) =>
        new(tab, row, $"{row.Children.OfType<TextBlock>().FirstOrDefault()?.Text} {aliases}");

    private static string ChoiceNames(ComboBox box) => string.Join(" ", box.Items.OfType<ComboBoxItem>().Select(item => item.Content));

    private static SearchRow Action(int tab, Button row, string aliases, bool restricted = false) =>
        new(tab, row, $"{AutomationProperties.GetName(row)} {aliases}", restricted ? row : null);

    private static void Show(FrameworkElement element, bool visible)
    {
        var state = visible ? Visibility.Visible : Visibility.Collapsed;
        if (element.Visibility != state) element.Visibility = state;
    }

    private void UpdateSections(bool resetScroll = true)
    {
        if (Section2 == null) return;
        var sections = new[] { Section0, Section1, Section2 };
        var query = FindPreference.Text.Trim();
        bool searching = query.Length != 0;

        AppearanceTab.IsChecked = !searching && _lastTab == 0;
        BrowseMediaTab.IsChecked = !searching && _lastTab == 1;
        SystemTab.IsChecked = !searching && _lastTab == 2;
        SettingsHeader.Title = searching ? "设置搜索" : "设置";

        var words = query.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        var tabMatched = new bool[sections.Length];
        bool AnyVisible(params FrameworkElement[] elements) => elements.Any(e => e.Visibility == Visibility.Visible);

        foreach (var item in SearchRows())
        {
            var matchesQuery = searching && words.All(word => item.Terms.Contains(word, StringComparison.CurrentCultureIgnoreCase));
            var available = item.Gate is null || item.Gate.IsEnabled;
            var visible = searching
                ? available && matchesQuery &&
                    (item.Row != ToneRow || ToneBox.IsEnabled) &&
                    (item.Row != TrayRow || TraySwitch.IsEnabled) &&
                    (item.Row != Tint || HasCustomTint)
                : (available || item.Row == ConnectionCard) && (item.Row != Tint || HasCustomTint);
            Show(item.Row, visible);
            tabMatched[item.Tab] |= visible;
        }

        Show(TintSearchHeading, searching && Tint.Visibility == Visibility.Visible);
        Show(OpenConnection, OpenConnection.IsEnabled);
        Show(GalleryHint, !searching && !Gallery.IsEnabled);
        UpdateMaterialHintVisibility();

        // Hide empty cards during search so nothing looks broken or sparse.
        Show(ThemeCard, ThemeGallery.Visibility == Visibility.Visible);
        Show(MaterialCard, AnyVisible(MaterialRow, ToneRow, Tint, PopupMaterialRow));
        Show(InteractionCard, AnyVisible(TrayRow, ToastRow, MotionRow));
        Show(FilesCacheCard, AnyVisible(LineNumberRow, FileOpenSettings, LocalCache, Gallery));
        Show(MediaCard, AnyVisible(PlayerSizeRow, PlaybackTimeoutRow, ThumbnailRow));
        Show(ServerAdminLinks, AnyVisible(ServerToolsButton, ServerUsersButton, ServerSettingsButton, ServerSharesButton));
        Show(SystemLinksGrid, AnyVisible(LocalService, AppInfo));

        for (int i = 0; i < sections.Length; i++)
            Show(sections[i], searching ? tabMatched[i] : i == _lastTab);
        Show(NoSettings, searching && !tabMatched.Any(x => x));
        if (resetScroll) Body.ChangeView(null, 0, null, true);
    }

    private void SettingsTextScaleChanged(Windows.UI.ViewManagement.UISettings sender, object args) =>
        DispatcherQueue.TryEnqueue(() =>
        {
            if (IsLoaded) UpdateLayoutForWidth(CaptionHost.ActualWidth, _textSettings.TextScaleFactor);
        });

    private void SettingsRoot_SizeChanged(object sender, SizeChangedEventArgs args) =>
        UpdateLayoutForWidth(args.NewSize.Width, _textSettings.TextScaleFactor);

    private void UpdateLayoutForWidth(double width, double textScale)
    {
        if (width <= 0 || AppearanceColumns is null || ThumbnailRowValueLane is null) return;
        var twoColumns = width >= 840 && textScale <= 1.25;
        var stackedRows = width < 480 || textScale > 1.3;
        var controlWidth = stackedRows ? 0d : width < 1020 ? 176d : 196d;
        if (_layoutState == (twoColumns, stackedRows, controlWidth)) return;
        _layoutState = (twoColumns, stackedRows, controlWidth);

        SettingsSearch.Width = width < 640 ? 168 : 220;

        void ArrangeColumns(Grid grid, ColumnDefinition secondCol, FrameworkElement first, FrameworkElement second, double rowGap)
        {
            secondCol.Width = twoColumns ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
            Grid.SetColumn(second, twoColumns ? 1 : 0);
            Grid.SetRow(second, twoColumns ? 0 : 1);
            Grid.SetColumnSpan(first, twoColumns ? 1 : 2);
            Grid.SetColumnSpan(second, twoColumns ? 1 : 2);
            grid.RowSpacing = twoColumns ? 0 : rowGap;
        }

        ArrangeColumns(AppearanceColumns, AppearanceSecondCol, MaterialCard, InteractionCard, 14);
        ArrangeColumns(BrowseMediaColumns, BrowseMediaSecondCol, FilesCacheCard, MediaCard, 14);
        ArrangeColumns(SystemLinksGrid, SystemLinksSecondCol, LocalService, AppInfo, 12);

        foreach (var (row, value) in new (Grid Row, FrameworkElement Value)[]
        {
            (MaterialRow, MaterialBox), (ToneRow, ToneBox), (PopupMaterialRow, PopupMaterialBox),
            (TrayRow, TraySwitch), (MotionRow, ReduceMotion), (LineNumberRow, LineNumbers),
            (PlayerSizeRow, RememberPlayerSwitch), (ToastRow, ToastRowValueLane),
            (PlaybackTimeoutRow, PlaybackTimeoutRowValueLane), (ThumbnailRow, ThumbnailRowValueLane),
        })
        {
            var below = stackedRows && value is not ToggleSwitch;
            var valueWidth = value is ToggleSwitch ? 48d : below ? 0d : controlWidth;
            Grid.SetRow(value, below ? 1 : 0);
            Grid.SetColumn(value, below ? 0 : 1);
            row.ColumnDefinitions[1].Width = new GridLength(valueWidth);
            row.ColumnSpacing = below ? 0 : 14;
            row.RowSpacing = below ? 4 : 0;
        }
    }

    private void Close_Click(object sender, RoutedEventArgs e) => CloseRequested?.Invoke(this, EventArgs.Empty);
    private void OpenWith_Click(object sender, RoutedEventArgs e) => OpenWithRequested?.Invoke(this, EventArgs.Empty);
    private void Storage_Click(object sender, RoutedEventArgs e) => StorageRequested?.Invoke(this, EventArgs.Empty);
    private void CacheGallery_Click(object sender, RoutedEventArgs e) => CacheGalleryRequested?.Invoke(this, EventArgs.Empty);
    private void ServerTools_Click(object sender, RoutedEventArgs e) => ServerToolsRequested?.Invoke(this, EventArgs.Empty);
    private void ServerSettings_Click(object sender, RoutedEventArgs e) => ServerSettingsRequested?.Invoke(this, EventArgs.Empty);
    private void ServerUsers_Click(object sender, RoutedEventArgs e) => ServerUsersRequested?.Invoke(this, EventArgs.Empty);
    private void ServerShares_Click(object sender, RoutedEventArgs e) => ServerSharesRequested?.Invoke(this, EventArgs.Empty);
    private void LocalServer_Click(object sender, RoutedEventArgs e) => LocalServerRequested?.Invoke(this, EventArgs.Empty);
    private void About_Click(object sender, RoutedEventArgs e) => AboutRequested?.Invoke(this, EventArgs.Empty);
}
