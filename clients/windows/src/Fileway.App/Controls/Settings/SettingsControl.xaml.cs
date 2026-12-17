using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls.Settings;

public sealed partial class SettingsControl : UserControl
{
    private bool _loading;

    public event EventHandler? CloseRequested;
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
        LightPreview.Content = Preview(ElementTheme.Light);
        DarkPreview.Content = Preview(ElementTheme.Dark);
        SystemPreview.Content = Preview(ElementTheme.Default);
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
            RefreshPopupMaterialFallback();
        };
        Unloaded += (_, _) => PopupMaterials.Changed -= RefreshPopupMaterialFallback;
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
        _loading = true;
        var choice = theme switch { ElementTheme.Light => LightChoice, ElementTheme.Dark => DarkChoice, _ => SystemChoice };
        choice.IsChecked = true;
        UpdatePreviews();
        ReadPresentationSettings();
        PopupMaterialBox.SelectedIndex = (int)popupMaterial;
        PopupMaterialError.IsOpen = false;
        TraySwitch.IsOn = closeToTray;
        FindPreference.Text = "";
        UpdateSections();
        _loading = false;
        RefreshPopupMaterialFallback();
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

    public void SetServerManagement(bool canConfigure, bool canManageUsers, bool canManageShares)
    {
        bool canAdminister = canConfigure || canManageUsers;
        ServerManagementCard.Visibility = canAdminister || canManageShares ? Visibility.Visible : Visibility.Collapsed;
        ServerSettingsButton.Visibility = canConfigure ? Visibility.Visible : Visibility.Collapsed;
        ServerUsersButton.Visibility = canManageUsers ? Visibility.Visible : Visibility.Collapsed;
        ServerSharesButton.Visibility = canManageShares ? Visibility.Visible : Visibility.Collapsed;
        ServerManagementCaption.Text = (canConfigure, canManageUsers) switch
        {
            (true, true) => "管理服务器的全局安全策略、用户权限和规则。",
            (true, false) => "配置服务器的全局安全策略。",
            (false, true) => "管理用户、权限和规则。",
            _ => "查看或撤销当前账户创建的分享链接。",
        };
    }

    internal bool FocusServerUsers() => ServerUsersButton.Visibility == Visibility.Visible && ServerUsersButton.Focus(FocusState.Keyboard);

    private static readonly string[] Headings = ["外观与交互", "文件浏览", "播放与预览", "传输与缓存", "连接与安全", "本地服务端", "关于与更新"];
    private static readonly string[] Terms =
    [
        "主题 浅色 深色 跟随系统 窗口背景 云母 Mica 窗口与材质 弹窗材质 高级毛玻璃 实时模糊 柔和模糊 实色 中性底色 底色配色 自定义取色 提示显示时间 关闭窗口后保留在托盘 动效 减少动态效果 透明",
        "打开方式 代码预览显示行号 文档 预览应用",
        "播放器 再次打开视频保留上次窗口大小 播放控件自动隐藏 图片查看器 缩略图高度",
        "缓存与存储 缓存图库 本机缓存占用 默认下载目录",
        "存储工具 重复文件 服务器管理 全局设置 用户管理 分享管理 权限",
        "局域网 共享目录 部署",
        "版本 构建 更新 开源许可",
    ];

    internal void Context(bool hasStorage, bool canCache, string backLabel)
    {
        ServerToolsButton.IsEnabled = hasStorage;
        Gallery.IsEnabled = canCache;
        LeaveLabel.Text = backLabel;
        AutomationProperties.SetName(LeaveSettings, backLabel);
        ConnectionExplanation.Text = hasStorage ? "下列操作应用于当前连接。" : "连接服务器后即可分析存储并查看有权限的管理选项。";
        ToolTipService.SetToolTip(Gallery, canCache ? "管理本机缓存缩略图" : "连接有下载权限的账号后可查看");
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

    private static Grid Preview(ElementTheme theme)
    {
        var panel = new Grid { Height = 92, IsHitTestVisible = false, CornerRadius = new CornerRadius(8),
            RequestedTheme = theme, Background = ThemePalette.Brush("FileContentSurfaceBrush", theme) };
        panel.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        panel.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(2, GridUnitType.Star) });
        var nav = new StackPanel { Background = ThemePalette.Brush("FwRailGlazeBrush", theme), Spacing = 9, Padding = new Thickness(7, 12, 7, 0) };
        nav.Children.Add(new Image { Width = 16, Height = 16, HorizontalAlignment = HorizontalAlignment.Left, Source = new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(new Uri("ms-appx:///Assets/Square44x44Logo.targetsize-48_altform-lightunplated.png")) });
        for (var n = 0; n < 3; n++)
            nav.Children.Add(new Border { Height = 5, CornerRadius = new CornerRadius(2), Opacity = n == 0 ? .8 : .22,
                Background = ThemePalette.Brush(n == 0 ? "FwPrimaryButtonBackgroundBrush" : "FwTextSecondaryBrush", theme) });
        panel.Children.Add(nav);
        var body = new StackPanel { Spacing = 6, Padding = new Thickness(8, 12, 8, 0) };
        for (var n = 0; n < 4; n++)
        {
            var line = new Grid { ColumnSpacing = 6 };
            line.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            line.ColumnDefinitions.Add(new ColumnDefinition());
            line.Children.Add(new Image { Width = 13, Height = 13, Source = FileTypePresentation.Artwork(n == 2 ? "表格.xlsx" : "文档.txt", n < 2) });
            var bar = new Border { Background = ThemePalette.Brush("FwTextSecondaryBrush", theme), Opacity = .32, Height = 4,
                CornerRadius = new CornerRadius(2), Margin = new Thickness(0, 0, n % 2 == 0 ? 2 : 14, 0) };
            Grid.SetColumn(bar, 1);
            line.Children.Add(bar);
            body.Children.Add(line);
        }
        Grid.SetColumn(body, 1);
        panel.Children.Add(body);
        return panel;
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

    private void SettingsRoot_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (SettingsRail != null) SettingsRail.Width = new GridLength(args.NewSize.Width < 960 ? 176 : 224);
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
