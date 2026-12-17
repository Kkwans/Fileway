using System.Globalization;
using Fileway.App.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App.Views;

public sealed partial class PdfWindow
{
    private static string Copy(string chinese, string english) => Localization.IsEnglish ? english : chinese;

    private readonly TextBlock _pageLabel = new()
    {
        Text = "—", MinWidth = 60, TextAlignment = TextAlignment.Center,
        Style = SurfaceGeometry.Style("FwToolbarTextStyle"),
    };
    private readonly TextBlock _zoomLabel = new() { Text = "—", MinWidth = 42, TextAlignment = TextAlignment.Center };
    private readonly Flyout _jumpMenu = new() { Placement = FlyoutPlacementMode.Bottom };
    private readonly Flyout _zoomMenu = new() { Placement = FlyoutPlacementMode.Bottom };
    private Button _jump = null!;
    private Button _zoomMenuButton = null!;
    private Button _zoomOut = null!;
    private Button _zoomIn = null!;
    private Control? _jumpReturnFocus;
    private bool _jumpCommitted;

    private Border BuildToolbar()
    {
        _jump = ReadoutButton("PdfPagePicker", Copy("跳转到页面", "Go to page"), _pageLabel, _jumpMenu);
        AutomationProperties.SetAutomationId(_pageLabel, "PdfPageLabel");
        AutomationProperties.SetAcceleratorKey(_jump, "Ctrl+G");
        ToolTipService.SetToolTip(_jump, Copy("跳转到页面 (Ctrl+G)", "Go to page (Ctrl+G)"));
        _jumpMenu.Opening += (_, _) => PopulateJumpMenu();
        _jumpMenu.Closed += (_, _) => RestoreJumpFocus();

        _zoomOut = CommandButton("PdfZoomOut", Copy("缩小", "Zoom out"), "minus", () => StepZoom(false));
        _zoomIn = CommandButton("PdfZoomIn", Copy("放大", "Zoom in"), "plus", () => StepZoom(true));
        _zoomMenuButton = ReadoutButton("PdfZoomPicker", Copy("缩放选项", "Zoom options"), _zoomLabel, _zoomMenu);
        var modes = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4 };
        modes.Children.Add(_fit);
        modes.Children.Add(_actual);
        _zoomMenu.Content = modes;

        var actions = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 4, VerticalAlignment = VerticalAlignment.Center,
        };
        actions.Children.Add(_previous);
        actions.Children.Add(_jump);
        actions.Children.Add(_next);
        actions.Children.Add(new Border
        {
            Width = 1, Height = 18, Margin = new Thickness(8, 0, 8, 0),
            VerticalAlignment = VerticalAlignment.Center, Style = SurfaceGeometry.Style("FwDividerStrongStyle"),
        });
        actions.Children.Add(_zoomOut);
        actions.Children.Add(_zoomMenuButton);
        actions.Children.Add(_zoomIn);
        return new Border
        {
            Style = SurfaceGeometry.Style("FwViewerCommandStripStyle"), Padding = new Thickness(14, 5, 14, 5),
            Child = actions,
        };
    }

    private static Button ReadoutButton(string id, string name, TextBlock readout, Flyout flyout)
    {
        var contents = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5 };
        contents.Children.Add(readout);
        contents.Children.Add(new FontIcon { Glyph = "\uE70D", FontSize = 10, VerticalAlignment = VerticalAlignment.Center });
        var button = new Button
        {
            Content = contents, Flyout = flyout, Style = SurfaceGeometry.Style("FwTextIconButtonStyle"),
            Height = 36, MinHeight = 36,
        };
        AutomationProperties.SetAutomationId(button, id);
        AutomationProperties.SetName(button, name);
        ToolTipService.SetToolTip(button, name);
        return button;
    }

    private static Button CommandButton(string id, string label, string icon, Action click, bool reverseIcon = false)
    {
        var glyph = new LucideIcon { IconName = icon, Width = 18, Height = 18, Style = SurfaceGeometry.Style("FwPrimaryIconStyle") };
        if (reverseIcon) glyph.RenderTransform = new RotateTransform { Angle = 180, CenterX = 9, CenterY = 9 };
        var button = new Button
        {
            Style = SurfaceGeometry.Style("FwIconButtonStyle"), Width = 36, Height = 36, Content = glyph,
        };
        AutomationProperties.SetAutomationId(button, id);
        AutomationProperties.SetName(button, label);
        ToolTipService.SetToolTip(button, label);
        button.Click += (_, _) => click();
        return button;
    }

    private void AttachNavigationShortcuts(Grid root)
    {
        var goToPage = new KeyboardAccelerator { Key = VirtualKey.G, Modifiers = VirtualKeyModifiers.Control };
        goToPage.Invoked += (_, args) =>
        {
            if (!_jump.IsEnabled || _closed || _zoomMenu.IsOpen) return;
            args.Handled = true;
            if (_jumpMenu.IsOpen) return;
            _jumpReturnFocus = root.XamlRoot is { } xamlRoot ? FocusManager.GetFocusedElement(xamlRoot) as Control : null;
            _jumpMenu.ShowAt(_jump);
        };
        root.KeyboardAccelerators.Add(goToPage);
    }

    private void PopulateJumpMenu()
    {
        if (_closed || _rendering || _document is not { } document || _visibleIndex is not { } page) return;
        _jumpCommitted = false;
        var body = new StackPanel { Width = 228, Spacing = 10 };
        var title = new TextBlock
        {
            Text = Copy("跳转到页面", "Go to page"),
            Style = SurfaceGeometry.Style("FwToolbarTextStyle"),
        };
        var range = Copy($"输入 1 至 {document.PageCount} 之间的页码。", $"Enter a page number from 1 to {document.PageCount}.");
        var pageInput = new TextBox
        {
            Text = (page + 1).ToString(CultureInfo.CurrentCulture), MaxLength = 12,
            PlaceholderText = Copy("页码", "Page number"),
            InputScope = new InputScope { Names = { new InputScopeName { NameValue = InputScopeNameValue.Number } } },
        };
        var hint = new TextBlock
        {
            Text = range, TextWrapping = TextWrapping.Wrap,
            Style = SurfaceGeometry.Style("FwToolbarTextStyle"),
        };
        var go = new Button
        {
            Content = Copy("跳转", "Go"), Style = SurfaceGeometry.Style("FwPrimaryButtonStyle"),
            HorizontalAlignment = HorizontalAlignment.Stretch, IsEnabled = false,
        };
        AutomationProperties.SetAutomationId(pageInput, "PdfPageInput");
        AutomationProperties.SetName(pageInput, Copy("目标页码", "Page number"));
        AutomationProperties.SetHelpText(pageInput, range);
        AutomationProperties.SetAutomationId(go, "PdfConfirmPageJump");

        bool Target(out uint index)
        {
            index = 0;
            var candidate = pageInput.Text.Trim();
            // Leave room for a pasted out-of-range number, then reject it rather
            // than having the text box silently turn 5000 into valid page 500.
            if (candidate.Length > 3 || !uint.TryParse(candidate, NumberStyles.None, CultureInfo.CurrentCulture, out var value) ||
                value == 0 || value > document.PageCount) return false;
            index = value - 1;
            return true;
        }
        void Jump()
        {
            if (_closed || _rendering || _document != document || !Target(out var index)) return;
            _jumpCommitted = true;
            _jumpMenu.Hide();
            if (index == _visibleIndex) FocusViewport();
            else StartRender(index);
        }
        pageInput.TextChanged += (_, _) => go.IsEnabled = Target(out _);
        pageInput.KeyDown += (_, args) =>
        {
            if (args.Key != VirtualKey.Enter) return;
            args.Handled = true;
            Jump();
        };
        pageInput.Loaded += (_, _) => pageInput.DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
        {
            if (_closed || !_jumpMenu.IsOpen || !ReferenceEquals(_jumpMenu.Content, body)) return;
            pageInput.Focus(FocusState.Keyboard);
            pageInput.SelectAll();
        });
        go.Click += (_, _) => Jump();
        body.Children.Add(title);
        body.Children.Add(pageInput);
        body.Children.Add(hint);
        body.Children.Add(go);
        go.IsEnabled = Target(out _);
        _jumpMenu.Content = body;
    }

    private void RestoreJumpFocus()
    {
        var focusTarget = _jumpCommitted ? _scroll : _jumpReturnFocus;
        var fromJump = _jumpCommitted;
        _jumpReturnFocus = null;
        if (_closed || focusTarget is null) return;
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
        {
            if (_closed || _jumpMenu.IsOpen || !focusTarget.IsEnabled || focusTarget.XamlRoot is not { } root) return;
            var focused = FocusManager.GetFocusedElement(root);
            if (focused is null || ReferenceEquals(focused, _jump) ||
                focused is FrameworkElement element && element.XamlRoot is null)
                focusTarget.Focus(fromJump ? FocusState.Programmatic : FocusState.Keyboard);
        });
    }

    private void UpdateZoomReadout()
    {
        var available = _visibleIndex is not null;
        _zoomLabel.Text = available
            ? (_scroll.ZoomFactor * _layoutScale * 100).ToString("0", CultureInfo.CurrentCulture) + "%"
            : "—";
        AutomationProperties.SetHelpText(_zoomMenuButton, available
            ? Copy($"当前缩放 {_zoomLabel.Text}", $"Current zoom {_zoomLabel.Text}") : string.Empty);
        _zoomOut.IsEnabled = available && !_rendering && _scroll.ZoomFactor > _scroll.MinZoomFactor + 0.0001;
        _zoomIn.IsEnabled = available && !_rendering && _scroll.ZoomFactor < _scroll.MaxZoomFactor - 0.0001;
    }
}
