using Fileway.App.Branding;
using Microsoft.UI.Xaml.Controls;
using Microsoft.Win32;
using WinUIEx;

namespace Fileway.App.Windowing;

/// <summary>Process-owned tray lifetime; hiding a window does not retire its account or transfers.</summary>
internal sealed class ApplicationTray : IDisposable
{
    private readonly TrayIcon _icon;
    private readonly Action _show;
    private readonly Action _exit;
    private readonly Func<bool, bool> _trySaveCloseBehavior;
    // A transient read error must not undo a previously confirmed close preference.
    private bool _lastCloseToTray = true;
    private bool _disposed;
    private const string SettingsKey = @"Software\Fileway\Preview";

    internal ApplicationTray(Action show, Action exit, Func<bool, bool> trySaveCloseBehavior)
    {
        _show = show;
        _exit = exit;
        _trySaveCloseBehavior = trySaveCloseBehavior;
        _icon = new TrayIcon(1, Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico"), AppBranding.DisplayName);
        _icon.Selected += Selected;
        _icon.ContextMenu += ContextMenu;
        _icon.IsVisible = true;
    }

    internal bool CloseToTray
    {
        get
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            try
            {
                if (Registry.GetValue(@"HKEY_CURRENT_USER\" + SettingsKey, "CloseToTray", 1) is int value)
                    _lastCloseToTray = value != 0;
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException or System.Security.SecurityException)
            {
                // Preserve the last successful read/write, or the first-run default.
            }
            return _lastCloseToTray;
        }
        set
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            using var key = Registry.CurrentUser.CreateSubKey(SettingsKey);
            key.SetValue("CloseToTray", value ? 1 : 0, RegistryValueKind.DWord);
            _lastCloseToTray = value;
        }
    }

    private void Selected(object? sender, TrayIconEventArgs args)
    {
        args.Handled = true;
        _icon.CloseFlyout();
        _show();
    }

    private void ContextMenu(object? sender, TrayIconEventArgs args)
    {
        if (_disposed) return;
        args.Flyout = BuildContextMenu(() => CloseToTray, _trySaveCloseBehavior,
            () => { _icon.CloseFlyout(); _show(); },
            () => { _icon.CloseFlyout(); _exit(); },
            _show, () => !_disposed);
    }

    // Menu actions use the current in-app language at the time this menu is
    // opened. The Windows tray icon and the installed identity remain unchanged.
    internal static MenuFlyout BuildContextMenu(Func<bool> readCloseBehavior, Func<bool, bool> trySaveCloseBehavior,
        Action show, Action exit, Action recoverSave, Func<bool>? active = null)
    {
        var english = Localization.IsEnglish;
        var menu = new MenuFlyout();
        var open = new MenuFlyoutItem { Text = english ? "Open Fileway" : "打开栖卷" };
        open.Click += (_, _) => { if (active?.Invoke() != false) show(); };
        var closeBehavior = new ToggleMenuFlyoutItem
        {
            Text = Localization.T("关闭窗口后保留在托盘", english),
            IsChecked = readCloseBehavior(),
        };
        closeBehavior.Click += (_, _) =>
        {
            if (active?.Invoke() == false || trySaveCloseBehavior(closeBehavior.IsChecked)) return;
            closeBehavior.IsChecked = readCloseBehavior();
            recoverSave();
        };
        var quit = new MenuFlyoutItem { Text = english ? "Exit Fileway" : "退出栖卷" };
        quit.Click += (_, _) => { if (active?.Invoke() != false) exit(); };
        menu.Items.Add(open);
        menu.Items.Add(closeBehavior);
        menu.Items.Add(new MenuFlyoutSeparator());
        menu.Items.Add(quit);
        return menu;
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _icon.Selected -= Selected;
        _icon.ContextMenu -= ContextMenu;
        _icon.Dispose();
    }
}
