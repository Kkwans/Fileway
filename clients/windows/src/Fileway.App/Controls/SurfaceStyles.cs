using System.Runtime.CompilerServices;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App.Controls;

public static class SurfaceStyles
{
    public static readonly DependencyProperty UsePopupMaterialProperty = DependencyProperty.RegisterAttached(
        "UsePopupMaterial", typeof(bool), typeof(SurfaceStyles), new PropertyMetadata(false, OnUsePopupMaterialChanged));

    private static readonly ConditionalWeakTable<FrameworkElement, Surface> Surfaces = new();
    private static readonly ConditionalWeakTable<Popup, Surface> PopupSurfaces = new();

    public static bool GetUsePopupMaterial(DependencyObject element) => (bool)element.GetValue(UsePopupMaterialProperty);
    public static void SetUsePopupMaterial(DependencyObject element, bool value) => element.SetValue(UsePopupMaterialProperty, value);

    private static void OnUsePopupMaterialChanged(DependencyObject element, DependencyPropertyChangedEventArgs args)
    {
        if (element is not FrameworkElement owner) return;
        if (args.NewValue is true) Surfaces.GetValue(owner, static target => new Surface(target));
        else if (Surfaces.TryGetValue(owner, out var previous) && Surfaces.Remove(owner)) previous.Dispose();
    }

    internal static void Soften(Control control, string prefix, ElementTheme? theme = null)
    {
        var contrast = new Windows.UI.ViewManagement.AccessibilitySettings().HighContrast;
        var actual = theme ?? control.ActualTheme;
        var fill = contrast ? null : ThemePalette.Brush("FwSoftChoiceFillBrush", actual);
        var text = contrast ? null : ThemePalette.Brush("FwSoftChoiceTextBrush", actual);
        var selection = prefix == "ToggleButton" ? "Checked" : "Selected";
        foreach (var suffix in new[] { "", "PointerOver", "Pressed", "Unfocused" })
        {
            var background = prefix + "Background" + selection + suffix;
            var foreground = prefix + "Foreground" + selection + suffix;
            if (contrast)
            {
                control.Resources.Remove(background);
                control.Resources.Remove(foreground);
            }
            else
            {
                control.Resources[background] = suffix switch
                {
                    "PointerOver" => ThemePalette.Brush("FwMenuChosenHoverBrush", actual),
                    "Pressed" => ThemePalette.Brush("FwMenuChosenPressBrush", actual),
                    _ => fill,
                };
                control.Resources[foreground] = text;
            }
        }
    }

    internal static void AttachSelectorPopup(Control owner)
    {
        owner.ApplyTemplate();
        var popup = FindDescendant<Popup>(owner, owner is AutoSuggestBox ? "SuggestionsPopup" : "Popup");
        if (popup?.Child is Border border) AttachPopup(popup, border, owner);
    }

    internal static void AttachPopup(Popup popup, Border surface, FrameworkElement themeOwner) =>
        PopupSurfaces.GetValue(popup, target => new Surface(surface, target, themeOwner));

    internal static void Apply(FlyoutBase flyout)
    {
        var isMenu = flyout is MenuFlyout;
        var style = new Style(isMenu ? typeof(MenuFlyoutPresenter) : typeof(FlyoutPresenter));
        var defaultKey = isMenu ? "DefaultMenuFlyoutPresenterStyle" : "DefaultFlyoutPresenterStyle";
        if (Application.Current.Resources.TryGetValue(defaultKey, out var baseStyle) && baseStyle is Style basis) style.BasedOn = basis;
        style.Setters.Add(new Setter(UsePopupMaterialProperty, true));
        style.Setters.Add(new Setter(Control.PaddingProperty, new Thickness(6)));
        style.Setters.Add(new Setter(Control.CornerRadiusProperty, new CornerRadius(14)));
        style.Setters.Add(new Setter(FrameworkElement.MinWidthProperty, 0d));
        style.Setters.Add(new Setter(Control.BorderThicknessProperty, new Thickness(1)));
        if (flyout is MenuFlyout menu) menu.MenuFlyoutPresenterStyle = style;
        else if (flyout is Flyout panel) panel.FlyoutPresenterStyle = style;
    }

    internal static void Attach(FlyoutBase flyout) => Apply(flyout);

    internal static T? FindDescendant<T>(DependencyObject root, string name) where T : FrameworkElement
    {
        if (root is T candidate && candidate.Name == name) return candidate;
        var count = VisualTreeHelper.GetChildrenCount(root);
        for (var index = 0; index < count; index++)
            if (FindDescendant<T>(VisualTreeHelper.GetChild(root, index), name) is { } found) return found;
        return null;
    }

    private static Popup? FindOwningPopup(FrameworkElement element)
    {
        if (element.XamlRoot is not { } root) return null;
        var ancestors = new HashSet<DependencyObject>();
        for (DependencyObject? current = element; current is not null; current = VisualTreeHelper.GetParent(current))
            ancestors.Add(current);
        return VisualTreeHelper.GetOpenPopupsForXamlRoot(root)
            .FirstOrDefault(popup => popup.Child is { } child && ancestors.Contains(child));
    }

    private sealed class Surface : IDisposable
    {
        private readonly FrameworkElement _element;
        private readonly FrameworkElement _themeOwner;
        private FrameworkElement? _tipRoot;
        private readonly Popup? _selector;
        private Popup? _hostPopup;
        private PopupMaterials.NativePopupBackdrop? _backdrop;
        private PopupMaterial? _applied;
        private bool _active;

        internal Surface(FrameworkElement element, Popup? selector = null, FrameworkElement? themeOwner = null)
        {
            _element = element;
            _themeOwner = themeOwner ?? element;
            _selector = selector;
            if (selector is not null)
            {
                selector.Opened += PopupOpened;
                selector.Closed += PopupClosed;
                element.Unloaded += Unloaded;
                if (selector.IsOpen) Activate();
            }
            else
            {
                element.Loaded += Loaded;
                element.Unloaded += Unloaded;
                if (element is ContentDialog dialog)
                {
                    dialog.Opened += DialogOpened;
                    dialog.Closed += DialogClosed;
                }
                if (element.IsLoaded) Activate();
            }
        }

        private void Loaded(object sender, RoutedEventArgs args) => Activate();
        private void Unloaded(object sender, RoutedEventArgs args) => Deactivate();
        private void PopupOpened(object? sender, object args) => Activate();
        private void PopupClosed(object? sender, object args) => Deactivate();
        private void DialogOpened(ContentDialog sender, ContentDialogOpenedEventArgs args) => Activate();
        private void DialogClosed(ContentDialog sender, ContentDialogClosedEventArgs args) => Deactivate();

        private void Activate()
        {
            if (!_active)
            {
                _active = true;
                PopupMaterials.Changed += Refresh;
                _themeOwner.ActualThemeChanged += ThemeChanged;
                if (_element is ToolTip && _element.XamlRoot?.Content is FrameworkElement root)
                {
                    _tipRoot = root;
                    root.ActualThemeChanged += ThemeChanged;
                }
            }
            Refresh();
            if (_element is MenuFlyoutPresenter or FlyoutPresenter or ToolTip && _hostPopup is null)
                _element.DispatcherQueue.TryEnqueue(() => { if (_active) Refresh(); });
        }

        private void ThemeChanged(FrameworkElement sender, object args) => Refresh();

        private ElementTheme Theme => (_tipRoot ?? _themeOwner).ActualTheme;

        private void RestoreOpaqueSurface()
        {
            var background = ThemePalette.Brush("FwSurfaceRaisedBrush", Theme);
            if (_element is Control control) control.Background = background;
            else if (_element is Border border) border.Background = background;
        }

        private void NativeStateChanged()
        {
            // Never leave a translucent presenter over an inactive native host
            // while the next dispatcher turn is pending.
            if (_element.DispatcherQueue.HasThreadAccess && _active && _backdrop is not { IsActive: true })
                RestoreOpaqueSurface();
            _element.DispatcherQueue.TryEnqueue(() => { if (_active) Refresh(); });
        }

        private void Refresh()
        {
            var theme = Theme;
            var presenter = _element is MenuFlyoutPresenter or FlyoutPresenter or ToolTip;
            var popup = _selector ?? (presenter ? FindOwningPopup(_element) : null);
            Brush brush;
            if (popup is { IsConstrainedToRootBounds: false })
            {
                if (_applied != PopupMaterials.Effective || !ReferenceEquals(popup, _hostPopup))
                {
                    DisconnectBackdrop();
                    _applied = PopupMaterials.Effective;
                    _hostPopup = popup;
                    _backdrop = PopupMaterials.NativeSurfaceBackdrop();
                    if (_backdrop is not null) _backdrop.StateChanged += NativeStateChanged;
                    // Bind once, to the actual Popup. A flyout presenter forwards its own
                    // backdrop to the same host, which must not own a second controller.
                    popup.SystemBackdrop = _backdrop;
                }
                var brushKey = _backdrop is not { IsActive: true } || !ReferenceEquals(popup.SystemBackdrop, _backdrop)
                    ? "FwSurfaceRaisedBrush"
                    : _applied == PopupMaterial.Acrylic ? "FwAcrylicPopupPresenterBrush" : "FwPopupPresenterBrush";
                brush = ThemePalette.Brush(brushKey, theme);
            }
            else
            {
                if (_applied is not null) DisconnectBackdrop();
                // Root-constrained popups share the app's composition tree. Sample that
                // content directly so an unavailable native backdrop cannot expose sharp text.
                brush = presenter && popup is null
                    ? ThemePalette.Brush("FwSurfaceRaisedBrush", theme)
                    : _element is ToolTip ? PopupMaterials.NoticeBrush(theme) : PopupMaterials.InWindowBrush(theme);
            }

            var stroke = ThemePalette.Brush("FwStrokeStrongBrush", theme);
            if (_element is Control control)
            {
                control.Background = brush;
                control.BorderBrush = stroke;
                if (control is ToolTip tooltip) tooltip.Foreground = ThemePalette.Brush("FwTextPrimaryBrush", theme);
                if (control is ContentDialog dialog)
                {
                    var transparent = new SolidColorBrush(Microsoft.UI.Colors.Transparent);
                    // WinUI's content overlay is opaque in Light theme. The body and
                    // buttons share the dialog's own material as their single background.
                    if (FindDescendant<ScrollViewer>(dialog, "ContentScrollViewer")?.Content is Grid body)
                        body.Background = transparent;
                    if (FindDescendant<Grid>(dialog, "CommandSpace") is { } commands)
                        commands.Background = transparent;
                }
            }
            else if (_element is Border border)
            {
                border.Background = brush;
                border.BorderBrush = stroke;
            }
        }

        private void DisconnectBackdrop()
        {
            if (_backdrop is not null)
            {
                _backdrop.StateChanged -= NativeStateChanged;
                // Reused flyout presenters must also start their next opening opaque.
                RestoreOpaqueSurface();
            }
            if (_hostPopup is not null && ReferenceEquals(_hostPopup.SystemBackdrop, _backdrop)) _hostPopup.SystemBackdrop = null;
            _hostPopup = null;
            _backdrop = null;
            _applied = null;
        }

        private void Deactivate()
        {
            if (!_active) return;
            _active = false;
            PopupMaterials.Changed -= Refresh;
            _themeOwner.ActualThemeChanged -= ThemeChanged;
            DisconnectBackdrop();
            if (_tipRoot is not null) _tipRoot.ActualThemeChanged -= ThemeChanged;
            _tipRoot = null;
        }

        public void Dispose()
        {
            Deactivate();
            _element.Loaded -= Loaded;
            _element.Unloaded -= Unloaded;
            if (_element is ContentDialog dialog)
            {
                dialog.Opened -= DialogOpened;
                dialog.Closed -= DialogClosed;
            }
        }
    }
}
