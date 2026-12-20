using Fileway.App.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private static Button? DetailButton(FrameworkElement tile) => tile switch
    {
        Button button => button,
        Grid wrapper => wrapper.Children.OfType<Button>().FirstOrDefault(),
        _ => null,
    };

    private void BindArtworkOutline(Button button, Grid artwork)
    {
        if (_access.HighContrast) return;
        var outline = new Border { BorderBrush = FilmStrokeBrush, BorderThickness = new Thickness(1),
            CornerRadius = artwork.CornerRadius, IsHitTestVisible = false };
        artwork.Children.Add(outline);
        button.PointerEntered += (_, _) => outline.BorderBrush = HeroSecondaryBrush;
        button.PointerExited += (_, _) => outline.BorderBrush = FilmStrokeBrush;
        button.PointerCanceled += (_, _) => outline.BorderBrush = FilmStrokeBrush;
    }

    private Button RailArrow(string title, bool next)
    {
        var arrow = new Button
        {
            Style = (Style)Root.Resources["CinemaDetailActionButtonStyle"],
            Width = 32, Height = 32, MinHeight = 32, Padding = new Thickness(0), CornerRadius = new CornerRadius(16),
            Content = new LucideIcon
            {
                IconName = "caret-down", Width = 15, Height = 15,
                RenderTransformOrigin = new Windows.Foundation.Point(.5, .5),
                RenderTransform = new RotateTransform { Angle = next ? -90 : 90 },
            },
        };
        string action = Localization.IsEnglish ? next ? "Next page" : "Previous page" : next ? "下一页" : "上一页";
        Hint(arrow, action + " · " + title);
        AutomationProperties.SetAutomationId(arrow, next ? "CinemaRailNext" : "CinemaRailPrevious");
        return arrow;
    }

    private void AttachCinemaRail(StackPanel section, FrameworkElement heading, string title, StackPanel strip,
        Func<double, int> visibleCount, CancellationToken token)
    {
        section.Background = CinemaTransparent;
        var previous = RailArrow(title, false);
        var next = RailArrow(title, true);
        var controls = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6,
            Opacity = 0, IsHitTestVisible = false };
        controls.Children.Add(previous);
        controls.Children.Add(next);
        var header = new Grid { ColumnSpacing = 8 };
        header.ColumnDefinitions.Add(new ColumnDefinition());
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        header.Children.Add(heading);
        Grid.SetColumn(controls, 1);
        header.Children.Add(controls);
        section.Children.Add(header);

        // Leave ordinary wheel input entirely to the page, even at its ends.
        // Precision touchpads and touch still use the native pan/inertia path.
        var viewer = new ScrollView
        {
            Content = strip, ContentOrientation = ScrollingContentOrientation.Horizontal,
            HorizontalScrollMode = ScrollingScrollMode.Auto, VerticalScrollMode = ScrollingScrollMode.Disabled,
            HorizontalScrollBarVisibility = ScrollingScrollBarVisibility.Hidden,
            VerticalScrollBarVisibility = ScrollingScrollBarVisibility.Hidden,
            IgnoredInputKinds = ScrollingInputKinds.MouseWheel | ScrollingInputKinds.Keyboard,
            IsTabStop = false, Padding = new Thickness(0),
        };
        AutomationProperties.SetName(viewer, title);
        section.Children.Add(viewer);
        var items = strip.Children.Cast<FrameworkElement>().ToArray();
        int slots = 1, last = 0;
        double pitch = 0, scale = 1;
        int? resizeAnchor = null, destination = null, operation = null;
        int wheel = 0;
        long lastWheelTick = 0;
        bool horizontalWheel = false, pointerInside = false;
        double Edge(int index) => Math.Round(index * pitch * scale) / scale;
        int First() => destination ?? resizeAnchor ?? (pitch <= 0 ? 0 : Math.Clamp((int)Math.Round(viewer.HorizontalOffset / pitch), 0, last));

        int FocusedItem()
        {
            if (strip.XamlRoot is not { } root) return -1;
            for (var node = FocusManager.GetFocusedElement(root) as DependencyObject; node != null; node = VisualTreeHelper.GetParent(node))
                if (node is FrameworkElement element && ReferenceEquals(element.Parent, strip))
                    return Array.IndexOf(items, element);
            return -1;
        }

        void RefreshArrowVisibility()
        {
            // Keep the header's measure and tab order stable. An idle row
            // must not leave invisible mouse targets over the artwork.
            bool keyboard = section.XamlRoot is { } root &&
                FocusManager.GetFocusedElement(root) is UIElement { FocusState: FocusState.Keyboard } &&
                IsKeyboardInside(section);
            bool show = last > 0 && (pointerInside || keyboard);
            controls.Opacity = show ? 1 : 0;
            controls.IsHitTestVisible = show;
        }

        void RefreshArrows()
        {
            if (token.IsCancellationRequested) return;
            int first = First();
            bool back = first > 0, forward = first < last;
            if (back) previous.IsEnabled = true;
            if (forward) next.IsEnabled = true;
            if (((!back && previous.FocusState == FocusState.Keyboard) || (!forward && next.FocusState == FocusState.Keyboard))
                && IsKeyboardInside(controls))
            {
                var target = back ? previous : forward ? next : heading as Button ?? items.Select(DetailButton).FirstOrDefault(b => b != null);
                target?.Focus(FocusState.Keyboard);
            }
            previous.IsEnabled = back;
            next.IsEnabled = forward;
            controls.Visibility = last == 0 ? Visibility.Collapsed : Visibility.Visible;
            RefreshArrowVisibility();
        }

        void RestoreAnchor()
        {
            if (resizeAnchor is not { } index || token.IsCancellationRequested || !viewer.IsLoaded) return;
            // Wait for the new content extent, not the previous arrange pass.
            if (Math.Abs(viewer.ScrollableWidth - Edge(last)) > 1 / scale) return;
            resizeAnchor = null;
            viewer.ScrollTo(Edge(index), 0, new ScrollingScrollOptions(ScrollingAnimationMode.Disabled, ScrollingSnapPointsMode.Ignore));
            RefreshArrows();
        }

        void Resize(double width)
        {
            if (token.IsCancellationRequested || width <= 0) return;
            int anchor = First();
            double density = viewer.XamlRoot?.RasterizationScale ?? 1;
            double gap = Math.Round((width >= 1200 ? 16 : 12) * density) / density;
            strip.Spacing = gap;
            int count = visibleCount(width);
            double step = (width + gap) / count;
            if (pitch == step && scale == density && slots == count && viewer.ScrollPresenter?.HorizontalSnapPoints.Count > 0)
            {
                RestoreAnchor();
                return;
            }
            scale = density;
            wheel = 0;
            slots = count;
            pitch = step;
            last = Math.Max(0, items.Length - slots);
            destination = operation = null;
            int focused = FocusedItem();
            if (focused >= 0) anchor = Math.Clamp(anchor, focused - slots + 1, focused);
            resizeAnchor = Math.Clamp(anchor, 0, last);
            // Round absolute edges. Rounding a single repeated width causes a
            // growing drift at fractional DPI and exposes part of the next item.
            for (int i = 0; i < items.Length; i++)
                items[i].Width = Math.Max(1, Edge(i + 1) - Edge(i) - gap);
            if (viewer.ScrollPresenter is { } presenter)
            {
                var points = presenter.HorizontalSnapPoints;
                points.Clear();
                for (int i = 0; i <= last; i++)
                    points.Add(new ScrollSnapPoint(Edge(i), ScrollSnapPointsAlignment.Near));
            }
            RefreshArrows();
            RestoreAnchor();
        }

        void Move(int amount)
        {
            if (token.IsCancellationRequested || !viewer.IsLoaded) return;
            int index = Math.Clamp(First() + amount, 0, last);
            if (index == First()) return;
            resizeAnchor = null;
            destination = index;
            operation = viewer.ScrollTo(Edge(index), 0, new ScrollingScrollOptions(ScrollingAnimationMode.Auto, ScrollingSnapPointsMode.Default));
            if (operation < 0) destination = operation = null;
            RefreshArrows();
        }

        previous.Click += (_, _) => { wheel = 0; Move(-slots); };
        next.Click += (_, _) => { wheel = 0; Move(slots); };
        void SetPointerInside(bool inside)
        {
            pointerInside = inside;
            if (!inside) wheel = 0;
            RefreshArrowVisibility();
        }
        section.PointerEntered += (_, _) => SetPointerInside(true);
        section.PointerExited += (_, _) => SetPointerInside(false);
        section.PointerCanceled += (_, _) => SetPointerInside(false);
        section.Unloaded += (_, _) => SetPointerInside(false);
        section.GotFocus += (_, _) => RefreshArrowVisibility();
        section.LostFocus += (_, _) => RefreshArrowVisibility();
        section.PointerWheelChanged += (_, args) =>
        {
            if (args.Handled || last == 0 || token.IsCancellationRequested) return;
            var pointer = args.GetCurrentPoint(section).Properties;
            if (!pointer.IsHorizontalMouseWheel && (args.KeyModifiers & VirtualKeyModifiers.Shift) == 0)
            {
                wheel = 0;
                return;
            }
            int delta = pointer.IsHorizontalMouseWheel ? pointer.MouseWheelDelta : -pointer.MouseWheelDelta;
            if (delta == 0) return;
            args.Handled = true;
            // Accumulate high-resolution wheel ticks only within the same gesture.
            long now = Environment.TickCount64;
            if (now - lastWheelTick > 300 || horizontalWheel != pointer.IsHorizontalMouseWheel ||
                Math.Sign(wheel) != Math.Sign(delta)) wheel = 0;
            lastWheelTick = now;
            horizontalWheel = pointer.IsHorizontalMouseWheel;
            wheel += delta;
            if (Math.Abs(wheel) < 120) return;
            Move(wheel / 120);
            wheel %= 120;
        };
        strip.GettingFocus += (_, args) =>
        {
            // Tab from the pager enters the current page instead of snapping back to item zero.
            if (args.Handled || args.FocusState != FocusState.Keyboard || args.Direction != FocusNavigationDirection.Next ||
                (!ReferenceEquals(args.OldFocusedElement, previous) && !ReferenceEquals(args.OldFocusedElement, next))) return;
            int first = First();
            for (int i = first; i < Math.Min(items.Length, first + slots); i++)
            {
                if (DetailButton(items[i]) is not { IsEnabled: true } button) continue;
                if (!ReferenceEquals(args.NewFocusedElement, button)) args.TrySetNewFocusedElement(button);
                break;
            }
        };
        strip.KeyDown += (_, args) =>
        {
            if (args.Handled || args.Key is not (VirtualKey.Left or VirtualKey.Right)) return;
            wheel = 0;
            int step = args.Key == VirtualKey.Left ? -1 : 1;
            int focused = FocusedItem();
            if (focused < 0) return;
            for (int i = focused + step; i >= 0 && i < items.Length; i += step)
            {
                if (DetailButton(items[i]) is not { IsEnabled: true } button) continue;
                args.Handled = button.Focus(FocusState.Keyboard);
                return;
            }
        };
        viewer.BringingIntoView += (_, args) => args.SnapPointsMode = ScrollingSnapPointsMode.Default;
        viewer.ScrollCompleted += (_, args) =>
        {
            if (args.CorrelationId != operation) return;
            destination = operation = null;
            RefreshArrows();
        };
        viewer.StateChanged += (_, _) =>
        {
            if (viewer.State == ScrollingInteractionState.Interaction)
            {
                wheel = 0;
                destination = operation = resizeAnchor = null;
            }
            if (viewer.State == ScrollingInteractionState.Idle) RefreshArrows();
        };
        viewer.ViewChanged += (_, _) =>
        {
            // A keyboard bring-into-view with animations disabled may not change state.
            if (viewer.State == ScrollingInteractionState.Idle) RefreshArrows();
        };
        viewer.ExtentChanged += (_, _) => RestoreAnchor();
        viewer.Loaded += (_, _) => Resize(viewer.ActualWidth);
        viewer.SizeChanged += (_, args) => Resize(args.NewSize.Width);
        Resize(ContentWidth);
        _measure.Add(width => Resize(viewer.ActualWidth > 0 ? viewer.ActualWidth : width));
    }
}
