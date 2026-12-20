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
    internal static (double Rail, double Gutter, double Lane) ReadingLayout(double width)
    {
        var rail = width < 960 ? 176d : 224d;
        var gutter = width < 960 ? 22d : 32d;
        return (rail, gutter, Math.Clamp(width - rail - 2 * gutter, 1, 860));
    }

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
        SettingsHeader.BodyHost = SettingsPage;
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
            UpdateReadingLayout(SettingsRoot.ActualWidth, _textSettings.TextScaleFactor);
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
        // Build the decorative samples once, when settings first opens, not at app startup.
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

    private bool _popupMaterialFallback;

    private void RefreshPopupMaterialFallback()
    {
        var usesFallback = PopupMaterialBox.SelectedIndex >= 0
            && PopupMaterialBox.SelectedIndex != (int)PopupMaterial.Solid
            && PopupMaterials.Effective == PopupMaterial.Solid;
        var visibility = usesFallback ? Visibility.Visible : Visibility.Collapsed;
        var explanation = usesFallback ? $"{PopupMaterials.FallbackReason ?? "系统正在限制透明效果"}。菜单和播放器面板暂用实色，条件恢复后自动使用所选材质。" : "";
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

    private static readonly string[] Headings = ["外观与交互", "文件浏览", "播放与预览", "传输与缓存", "连接与安全", "本地服务端", "关于与更新"];
    private SettingsAccess? _access;
    private string? _backLabel;

    // Use one current snapshot for the status, commands and gallery. Never infer
    // a connection from the presence of storage analysis or admin permissions.
    internal void Context(SettingsAccess access, string backLabel)
    {
        if (_access == access && _backLabel == backLabel) return;
        _access = access;
        _backLabel = backLabel;
        LeaveLabel.Text = backLabel;
        AutomationProperties.SetName(LeaveSettings, backLabel);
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
        GalleryHint.Text = current ? "当前账号或服务器不支持查看缓存图库。" : "连接有下载权限的账号后，可查看其缓存图库。";
        ToolTipService.SetToolTip(Gallery, gallery ? "管理本机缓存缩略图" : null);
        (ConnectionHeading.Text, ConnectionExplanation.Text) = access.Connecting
            ? ("正在连接服务器", "连接建立后，将按当前账号的权限显示可用工具。")
            : current
                ? tools > 0
                    ? ("已连接服务器", $"当前账号可使用以下 {tools} 项工具。")
                    : ("已连接服务器", "当前账号在这台服务器上没有可用的管理工具。")
                : open
                    ? ("尚未连接服务器", "连接后，可按账号权限使用存储分析、分享与管理工具。")
                    : ("连接服务暂不可用", "请返回连接页查看连接状态。");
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
            // Keep the error visible even for a non-appearance category.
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

    internal void ShowAppearance() { FindPreference.Text = ""; Groups.SelectedIndex = 0; UpdateSections(); }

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
            // Split at the rail boundary so no filename or label is cut.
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

    private int _lastGroup;
    private bool _updatingGroups;

    private void Group_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_loading || _updatingGroups || FindPreference == null || Groups.SelectedIndex < 0) return;
        _lastGroup = Groups.SelectedIndex;
        FindPreference.Text = "";
        UpdateSections();
        PaneMotion.Reveal(Body, compact: true);
    }

    private void FindPreference_Changed(object sender, TextChangedEventArgs args)
    {
        if (!_loading) UpdateSections();
    }

    private sealed record SearchRow(int Category, FrameworkElement Row, string Terms, Button? Gate = null);

    private SearchRow[]? _searchRows;

    private SearchRow[] SearchRows() => _searchRows ??=
    [
        new(0, ThemeGallery, $"{ThemeHeading.Text} {LightChoice.Content} {DarkChoice.Content} {SystemChoice.Content}"),
        Setting(0, MaterialRow, $"窗口与材质 任意底色 {ChoiceNames(MaterialBox)}"),
        Setting(0, ToneRow, $"窗口与材质 自定义色 自动取色 {ChoiceNames(ToneBox)}"),
        new(0, Tint, $"{TintSearchHeading.Text} 自定义取色 颜色选择器"),
        Setting(0, PopupMaterialRow, $"窗口与材质 菜单材质 实时模糊 柔和模糊 透明 {ChoiceNames(PopupMaterialBox)}"),
        Setting(0, TrayRow, $"交互 系统托盘 {TraySwitch.OnContent} {TraySwitch.OffContent}"),
        Setting(0, ToastRow, "交互 提示 通知"),
        Setting(0, MotionRow, "交互 动效 动画"),
        Action(1, FileOpenSettings, "文档 预览应用 外部打开"),
        Setting(1, LineNumberRow, "文档 代码预览 行号"),
        Setting(2, PlayerSizeRow, $"{PlayerHeading.Text} 再次打开视频保留上次窗口大小 记住上次窗口大小"),
        Setting(2, PlaybackTimeoutRow, PlayerHeading.Text),
        Setting(2, ThumbnailRow, ImageHeading.Text),
        Action(3, LocalCache, "缓存占用 磁盘缓存 默认下载目录 连接后自动继续未完成的下载 自动续传"),
        Action(3, Gallery, "本机缩略图", restricted: true),
        new(4, ConnectionCard, $"{OpenConnection.Content} 连接服务器", OpenConnection),
        Action(4, ServerToolsButton, "容量分析 重复文件 服务器存储", restricted: true),
        Action(4, ServerUsersButton, "访问范围 权限", restricted: true),
        Action(4, ServerSettingsButton, "服务器管理 服务器设置 服务端设置 全局策略", restricted: true),
        Action(4, ServerSharesButton, "分享 链接 到期 撤销", restricted: true),
        Action(5, LocalService, "本地服务器 共享目录 自启 局域网 部署"),
        Action(6, AppInfo, "版本 构建 更新 开源许可"),
    ];

    private static SearchRow Setting(int category, Grid row, string aliases) =>
        new(category, row, $"{row.Children.OfType<TextBlock>().FirstOrDefault()?.Text} {aliases}");

    private static string ChoiceNames(ComboBox box) => string.Join(" ", box.Items.OfType<ComboBoxItem>().Select(item => item.Content));

    private static SearchRow Action(int category, Button row, string aliases, bool restricted = false) =>
        new(category, row, $"{AutomationProperties.GetName(row)} {aliases}", restricted ? row : null);

    private static void Show(FrameworkElement element, bool visible)
    {
        var state = visible ? Visibility.Visible : Visibility.Collapsed;
        if (element.Visibility != state) element.Visibility = state;
    }

    private void UpdateSections(bool resetScroll = true)
    {
        if (Section6 == null) return;
        var sections = new[] { Section0, Section1, Section2, Section3, Section4, Section5, Section6 };
        var query = FindPreference.Text.Trim();
        bool searching = query.Length != 0;
        // A search can span categories. Restore the previous category on clear.
        if (Groups.SelectedIndex >= 0) _lastGroup = Groups.SelectedIndex;
        _updatingGroups = true;
        try { Groups.SelectedIndex = searching ? -1 : _lastGroup; }
        finally { _updatingGroups = false; }
        for (var index = 0; index < Groups.Items.Count; index++)
            if (Groups.Items[index] is ListViewItem item)
                item.FontWeight = index == Groups.SelectedIndex ? Microsoft.UI.Text.FontWeights.Bold : Microsoft.UI.Text.FontWeights.Normal;
        SettingsHeader.Title = searching ? "设置搜索" : Headings[_lastGroup];
        var words = query.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        var matches = new bool[sections.Length];
        foreach (var item in SearchRows())
        {
            var matchesQuery = searching &&
                (Headings[item.Category].Equals(query, StringComparison.OrdinalIgnoreCase) ||
                 words.All(word => item.Terms.Contains(word, StringComparison.CurrentCultureIgnoreCase)));
            // Permission-dependent commands stay hidden. The normal category
            // still explains connection state and presents disabled preferences.
            var available = item.Gate is null || item.Gate.IsEnabled;
            var visible = searching
                ? available && matchesQuery &&
                    (item.Row != ToneRow || ToneBox.IsEnabled) &&
                    (item.Row != TrayRow || TraySwitch.IsEnabled) &&
                    (item.Row != Tint || HasCustomTint)
                : (available || item.Row == ConnectionCard) && (item.Row != Tint || HasCustomTint);
            Show(item.Row, visible);
            matches[item.Category] |= visible;
        }

        Show(TintSearchHeading, searching && Tint.Visibility == Visibility.Visible);
        Tint.HorizontalAlignment = searching ? HorizontalAlignment.Left : HorizontalAlignment.Right;
        Tint.Width = searching && double.IsFinite(SettingsPage.Width) ? Math.Clamp(SettingsPage.Width - 16, 1, 360) : 264;
        Show(OpenConnection, OpenConnection.IsEnabled);
        Show(GalleryHint, !searching && !Gallery.IsEnabled);
        UpdateMaterialHintVisibility();
        Show(ThemeHeading, ThemeGallery.Visibility == Visibility.Visible);
        foreach (var decoration in new FrameworkElement[]
                 { ThemeDivider, MaterialHeading, InteractionDivider, InteractionHeading, PlayerHeading, PlayerDivider, ImageHeading })
            Show(decoration, !searching);

        for (int i = 0; i < sections.Length; i++)
            Show(sections[i], searching ? matches[i] : i == _lastGroup);
        Show(NoSettings, searching && !matches.Any(x => x));
        if (resetScroll) Body.ChangeView(null, 0, null, true);
    }

    private readonly Windows.UI.ViewManagement.UISettings _textSettings = new();
    private (bool Stacked, bool Narrow, double SliderWidth)? _rowLayout;

    private void SettingsTextScaleChanged(Windows.UI.ViewManagement.UISettings sender, object args) =>
        DispatcherQueue.TryEnqueue(() =>
        {
            if (IsLoaded) UpdateReadingLayout(SettingsRoot.ActualWidth, _textSettings.TextScaleFactor);
        });

    private void SettingsRoot_SizeChanged(object sender, SizeChangedEventArgs args) =>
        UpdateReadingLayout(args.NewSize.Width, _textSettings.TextScaleFactor);

    private void UpdateReadingLayout(double width, double textScale)
    {
        if (width <= 0 || SettingsPage is null || ThumbnailRowValueLane is null) return;
        var (rail, gutter, lane) = ReadingLayout(width);
        SettingsRail.Width = new GridLength(rail);
        SettingsCanvas.Padding = new Thickness(gutter, 14, gutter, 16);
        SettingsPage.Width = lane;
        if (TintSearchHeading.Visibility == Visibility.Visible) Tint.Width = Math.Min(360, Math.Max(1, lane - 16));
        var narrow = lane < 660;
        var stacked = lane < 480 || textScale > 1.3;
        var sliderWidth = Math.Floor(Math.Clamp(lane * .60, 260, 510));
        if (_rowLayout == (stacked, narrow, sliderWidth)) return;
        _rowLayout = (stacked, narrow, sliderWidth);
        SettingsSearch.Width = narrow || stacked ? 178 : 254;
        ThemeGallery.ColumnSpacing = narrow ? 10 : 16;
        Section0.Spacing = narrow ? 4 : 6;
        SettingsPage.RowSpacing = narrow ? 6 : 12;
        ThemeDivider.Margin = InteractionDivider.Margin = new Thickness(0, narrow ? 4 : 8, 0, narrow ? 4 : 8);
        foreach (var (row, value) in new (Grid Row, FrameworkElement Value)[]
        {
            (MaterialRow, MaterialBox), (ToneRow, ToneBox), (PopupMaterialRow, PopupMaterialBox),
            (TrayRow, TraySwitch), (MotionRow, ReduceMotion), (LineNumberRow, LineNumbers),
            (PlayerSizeRow, RememberPlayerSwitch), (ToastRow, ToastRowValueLane),
            (PlaybackTimeoutRow, PlaybackTimeoutRowValueLane), (ThumbnailRow, ThumbnailRowValueLane),
        })
        {
            // The switch and its accessible name form one short row even
            // when a large text scale moves the longer controls underneath.
            var below = stacked && value is not ToggleSwitch;
            var valueWidth = value is ToggleSwitch ? 40 : value is Grid ? sliderWidth : narrow ? 200 : 224;
            Grid.SetRow(value, below ? 1 : 0);
            Grid.SetColumn(value, below ? 0 : 1);
            row.ColumnDefinitions[1].Width = new GridLength(below ? 0 : valueWidth);
            row.ColumnSpacing = below ? 0 : 16;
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
