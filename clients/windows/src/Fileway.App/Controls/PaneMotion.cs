using Microsoft.UI.Composition;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Hosting;
using Windows.UI.ViewManagement;

namespace Fileway.App.Controls;

/// <summary>One entrance per navigation. No layout changes, no timers and no work on recycled rows.</summary>
internal static class PaneMotion
{
    private static UISettings? _settings;
    private static AccessibilitySettings? _access;

    internal static void Reveal(FrameworkElement? pane, bool compact = false, int fromEdge = 0)
    {
        if (pane is not { Visibility: Visibility.Visible, IsLoaded: true, XamlRoot: not null }) return;
        try
        {
            var visual = ElementCompositionPreview.GetElementVisual(pane);
            // Returning to a pane while it is still entering must never leave it translucent.
            visual.StopAnimation(nameof(Visual.Opacity));
            if (fromEdge != 0)
            {
                ElementCompositionPreview.SetIsTranslationEnabled(pane, true);
                visual.StopAnimation("Translation");
            }
            if (PresentationPreferences.ReduceMotion ||
                !(_settings ??= new UISettings()).AnimationsEnabled ||
                (_access ??= new AccessibilitySettings()).HighContrast) return;

            var compositor = visual.Compositor;
            var curve = compositor.CreateCubicBezierEasingFunction(new(.18f, .75f), new(.24f, 1f));
            var fade = compositor.CreateScalarKeyFrameAnimation();
            fade.Duration = TimeSpan.FromMilliseconds(fromEdge != 0 ? 245 : compact ? 165 : 220);
            fade.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            fade.InsertKeyFrame(0, compact ? .76f : .66f);
            fade.InsertKeyFrame(1, (float)pane.Opacity, curve);
            visual.StartAnimation(nameof(Visual.Opacity), fade);
            if (fromEdge == 0) return;
            // Only explicit pane openings translate. Resizing follows the mouse directly.
            var slide = compositor.CreateVector3KeyFrameAnimation();
            slide.Duration = fade.Duration;
            slide.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            slide.InsertKeyFrame(0, new System.Numerics.Vector3(Math.Sign(fromEdge) * 12, 0, 0));
            slide.InsertKeyFrame(1, System.Numerics.Vector3.Zero, curve);
            visual.StartAnimation("Translation", slide);
        }
        catch (System.Runtime.InteropServices.COMException)
        {
            // Losing the compositor during monitor changes must not block navigation.
        }
    }
}
