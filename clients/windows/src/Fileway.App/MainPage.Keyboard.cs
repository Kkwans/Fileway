using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    private bool _keyboardOpenPending;

    // GridView consumes Alt+Left/Right as a plain arrow before page-level
    // accelerators run. Only claim an unmodified history chord on a file row.
    private async void FileList_PreviewKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Handled || e.Key is not (VirtualKey.Enter or VirtualKey.Left or VirtualKey.Right) ||
            !ReferenceEquals(sender, ActiveFiles) || IsTextInput(e.OriginalSource as DependencyObject)) return;

        static bool Down(VirtualKey key) => Microsoft.UI.Input.InputKeyboardSource.GetKeyStateForCurrentThread(key)
            .HasFlag(Windows.UI.Core.CoreVirtualKeyStates.Down);
        var history = e.Key != VirtualKey.Enter;
        if (Down(VirtualKey.Menu) != history || Down(VirtualKey.Control) || Down(VirtualKey.Shift) ||
            Down(VirtualKey.LeftWindows) || Down(VirtualKey.RightWindows)) return;
        var source = e.OriginalSource as DependencyObject;
        while (source is not null && !ReferenceEquals(source, sender) && source is not SelectorItem)
        {
            if (source is ButtonBase) return;
            source = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(source);
        }
        if (source is not SelectorItem { Content: FileRow row } || sender is not ListViewBase view) return;
        if (history)
        {
            if (!CanUseFolderShortcut()) return;
            e.Handled = true;
            if (!e.KeyStatus.WasKeyDown) await NavigateHistoryAsync(forward: e.Key == VirtualKey.Right, keyboard: true);
            return;
        }
        e.Handled = true;
        if (_keyboardOpenPending || e.KeyStatus.WasKeyDown) return;
        _keyboardOpenPending = true;
        try
        {
            view.SelectedItem = row;
            await OpenSelectedAsync();
        }
        finally { _keyboardOpenPending = false; }
    }
}
