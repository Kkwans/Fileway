using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls;

internal static class WorkspaceListLayout
{
    // Page controls follow the content edge. Only the caption needs space
    // for window controls. Reflow in place to keep focus and filter state.
    internal static void PlaceTabAction(Grid strip, FrameworkElement tabs, FrameworkElement action)
    {
        if (strip.ActualWidth <= 0 || tabs.ActualWidth <= 0 || action.ActualWidth <= 0) return;
        var spare = strip.ActualWidth - tabs.ActualWidth - action.ActualWidth;
        var wrap = spare < 32;
        Grid.SetRow(action, wrap ? 1 : 0);
        Grid.SetColumn(action, wrap ? 0 : 2);
        Grid.SetColumnSpan(action, wrap ? 3 : 1);
        action.HorizontalAlignment = wrap ? HorizontalAlignment.Left : HorizontalAlignment.Right;
        action.Margin = wrap ? new Thickness(0, 8, 0, 0) : new Thickness(0, 0, 0, 8);
    }

    internal static Thickness Insets(double width)
    {
        var inset = width < 800 ? 16 : width < 1280 ? 24 : 32;
        return new Thickness(inset, 16, inset, 12);
    }

    // Use the same widths on a header and every recycled row. Shrinking the viewport
    // keeps the name readable; original paths remain available on the second line.
    internal static void ResourceColumns(Grid grid, bool includeSize)
    {
        bool narrow = grid.ActualWidth < (includeSize ? 680 : 600);
        grid.ColumnDefinitions[2].Width = narrow ? new GridLength(0) : new GridLength(0.9, GridUnitType.Star);
        grid.ColumnDefinitions[3].Width = new GridLength(grid.ActualWidth < 410 ? 94 : 144);
        foreach (var child in grid.Children.OfType<FrameworkElement>())
        {
            if (Grid.GetColumn(child) == 2) child.Visibility = narrow ? Visibility.Collapsed : Visibility.Visible;
            if (child is StackPanel panel && Grid.GetColumn(child) == 1)
                foreach (var line in panel.Children.OfType<FrameworkElement>())
                    if (line.Tag is "CompactPath") line.Visibility = narrow ? Visibility.Visible : Visibility.Collapsed;
        }
    }
}
