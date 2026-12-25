using System.Numerics;
using System.Runtime.CompilerServices;
using Microsoft.UI.Composition;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Hosting;
using Microsoft.UI.Xaml.Input;
using Windows.UI.ViewManagement;

namespace Fileway.App.Controls;

/// <summary>
/// GPU-composited spatial continuity motion helpers. Every animation respects
/// ReduceMotion, OS AnimationsEnabled, and High Contrast, and never mutates layout.
/// </summary>
internal static class PaneMotion
{
    private static UISettings? _settings;
    private static AccessibilitySettings? _access;
    private static readonly ConditionalWeakTable<FrameworkElement, DismissState> DismissStates = new();
    private static readonly ConditionalWeakTable<FrameworkElement, PressState> PressStates = new();

    private sealed class DismissState
    {
        internal long Generation;
    }

    private sealed class PressState
    {
        internal bool Attached;
    }

    private static bool CanAnimate =>
        !PresentationPreferences.ReduceMotion &&
        (_settings ??= new UISettings()).AnimationsEnabled &&
        !(_access ??= new AccessibilitySettings()).HighContrast;

    private static CubicBezierEasingFunction EaseOut(Compositor compositor) =>
        compositor.CreateCubicBezierEasingFunction(new Vector2(.16f, 1f), new Vector2(.30f, 1f));

    private static long CancelPendingDismiss(FrameworkElement element)
    {
        var state = DismissStates.GetOrCreateValue(element);
        return ++state.Generation;
    }

    internal static void Reveal(FrameworkElement? pane, bool compact = false, int fromEdge = 0)
    {
        if (pane is not { Visibility: Visibility.Visible, IsLoaded: true, XamlRoot: not null }) return;
        CancelPendingDismiss(pane);
        try
        {
            var visual = ElementCompositionPreview.GetElementVisual(pane);
            visual.StopAnimation(nameof(Visual.Opacity));
            ElementCompositionPreview.SetIsTranslationEnabled(pane, true);
            visual.StopAnimation("Translation");
            visual.Opacity = (float)pane.Opacity;
            if (!CanAnimate) return;

            var compositor = visual.Compositor;
            var curve = EaseOut(compositor);
            var duration = TimeSpan.FromMilliseconds(fromEdge != 0 ? 220 : compact ? 150 : 180);

            var fade = compositor.CreateScalarKeyFrameAnimation();
            fade.Duration = duration;
            fade.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            fade.InsertKeyFrame(0, fromEdge != 0 ? .55f : .78f);
            fade.InsertKeyFrame(1, (float)pane.Opacity, curve);
            visual.StartAnimation(nameof(Visual.Opacity), fade);

            var slide = compositor.CreateVector3KeyFrameAnimation();
            slide.Duration = duration;
            slide.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            var offset = fromEdge != 0
                ? new Vector3(Math.Sign(fromEdge) * 24f, 0f, 0f)
                : new Vector3(0f, compact ? 4f : 6f, 0f);
            slide.InsertKeyFrame(0, offset);
            slide.InsertKeyFrame(1, Vector3.Zero, curve);
            visual.StartAnimation("Translation", slide);
        }
        catch (System.Runtime.InteropServices.COMException)
        {
            // Losing the compositor during monitor changes must not block navigation.
        }
    }

    internal static void RevealDirectional(FrameworkElement? container, int direction)
    {
        if (direction == 0 || container is not { Visibility: Visibility.Visible, IsLoaded: true, XamlRoot: not null }) return;
        CancelPendingDismiss(container);
        try
        {
            var visual = ElementCompositionPreview.GetElementVisual(container);
            visual.StopAnimation(nameof(Visual.Opacity));
            ElementCompositionPreview.SetIsTranslationEnabled(container, true);
            visual.StopAnimation("Translation");
            if (!CanAnimate) return;

            var compositor = visual.Compositor;
            var curve = EaseOut(compositor);
            var duration = TimeSpan.FromMilliseconds(200);

            var fade = compositor.CreateScalarKeyFrameAnimation();
            fade.Duration = duration;
            fade.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            fade.InsertKeyFrame(0, .72f);
            fade.InsertKeyFrame(1, (float)container.Opacity, curve);
            visual.StartAnimation(nameof(Visual.Opacity), fade);

            var slide = compositor.CreateVector3KeyFrameAnimation();
            slide.Duration = duration;
            slide.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            slide.InsertKeyFrame(0, new Vector3(Math.Sign(direction) * 18f, 0f, 0f));
            slide.InsertKeyFrame(1, Vector3.Zero, curve);
            visual.StartAnimation("Translation", slide);
        }
        catch (System.Runtime.InteropServices.COMException) { }
    }

    internal static void RevealFromTrigger(FrameworkElement? surface, float originX = 1f, float originY = 0f)
    {
        if (surface is not { Visibility: Visibility.Visible, IsLoaded: true, XamlRoot: not null }) return;
        CancelPendingDismiss(surface);
        try
        {
            var visual = ElementCompositionPreview.GetElementVisual(surface);
            visual.StopAnimation(nameof(Visual.Opacity));
            visual.StopAnimation(nameof(Visual.Scale));
            ElementCompositionPreview.SetIsTranslationEnabled(surface, true);
            visual.StopAnimation("Translation");
            if (!CanAnimate) return;

            var compositor = visual.Compositor;
            var curve = EaseOut(compositor);
            var duration = TimeSpan.FromMilliseconds(175);
            var width = (float)Math.Max(1, surface.ActualWidth);
            var height = (float)Math.Max(1, surface.ActualHeight);
            visual.CenterPoint = new Vector3(width * originX, height * originY, 0f);

            var fade = compositor.CreateScalarKeyFrameAnimation();
            fade.Duration = duration;
            fade.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            fade.InsertKeyFrame(0, .65f);
            fade.InsertKeyFrame(1, 1f, curve);
            visual.StartAnimation(nameof(Visual.Opacity), fade);

            var scale = compositor.CreateVector3KeyFrameAnimation();
            scale.Duration = duration;
            scale.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            scale.InsertKeyFrame(0, new Vector3(.96f, .96f, 1f));
            scale.InsertKeyFrame(1, Vector3.One, curve);
            visual.StartAnimation(nameof(Visual.Scale), scale);

            var slide = compositor.CreateVector3KeyFrameAnimation();
            slide.Duration = duration;
            slide.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            slide.InsertKeyFrame(0, new Vector3(0f, -6f, 0f));
            slide.InsertKeyFrame(1, Vector3.Zero, curve);
            visual.StartAnimation("Translation", slide);
        }
        catch (System.Runtime.InteropServices.COMException) { }
    }

    internal static void DismissToEdge(FrameworkElement? pane, int toEdge, Action onHidden)
    {
        if (pane is null || pane.Visibility != Visibility.Visible || !pane.IsLoaded || pane.XamlRoot is null || !CanAnimate)
        {
            if (pane is not null) CancelPendingDismiss(pane);
            onHidden();
            return;
        }
        var generation = CancelPendingDismiss(pane);
        try
        {
            var visual = ElementCompositionPreview.GetElementVisual(pane);
            var compositor = visual.Compositor;
            var curve = EaseOut(compositor);
            var duration = TimeSpan.FromMilliseconds(155);
            ElementCompositionPreview.SetIsTranslationEnabled(pane, true);

            var batch = compositor.CreateScopedBatch(CompositionBatchTypes.Animation);
            var fade = compositor.CreateScalarKeyFrameAnimation();
            fade.Duration = duration;
            fade.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            fade.InsertKeyFrame(1, 0f, curve);
            visual.StartAnimation(nameof(Visual.Opacity), fade);

            var slide = compositor.CreateVector3KeyFrameAnimation();
            slide.Duration = duration;
            slide.StopBehavior = AnimationStopBehavior.SetToFinalValue;
            slide.InsertKeyFrame(1, new Vector3(Math.Sign(toEdge) * 20f, 0f, 0f), curve);
            visual.StartAnimation("Translation", slide);

            batch.Completed += (_, _) =>
            {
                if (!DismissStates.TryGetValue(pane, out var state) || state.Generation != generation) return;
                visual.StopAnimation(nameof(Visual.Opacity));
                visual.StopAnimation("Translation");
                visual.Opacity = (float)pane.Opacity;
                onHidden();
            };
            batch.End();
        }
        catch (System.Runtime.InteropServices.COMException)
        {
            onHidden();
        }
    }

    internal static void AttachTactilePress(FrameworkElement? target, float pressedScale = 0.978f)
    {
        if (target is null) return;
        var state = PressStates.GetOrCreateValue(target);
        if (state.Attached) return;
        state.Attached = true;

        void AnimateScale(float to, int ms)
        {
            if (!target.IsLoaded || target.XamlRoot is null) return;
            try
            {
                var visual = ElementCompositionPreview.GetElementVisual(target);
                if (!CanAnimate)
                {
                    visual.StopAnimation(nameof(Visual.Scale));
                    visual.Scale = Vector3.One;
                    return;
                }
                visual.CenterPoint = new Vector3((float)(target.ActualWidth * .5), (float)(target.ActualHeight * .5), 0f);
                var anim = visual.Compositor.CreateVector3KeyFrameAnimation();
                anim.Duration = TimeSpan.FromMilliseconds(ms);
                anim.StopBehavior = AnimationStopBehavior.SetToFinalValue;
                anim.InsertKeyFrame(1, new Vector3(to, to, 1f), EaseOut(visual.Compositor));
                visual.StartAnimation(nameof(Visual.Scale), anim);
            }
            catch (System.Runtime.InteropServices.COMException) { }
        }

        target.AddHandler(UIElement.PointerPressedEvent, new PointerEventHandler((_, _) => AnimateScale(pressedScale, 80)), true);
        target.AddHandler(UIElement.PointerReleasedEvent, new PointerEventHandler((_, _) => AnimateScale(1f, 170)), true);
        target.AddHandler(UIElement.PointerExitedEvent, new PointerEventHandler((_, _) => AnimateScale(1f, 170)), true);
        target.AddHandler(UIElement.PointerCanceledEvent, new PointerEventHandler((_, _) => AnimateScale(1f, 170)), true);
    }
}
