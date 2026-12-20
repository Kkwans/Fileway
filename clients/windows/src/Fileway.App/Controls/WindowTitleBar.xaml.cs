using Fileway.App.Branding;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;
using Microsoft.UI.Xaml.Media;
using Windows.Foundation;

namespace Fileway.App.Controls;

/// <summary>Fluent caption content; native window movement and Snap belong to its owner.</summary>
public sealed partial class WindowTitleBar : UserControl
{
    public static readonly DependencyProperty CaptionProperty = DependencyProperty.Register(
        nameof(Caption), typeof(string), typeof(WindowTitleBar),
        new PropertyMetadata(string.Empty, Caption_Changed));

    private bool _hasBrowserMenu;
    private bool _languageSubscribed;
    private bool _maximized;

    public WindowTitleBar()
    {
        InitializeComponent();
        Caption = AppBranding.DisplayName;
        RefreshCommandLabels();
        SetMaximized(false);
        Loaded += (_, _) =>
        {
            if (!_languageSubscribed)
            {
                _languageSubscribed = true;
                Localization.CultureChanged += RefreshCommandLabels;
            }
            RefreshCommandLabels();
        };
        Unloaded += (_, _) =>
        {
            if (!_languageSubscribed) return;
            _languageSubscribed = false;
            Localization.CultureChanged -= RefreshCommandLabels;
        };
    }

    public string Caption
    {
        get => (string)GetValue(CaptionProperty);
        set => SetValue(CaptionProperty, value ?? string.Empty);
    }

    public FrameworkElement DragRegion => DragSurface;
    public FrameworkElement MaximizeButtonElement => MaximizeButton;
    private IReadOnlyList<FrameworkElement> _browserMenuRegions = [];
    private FrameworkElement? _noticeRegion;
    private FrameworkElement? _pageActions;
    private IReadOnlyList<FrameworkElement>? _navigationRegions;
    public IReadOnlyList<FrameworkElement> InteractiveRegions { get; private set; } = [];
    public double MinimumWindowWidth { get; private set; }
    public double MinimumWindowHeight { get; private set; }

    /// <summary>Compact file caption for document and photo viewers.</summary>
    internal void SetViewerCaption()
    {
        Height = 44;
        MinimumWindowWidth = 480;
        MinimumWindowHeight = 340;
        BrandIcon.Visibility = Visibility.Collapsed;
        BrandIconColumn.Width = new GridLength(0);
        BrandSurface.ColumnSpacing = 0;
        BrandSurface.Padding = new Thickness(18, 0, 12, 0);
        CaptionText.FontSize = 13;
        CaptionText.Margin = new Thickness(0);
        foreach (var button in new[] { MinimizeButton, MaximizeButton, CloseButton })
        {
            button.Width = 36;
            button.Height = 32;
            button.MinWidth = 0;
            button.MinHeight = 0;
            button.Margin = new Thickness(0, 2, 4, 0);
            button.VerticalAlignment = VerticalAlignment.Center;
            button.CornerRadius = new CornerRadius(8);
            button.FocusVisualMargin = new Thickness(-2);
            if (button.Content is LucideIcon glyph) glyph.Width = glyph.Height = 16;
        }
        CloseButton.Margin = new Thickness(0, 2, 8, 0);
    }

    internal void SetImageDetails(string details)
    {
        CaptionDetails.Text = details;
        CaptionDetails.Visibility = string.IsNullOrEmpty(details) ? Visibility.Collapsed : Visibility.Visible;
    }

    /// <summary>Both workspaces host their navigation in the native caption.</summary>
    public void SetBrowserMenu(UIElement content, IReadOnlyList<FrameworkElement> interactiveRegions, bool showBrand = false)
    {
        _hasBrowserMenu = true;
        Height = MinimizeButton.Height = MaximizeButton.Height = CloseButton.Height = 50;
        MinimumWindowWidth = 800; MinimumWindowHeight = 600;
        BrandColumn.Width = showBrand ? GridLength.Auto : new GridLength(0);
        NavigationColumn.Width = new GridLength(1, GridUnitType.Star);
        NavigationPresenter.Margin = new Thickness(0);
        BrandSurface.Visibility = showBrand ? Visibility.Visible : Visibility.Collapsed;
        ToolTipService.SetToolTip(DragSurface, null);
        NavigationPresenter.Content = content;
        NavigationPresenter.Visibility = Visibility.Visible;
        _browserMenuRegions = InteractiveRegions = interactiveRegions;
    }

    internal void SetWorkspaceFrame(bool modern, double railWidth)
    {
        WorkspaceCaption.Visibility = modern ? Visibility.Visible : Visibility.Collapsed;
        if (CaptionRail.Width != Math.Max(0, railWidth))
        {
            CaptionRail.Width = Math.Max(0, railWidth);
            CaptionContentSurface.Margin = new Thickness(CaptionRail.Width, 0, 0, 0);
        }
        Height = MinimizeButton.Height = MaximizeButton.Height = CloseButton.Height = modern ? 56 : 50;
    }

    internal void SetWelcomeMode(bool visible) =>
        WelcomeBackdrop.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;

    internal void SetNoticeRegion(FrameworkElement? notice)
    {
        if (ReferenceEquals(_noticeRegion, notice)) return;
        _noticeRegion = notice;
        UpdateInputRegions();
    }

    internal void SetPageActions(FrameworkElement? actions, IReadOnlyList<FrameworkElement>? navigation)
    {
        if (ReferenceEquals(_pageActions, actions) && ReferenceEquals(_navigationRegions, navigation)) return;
        _pageActions = actions;
        _navigationRegions = navigation;
        UpdateInputRegions();
    }

    private void UpdateInputRegions()
    {
        var regions = new List<FrameworkElement>(_browserMenuRegions.Count + 2);
        regions.AddRange(_browserMenuRegions);
        if (_navigationRegions is not null) regions.AddRange(_navigationRegions);
        if (_pageActions is not null) regions.Add(_pageActions);
        if (_noticeRegion is not null) regions.Add(_noticeRegion);
        InteractiveRegions = regions;
    }

    internal Rect GetNoticeSlot(FrameworkElement layer)
    {
        const double margin = 8;
        if (!IsLoaded || Visibility != Visibility.Visible)
            return new Rect(margin, margin, Math.Max(0, layer.ActualWidth - 2 * margin), 32);

        // A secondary page owns the right end of the caption. Put transient
        // feedback below it instead of covering search or destructive actions.
        if (_pageActions != null) return new Rect(margin, ActualHeight + margin, Math.Max(0, ActualWidth - margin * 2), 36);
        var left = InteractiveRegions.Where(element => element != _noticeRegion && element.IsLoaded && element.Visibility == Visibility.Visible)
            .Select(element => Bounds(element).Right).DefaultIfEmpty(0).Max() + margin;
        var right = Bounds(MinimizeButton).Left - margin;
        if (right - left < 260)
            return new Rect(margin, ActualHeight + margin, Math.Max(0, layer.ActualWidth - 2 * margin), 36);
        return new Rect(left, 0, Math.Max(0, right - left), ActualHeight);

        Rect Bounds(FrameworkElement element) => element.TransformToVisual(layer).TransformBounds(
            new Rect(0, 0, element.ActualWidth, element.ActualHeight));
    }

    public event EventHandler? MinimizeRequested;
    public event EventHandler? MaximizeRequested;
    public event EventHandler? CloseRequested;

    internal void RequestClose() => CloseRequested?.Invoke(this, EventArgs.Empty);

    private void RefreshCommandLabels()
    {
        if (!DispatcherQueue.HasThreadAccess)
        {
            DispatcherQueue.TryEnqueue(() =>
            {
                if (_languageSubscribed) RefreshCommandLabels();
            });
            return;
        }
        var chinese = !Localization.IsEnglish;
        SetButtonLabel(MinimizeButton, chinese ? "最小化" : "Minimize");
        SetButtonLabel(CloseButton, chinese ? "关闭" : "Close");
        RefreshMaximizeLabel(chinese);
    }

    public void SetMaximized(bool maximized)
    {
        _maximized = maximized;
        MaximizeIcon.IconName = maximized ? "copy" : "square";
        RefreshMaximizeLabel(!Localization.IsEnglish);
    }

    private void RefreshMaximizeLabel(bool chinese)
    {
        SetButtonLabel(MaximizeButton, _maximized
            ? chinese ? "还原" : "Restore"
            : chinese ? "最大化" : "Maximize");
    }

    private static void Caption_Changed(DependencyObject sender, DependencyPropertyChangedEventArgs args)
    {
        var titleBar = (WindowTitleBar)sender;
        if (titleBar.CaptionText is null) return;
        var caption = args.NewValue as string ?? string.Empty;
        titleBar.CaptionText.Text = caption;
        if (!titleBar._hasBrowserMenu) ToolTipService.SetToolTip(titleBar.DragSurface, caption);
        AutomationProperties.SetName(titleBar.CaptionText, caption);
    }

    private static void SetButtonLabel(Button button, string label)
    {
        AutomationProperties.SetName(button, label);
        ToolTipService.SetToolTip(button, label);
    }

    private void CaptionButton_Loaded(object sender, RoutedEventArgs args)
    {
        var button = (Button)sender;
        if (button.Content is not Control icon) return;
        button.ApplyTemplate();
        if (FindCaptionPresenter(button, icon) is not { } presenter) return;
        // SDK visual states change this template presenter's Foreground, not
        // Button.Foreground. The XAML button binding remains a safe fallback.
        icon.SetBinding(Control.ForegroundProperty, new Binding
        {
            Source = presenter,
            Path = new PropertyPath(nameof(ContentPresenter.Foreground)),
            Mode = BindingMode.OneWay,
        });
    }

    private static ContentPresenter? FindCaptionPresenter(DependencyObject parent, Control icon)
    {
        for (var index = 0; index < VisualTreeHelper.GetChildrenCount(parent); index++)
        {
            var child = VisualTreeHelper.GetChild(parent, index);
            if (child is ContentPresenter presenter && ReferenceEquals(presenter.Content, icon)) return presenter;
            if (FindCaptionPresenter(child, icon) is { } nested) return nested;
        }
        return null;
    }

    private void Minimize_Click(object sender, RoutedEventArgs args) => MinimizeRequested?.Invoke(this, EventArgs.Empty);
    private void Maximize_Click(object sender, RoutedEventArgs args) => MaximizeRequested?.Invoke(this, EventArgs.Empty);
    private void Close_Click(object sender, RoutedEventArgs args) => RequestClose();
}
