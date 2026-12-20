using Fileway.App.Views;
using Fileway.Core.Contracts;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private CinemaWindow? _cinema;

    private void OpenCinema_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || _connecting || ConnectionPanel.Visibility == Visibility.Visible ||
            _session is not { } session || _files is not ICinemaService service || _playback is null) return;
        CloseSidebarOverlay();
        try
        {
            if (_cinema is null)
            {
                var cinema = new CinemaWindow(session, service, _playback);
                _cinema = cinema;
                cinema.Closed += (_, _) => { if (_cinema == cinema) _cinema = null; };
            }
            if (_cinema.AppWindow.Presenter is OverlappedPresenter { State: OverlappedPresenterState.Minimized } presenter)
                presenter.Restore();
            _cinema.Activate();
        }
        catch (Exception)
        {
            CloseCinema();
            SetNotice("影视中心未能打开", "请重试，或检查当前连接。", InfoBarSeverity.Error);
        }
    }

    private void CloseCinema()
    {
        var window = _cinema;
        _cinema = null;
        window?.CloseForAccountChange();
    }
}
