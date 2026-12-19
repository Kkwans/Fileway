using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App.Controls;

// Explicit templated-parent brush slots keep palette overrides on the owning
// Button; the shared visual states and focus geometry stay the same.
public static class ButtonStateBrushes
{
    public static readonly DependencyProperty PointerOverProperty = DependencyProperty.RegisterAttached(
        "PointerOver", typeof(Brush), typeof(ButtonStateBrushes), new PropertyMetadata(null));
    public static readonly DependencyProperty PressedProperty = DependencyProperty.RegisterAttached(
        "Pressed", typeof(Brush), typeof(ButtonStateBrushes), new PropertyMetadata(null));

    public static readonly DependencyProperty FocusCornerRadiusProperty = DependencyProperty.RegisterAttached(
        "FocusCornerRadius", typeof(CornerRadius), typeof(ButtonStateBrushes), new PropertyMetadata(new CornerRadius(5)));

    public static CornerRadius GetFocusCornerRadius(DependencyObject element) => (CornerRadius)element.GetValue(FocusCornerRadiusProperty);
    public static void SetFocusCornerRadius(DependencyObject element, CornerRadius value) => element.SetValue(FocusCornerRadiusProperty, value);

    public static Brush? GetPointerOver(DependencyObject element) => (Brush?)element.GetValue(PointerOverProperty);
    public static void SetPointerOver(DependencyObject element, Brush? value) => element.SetValue(PointerOverProperty, value);
    public static Brush? GetPressed(DependencyObject element) => (Brush?)element.GetValue(PressedProperty);
    public static void SetPressed(DependencyObject element, Brush? value) => element.SetValue(PressedProperty, value);
}
