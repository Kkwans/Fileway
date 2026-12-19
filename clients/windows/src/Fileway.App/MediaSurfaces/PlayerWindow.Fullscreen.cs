using Fileway.Core.Contracts;
using Microsoft.UI.Windowing;
using Fileway.App.Windowing;

namespace Fileway.App.MediaSurfaces;

internal sealed partial class PlayerWindow
{
    private bool _fullscreenApplyingFrame;
    private bool _fullscreenBoundsFailed;
    private WindowedPlacement? _windowedPlacement;
    private bool DesiredFullscreen => AppWindow.Presenter.Kind == AppWindowPresenterKind.FullScreen;
    private bool FullscreenGeometry => DesiredFullscreen;

    private ValueTask SetNativeFullscreenAsync(bool fullscreen, CancellationToken cancellationToken) => OnUiAsync(() =>
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (_disposed || _detached || _closing || fullscreen == DesiredFullscreen) return;
        var previous = AppWindow.Presenter;
        bool? attemptedRendererState = null;

        void NotifyRenderer(bool actual)
        {
            // Do not retry a same-state notification if a subscriber throws
            // after already enqueueing it.
            attemptedRendererState = actual;
            FullscreenChanged?.Invoke(this, actual);
        }

        _responsiveness?.Record(PlaybackDiagnosticEvent.FullscreenUiEntered, fullscreen ? 1 : 0);
        _fullscreenApplyingFrame = true; _fullscreenBoundsFailed = false;
        try
        {
            if (fullscreen)
            {
                _windowedPresenter = previous as OverlappedPresenter;
                _windowedPlacement = null;
                _windowedPlacement = WindowedPlacement.Capture(_window);
                AppWindow.SetPresenter(AppWindowPresenterKind.FullScreen);
            }
            else
            {
                RestoreWindowedPresentation(_windowedPresenter ?? OverlappedPresenter.Create());
            }
            _overlay.SetFullscreen(DesiredFullscreen);
            UpdateBoundsCore();
            if (_fullscreenBoundsFailed) throw FullscreenFailure();
            NotifyRenderer(DesiredFullscreen);
            FocusVideo();
            if (!fullscreen) _windowedPlacement = null;
        }
        catch
        {
            RecordFullscreenFailure(FullscreenFailurePhase.Transition);
            try
            {
                // This can change the presenter and still fail restoring placement.
                if (previous is OverlappedPresenter presenter && _windowedPlacement is not null)
                    RestoreWindowedPresentation(presenter);
                else AppWindow.SetPresenter(previous);
            }
            catch (Exception) { RecordFullscreenFailure(FullscreenFailurePhase.Rollback); }

            bool? actual = null;
            try { actual = DesiredFullscreen; }
            catch (Exception) { RecordFullscreenFailure(FullscreenFailurePhase.ReadActual); }

            if (actual is { } current)
            {
                try { _overlay.ReconcileFullscreenPresentation(current); }
                catch (Exception) { RecordFullscreenFailure(FullscreenFailurePhase.Hud); }

                if (attemptedRendererState != current)
                {
                    try { NotifyRenderer(current); }
                    catch (Exception) { RecordFullscreenFailure(FullscreenFailurePhase.RendererNotification); }
                }
            }
            throw;
        }
        finally
        {
            _fullscreenApplyingFrame = false;
            if (_responsiveness is { } diagnostics)
            {
                try { diagnostics.Record(PlaybackDiagnosticEvent.FullscreenPresenterEnd, DesiredFullscreen ? 1 : 0); }
                catch (Exception) { RecordFullscreenFailure(FullscreenFailurePhase.DiagnosticEnd); }
            }
        }
    });

    private enum FullscreenFailurePhase { Transition, Rollback, ReadActual, Hud, RendererNotification, DiagnosticEnd }

    private void RecordFullscreenFailure(FullscreenFailurePhase phase)
    {
        // Numeric evidence in the existing opt-in ring only. Diagnostics must
        // not replace the original exception or change the displayed result.
        try { _responsiveness?.Record(PlaybackDiagnosticEvent.FullscreenTransitionFailure, (int)phase); }
        catch (Exception) { }
    }

    private void RestoreWindowedPresentation(OverlappedPresenter presenter)
    {
        if (_windowedPlacement is not { } placement) throw FullscreenFailure();
        AppWindow.SetPresenter(presenter);
        try
        {
            ApplyFramelessChrome();
            placement.Restore(_window, presenter);
        }
        finally
        {
            if (_miniMode) presenter.IsResizable = false;
        }
    }

    private static FilewayException FullscreenFailure() => new(new(ErrorCode.Unknown, "窗口显示状态未能更新，请重试全屏切换。"));
    private void FullscreenDisplayChanged()
    {
        if (!_disposed && !_detached && !_closing)
            DispatcherQueue.TryEnqueue(UpdateBounds); // Presenter owns monitor/DPI rebasing.
    }
}
