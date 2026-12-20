using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Windows.UI.ViewManagement;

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

    // The header is outside the scroller. Follow the measured viewport, including
    // accessibility settings which reserve space for a persistent scrollbar.
    internal static void AlignHeader(ListView list, Grid header, Action<Grid> arrange)
    {
        ScrollContentPresenter? viewport = null;
        var dispatcher = list.DispatcherQueue;
        long visibilityToken = 0;
        void Sync()
        {
            // The task list and its history share one header.
            if (!list.IsLoaded || list.Visibility != Visibility.Visible || list.ActualWidth <= 0) return;
            if (viewport is null && FindViewport(list) is { } presenter)
            {
                viewport = presenter;
                presenter.SizeChanged += Resized;
            }
            var width = viewport?.ActualWidth ?? 0;
            var gutter = width > 0 ? Math.Max(0, list.ActualWidth - width) : 0;
            if (header.Margin.Right != gutter) header.Margin = new Thickness(0, 0, gutter, 0);
        }

        void Resized(object sender, SizeChangedEventArgs args) => Sync();
        // A new text scale may leave the outer grid at exactly the same size.
        // Explicitly reflow the header and realized containers without rebuilding the list.
        void Reflow()
        {
            if (!list.IsLoaded || list.Visibility != Visibility.Visible) return;
            Sync();
            if (header.ActualWidth > 0) arrange(header);
            if (list.ItemsPanelRoot is not { } panel) return;
            foreach (var item in panel.Children.OfType<ListViewItem>())
                if (item.ContentTemplateRoot is Grid { ActualWidth: > 0 } row) arrange(row);
        }
        void ScaleChanged(UISettings sender, object args) => dispatcher.TryEnqueue(Reflow);
        list.Loaded += (_, _) =>
        {
            list.SizeChanged += Resized;
            TextSettings.TextScaleFactorChanged += ScaleChanged;
            visibilityToken = list.RegisterPropertyChangedCallback(UIElement.VisibilityProperty, (_, _) => Reflow());
            Reflow();
        };
        list.Unloaded += (_, _) =>
        {
            list.UnregisterPropertyChangedCallback(UIElement.VisibilityProperty, visibilityToken);
            TextSettings.TextScaleFactorChanged -= ScaleChanged;
            list.SizeChanged -= Resized;
            if (viewport is not null) viewport.SizeChanged -= Resized;
            viewport = null;
        };
    }

    private static ScrollContentPresenter? FindViewport(DependencyObject root)
    {
        if (root is ScrollContentPresenter presenter) return presenter;
        for (int i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
            if (FindViewport(VisualTreeHelper.GetChild(root, i)) is { } child) return child;
        return null;
    }

    private static readonly UISettings TextSettings = new();
    internal static double TextScale => Math.Max(1, TextSettings.TextScaleFactor);

    // Preserve a readable name in a narrow view. At large text sizes the date
    // can wrap onto two lines without pushing the last column under the scrollbar.
    internal static GridLength TimeColumn(double width) =>
        new(Math.Min(144 * TextScale, Math.Max(96, width * .30)));

    // Use the same widths on a header and every recycled row. Shrinking the viewport
    // keeps the name readable; original paths remain available on the second line.
    internal static void ResourceColumns(Grid grid, bool includeSize)
    {
        var scale = TextScale;
        var width = grid.ActualWidth;
        bool narrow = width < (includeSize ? 680 : 600) * scale;
        grid.ColumnDefinitions[2].Width = narrow ? new GridLength(0) : new GridLength(0.9, GridUnitType.Star);
        grid.ColumnDefinitions[3].Width = TimeColumn(width);
        if (includeSize) grid.ColumnDefinitions[4].Width = new GridLength(Math.Min(84 * scale, Math.Max(72, width * .18)));
        foreach (var child in grid.Children.OfType<FrameworkElement>())
        {
            if (Grid.GetColumn(child) == 2) child.Visibility = narrow ? Visibility.Collapsed : Visibility.Visible;
            if (child is StackPanel panel && Grid.GetColumn(child) == 1)
                foreach (var line in panel.Children.OfType<FrameworkElement>())
                    if (line.Tag is "CompactPath") line.Visibility = narrow ? Visibility.Visible : Visibility.Collapsed;
        }
    }
}
