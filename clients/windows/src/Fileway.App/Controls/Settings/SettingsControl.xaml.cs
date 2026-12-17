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
    private bool _loading;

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
            TraySwitch.IsEnabled = available;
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
        var explanation = usesFallback ? $"{PopupMaterials.FallbackReason ?? "系统正在限制透明效果"}。菜单和播放器面板暂用实色，条件恢复后自动使用所选材质。" : "";
        if (MaterialHint.Visibility == visibility && PopupMaterialFallback.Text == explanation) return;
        MaterialHint.Visibility = visibility;
        PopupMaterialFallback.Visibility = visibility;
        PopupMaterialFallback.Text = explanation;
        ToolTipService.SetToolTip(PopupMaterialFallback, usesFallback ? explanation : null);
        AutomationProperties.SetHelpText(PopupMaterialBox, usesFallback ? explanation : "");
        if (usesFallback)
            FrameworkElementAutomationPeer.FromElement(PopupMaterialFallback)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
    }

    internal bool FocusServerUsers() => ServerUsersButton.Visibility == Visibility.Visible && ServerUsersButton.Focus(FocusState.Keyboard);

    private static readonly string[] Headings = ["外观与交互", "文件浏览", "播放与预览", "传输与缓存", "连接与安全", "本地服务端", "关于与更新"];
    private static readonly string[] Terms =
    [
        "主题 浅色 深色 跟随系统 窗口背景 云母 Mica 窗口与材质 弹窗材质 高级毛玻璃 实时模糊 柔和模糊 实色 中性底色 底色配色 自定义取色 提示显示时间 关闭窗口后保留在托盘 动效 减少动态效果 透明",
        "打开方式 代码预览显示行号 文档 预览应用",
        "播放器 再次打开视频保留上次窗口大小 播放控件自动隐藏 图片查看器 缩略图高度",
        "缓存与存储 缓存图库 本机缓存占用 默认下载目录",
        "连接服务器 打开连接页 存储工具 重复文件 服务器管理 全局设置 用户管理 分享管理 权限",
        "局域网 共享目录 部署",
        "版本 构建 更新 开源许可",
    ];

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
            button.Visibility = allowed ? Visibility.Visible : Visibility.Collapsed;
        }

        Available(OpenConnection, open);
        Available(ServerToolsButton, storage);
        Available(Gallery, gallery);
        Available(ServerSettingsButton, current && access.CanConfigure);
        Available(ServerUsersButton, current && access.CanManageUsers);
        Available(ServerSharesButton, current && access.CanManageShares);
        GalleryHint.Visibility = gallery ? Visibility.Collapsed : Visibility.Visible;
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
        if (restoreFocus && Visibility == Visibility.Visible) FocusBackButton();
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
            preview.BorderThickness = new Thickness(2);
            preview.BorderBrush = ThemePalette.Brush(choice.IsChecked == true ? "FwPrimaryButtonBackgroundBrush" : "FwStrokeBrush", ActualTheme);
        }
    }

    private void UpdateTint()
    {
        ToneBox.IsEnabled = MaterialBox.SelectedIndex == 0;
        Tint.Visibility = ToneBox.IsEnabled && ToneBox.SelectedIndex == 3 ? Visibility.Visible : Visibility.Collapsed;
    }

    private int _lastGroup;
    private bool _updatingGroups;

    private void Group_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_loading || _updatingGroups || FindPreference == null || Groups.SelectedIndex < 0) return;
        _lastGroup = Groups.SelectedIndex;
        FindPreference.Text = "";
        UpdateSections();
    }

    private void FindPreference_Changed(object sender, TextChangedEventArgs args)
    {
        if (!_loading) UpdateSections();
    }

    private void UpdateSections()
    {
        if (Section6 == null) return;
        var sections = new[] { Section0, Section1, Section2, Section3, Section4, Section5, Section6 };
        var query = FindPreference.Text.Trim();
        // A result can span multiple categories. Do not highlight an unrelated
        // category, and restore the previous location when the query is cleared.
        if (Groups.SelectedIndex >= 0) _lastGroup = Groups.SelectedIndex;
        _updatingGroups = true;
        try { Groups.SelectedIndex = query.Length == 0 ? _lastGroup : -1; }
        finally { _updatingGroups = false; }
        GroupTitle.Text = query.Length == 0 ? Headings[_lastGroup] : "设置搜索";
        for (int i = 0; i < sections.Length; i++)
        {
            bool show = query.Length == 0 ? i == _lastGroup : (Headings[i] + " " + Terms[i]).Contains(query, StringComparison.CurrentCultureIgnoreCase);
            sections[i].Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        }
        NoSettings.Visibility = sections.All(x => x.Visibility == Visibility.Collapsed) ? Visibility.Visible : Visibility.Collapsed;
        Body.ChangeView(null, 0, null, true);
    }

    private readonly Windows.UI.ViewManagement.UISettings _textSettings = new();
    private bool? _stackedRows;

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
        var rail = width < 960 ? 176d : 224d;
        var gutter = width < 960 ? 22d : 32d;
        SettingsRail.Width = new GridLength(rail);
        SettingsCanvas.Padding = new Thickness(gutter, 14, gutter, 16);
        var lane = Math.Min(860, Math.Max(1, width - rail - 2 * gutter));
        SettingsPage.Width = lane;
        var stacked = lane < 620 || textScale > 1.3;
        if (_stackedRows == stacked) return;
        _stackedRows = stacked;
        Grid.SetRow(FindPreference, stacked ? 1 : 0);
        Grid.SetColumn(FindPreference, stacked ? 0 : 1);
        Grid.SetColumnSpan(FindPreference, stacked ? 2 : 1);
        FindPreference.Width = stacked ? double.NaN : 190;
        FindPreference.HorizontalAlignment = stacked ? HorizontalAlignment.Stretch : HorizontalAlignment.Right;
        ThemeGallery.ColumnSpacing = stacked ? 8 : 14;
        foreach (var (row, value) in new (Grid Row, FrameworkElement Value)[]
        {
            (MaterialRow, MaterialBox), (ToneRow, ToneBox), (PopupMaterialRow, PopupMaterialBox),
            (TrayRow, TraySwitch), (MotionRow, ReduceMotion), (LineNumberRow, LineNumbers),
            (PlayerSizeRow, RememberPlayerSwitch), (ToastRow, ToastRowValueLane),
            (PlaybackTimeoutRow, PlaybackTimeoutRowValueLane), (ThumbnailRow, ThumbnailRowValueLane),
        })
        {
            Grid.SetRow(value, stacked ? 1 : 0);
            Grid.SetColumn(value, stacked ? 0 : 1);
            row.ColumnDefinitions[1].Width = new GridLength(stacked ? 0 : 264);
            row.ColumnSpacing = stacked ? 0 : 16;
            row.RowSpacing = stacked ? 4 : 0;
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
