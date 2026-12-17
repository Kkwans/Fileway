using Fileway.Core.Contracts;
using Fileway.App.MediaSurfaces;
using Fileway.App.Windowing;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
namespace Fileway.App;

public sealed partial class MainWindow : Window, IDisposable
{
    private readonly FramelessWindowChrome _chrome;
    private readonly Microsoft.UI.Dispatching.DispatcherQueue _shutdownDispatcher;
    private bool _applicationTitleActive;

    public MainWindow()
    {
        InitializeComponent();
        _shutdownDispatcher = DispatcherQueue;
        _chrome = new FramelessWindowChrome(this, AppTitleBar, recordShutdownStages: true);
        _chrome.CloseRequested += Chrome_CloseRequested;
        _chrome.ExitRequested += Chrome_ExitRequested;
        AppWindow.SetIcon(Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico"));
        var scale = NativeVideoWindow.GetDpiForWindow(WinRT.Interop.WindowNative.GetWindowHandle(this)) / 96d;
        var work = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        var margin = (int)Math.Round(24 * scale);
        var defaultWidth = Math.Min((int)Math.Round(1120 * scale), Math.Max(1, work.Width - margin * 2));
        var defaultHeight = Math.Min((int)Math.Round(760 * scale), Math.Max(1, work.Height - margin * 2));
        var x = work.X + (work.Width - defaultWidth) / 2;
        var y = work.Y + (work.Height - defaultHeight) / 2;
        var width = defaultWidth;
        var height = defaultHeight;
        var windowState = UiPreferences.LoadWindowState();
        var bounds = windowState.Bounds;
        if (bounds is { Width: >= 800, Height: >= 600 } saved)
        {
            try
            {
                var area = DisplayArea.GetFromPoint(new Windows.Graphics.PointInt32(saved.X + saved.Width / 2, saved.Y + saved.Height / 2), DisplayAreaFallback.Primary).WorkArea;
                width = Math.Min(saved.Width, area.Width);
                height = Math.Min(saved.Height, area.Height);
                x = Math.Clamp(saved.X, area.X, area.X + area.Width - width);
                y = Math.Clamp(saved.Y, area.Y, area.Y + area.Height - height);
            }
            catch (Exception)
            {
                x = work.X + (work.Width - defaultWidth) / 2;
                y = work.Y + (work.Height - defaultHeight) / 2;
                width = defaultWidth;
                height = defaultHeight;
            }
        }
        AppWindow.MoveAndResize(new Windows.Graphics.RectInt32(x, y, width, height));
        if (windowState.Maximized && AppWindow.Presenter is OverlappedPresenter presenter)
        {
            try { presenter.Maximize(); } catch (Exception) { }
        }
        RootFrame.Navigate(typeof(MainPage));
        ((MainPage)RootFrame.Content).AttachTitleBar(AppTitleBar, CompactNoticeLayer);
        InitializeAppearance();
        Closed += MainWindow_Closed;
        // MainPage loads the saved UI language before the first caption update.
        _applicationTitleActive = true;
        Localization.CultureChanged += RefreshApplicationTitle;
        RefreshApplicationTitle();
    }
    private void RefreshApplicationTitle()
    {
        if (!_shutdownDispatcher.HasThreadAccess)
        {
            _shutdownDispatcher.TryEnqueue(RefreshApplicationTitle);
            return;
        }
        if (!_applicationTitleActive) return;
        var chinese = !Localization.IsEnglish;
        var title = chinese ? "栖卷" : "Fileway";
        if (Title != title) Title = title;
        AppTitleBar.Caption = title;
    }

    private void StopApplicationTitleRefresh()
    {
        _applicationTitleActive = false;
        Localization.CultureChanged -= RefreshApplicationTitle;
    }

    public Task SetServicesAsync(IConnectionService connection, IFileRepository files, IImageContentService images,
        IPlaybackService playback, IConnectionCatalog catalog, IThumbnailContentService? thumbnails = null,
        ITextContentService? texts = null, IArchiveBrowseService? archiveBrowse = null, IFileBytesService? fileBytes = null,
        IStorageAnalysisService? storageAnalysis = null, IAccountSecurityService? accountSecurity = null)
        => ((MainPage)RootFrame.Content).SetServicesAsync(connection, files, images, playback, catalog, thumbnails, texts, archiveBrowse, fileBytes, storageAnalysis, accountSecurity);
    public void SetDownloadService(IDownloadService downloads)
        => ((MainPage)RootFrame.Content).SetDownloadService(downloads);
    public void SetUploadService(IUploadService uploads)
        => ((MainPage)RootFrame.Content).SetUploadService(uploads, AppWindow.Id);
    public void SetStorageSettings(ILocalStorageSettingsService settings)
        => ((MainPage)RootFrame.Content).SetStorageSettings(settings, WinRT.Interop.WindowNative.GetWindowHandle(this));
    public void SetLocalServerManagement(ILocalServerManagementService service)
        => ((MainPage)RootFrame.Content).SetLocalServerManagement(service);
    public void ShowStorageWarning(string message) => ((MainPage)RootFrame.Content).ShowStorageWarning(message);
    public void RequestShutdown() => ((MainPage)RootFrame.Content).BeginShutdown();
    internal Task ClosePdfViewersAsync() => ((MainPage)RootFrame.Content).ClosePdfViewersAsync();
    internal (string Name, string Reason)[] AdmitExplicitExit() => ((MainPage)RootFrame.Content).AdmitExplicitExit();
    internal Task ShowExitDraftProtectionAsync((string Name, string Reason)[] drafts) =>
        ((MainPage)RootFrame.Content).ShowExitDraftProtectionAsync(drafts);
    public void CompleteShutdown() => ((MainPage)RootFrame.Content).Shutdown();
    public void PrepareForClose()
    {
        StopApplicationTitleRefresh();
        DisposeAppearance();
        // MicaBackdrop owns a composition target callback. Release it while
        // the Window is still alive instead of letting XAML tear it down from
        // inside the native destroy path.
        SystemBackdrop = null;
        _chrome.PrepareForClose();
    }
    public event EventHandler? CloseRequested;
    public event EventHandler? ExitRequested;
    public Task WaitForConnectionAsync() => ((MainPage)RootFrame.Content).ConnectionCompletion;
    internal void ShowStartupError(StartupFailureKind reason) => ((MainPage)RootFrame.Content).ShowStartupError(reason);
    public void ShowFileOpenError(string name, string message) => ((MainPage)RootFrame.Content).ShowFileOpenError(name, message);
    private void SaveWindowBounds()
    {
        try
        {
            if (AppWindow.Presenter is not OverlappedPresenter presenter) return;
            if (presenter.State == OverlappedPresenterState.Maximized)
            {
                UiPreferences.SaveWindowState(null, maximized: true);
                return;
            }
            if (presenter.State != OverlappedPresenterState.Restored) return;
            var size = AppWindow.Size;
            if (size.Width < 800 || size.Height < 600) return;
            var position = AppWindow.Position;
            UiPreferences.SaveWindowState(new WindowBounds(position.X, position.Y, size.Width, size.Height), maximized: false);
        }
        catch (Exception) { }
    }

    private void Chrome_CloseRequested(object? sender, EventArgs args) { SaveWindowBounds(); CloseRequested?.Invoke(this, args); }
    private void Chrome_ExitRequested(object? sender, EventArgs args) => ExitRequested?.Invoke(this, args);

    private void MainWindow_Closed(object sender, WindowEventArgs args)
    {
        StopApplicationTitleRefresh();
        SaveWindowBounds();
        var uiThread = _shutdownDispatcher.HasThreadAccess;
        ShutdownDiagnostics.Record(ShutdownDiagnosticStage.MainWindowClosedEntered, uiThread);
        // All content and native resources are released before Close. The
        // Closed callback only records the boundary; it must not re-enter the
        // XAML tree while native destruction is still unwinding.
        ShutdownDiagnostics.Record(ShutdownDiagnosticStage.MainWindowClosedReturned, uiThread);
    }

    public void Dispose()
    {
        StopApplicationTitleRefresh();
        _chrome.CloseRequested -= Chrome_CloseRequested;
        _chrome.ExitRequested -= Chrome_ExitRequested;
        _chrome.Dispose();
        if (RootFrame.Content is MainPage page) page.Shutdown();
        GC.SuppressFinalize(this);
    }
}
