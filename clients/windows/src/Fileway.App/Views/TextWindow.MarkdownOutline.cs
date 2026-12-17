using Fileway.App.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App.Views;

public sealed partial class TextWindow
{
    private const double OutlineRailBreakpoint = 860;
    private const double OutlineRailWidth = 212;
    private ColumnDefinition? _outlineColumn;
    private Button? _outlineButton;
    private Border? _outlineRail;
    private Grid? _outlineContent;
    private ListView? _outlineList;
    private Flyout? _outlineFlyout;
    private Border? _outlinePopupSurface;
    private TextBlock? _outlineLimit;
    private bool _outlineRequested = true;
    private int _outlineDocument;

    private Button CreateOutlineButton()
    {
        var button = ViewerAction("sidebar-simple", MarkdownCopy("文档目录", "Document outline"), ToggleMarkdownOutline);
        SetLabeledMarkdownAction(button, "sidebar-simple", MarkdownCopy("目录", "Outline"), MarkdownCopy("文档目录", "Document outline"));
        AutomationProperties.SetAutomationId(button, "MarkdownOutlineButton");
        button.Visibility = Visibility.Collapsed;
        _outlineButton = button;
        return button;
    }

    private void BuildMarkdownOutline()
    {
        _outlineColumn = new ColumnDefinition { Width = new GridLength(0) };
        _editor.ColumnDefinitions.Add(_outlineColumn);
        _editor.ColumnDefinitions.Add(new ColumnDefinition());
        Grid.SetColumnSpan(_textFrame, 2);

        var title = new TextBlock { Text = MarkdownCopy("文档目录", "Document outline"),
            FontSize = 14, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Margin = new Thickness(12, 6, 4, 6),
            Style = SurfaceGeometry.Style("FwToolbarTextStyle") };
        AutomationProperties.SetHeadingLevel(title, AutomationHeadingLevel.Level2);
        var close = ViewerAction("x", MarkdownCopy("关闭目录", "Close outline"), CloseMarkdownOutline, "FwIconButtonStyle");
        close.Width = close.Height = 30;
        AutomationProperties.SetAutomationId(close, "MarkdownOutlineClose");
        var header = new Grid();
        header.ColumnDefinitions.Add(new ColumnDefinition());
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        header.Children.Add(title);
        Grid.SetColumn(close, 1);
        header.Children.Add(close);

        var list = new ListView
        {
            SelectionMode = ListViewSelectionMode.Single, IsItemClickEnabled = false, SingleSelectionFollowsFocus = false,
            HorizontalContentAlignment = HorizontalAlignment.Stretch, Padding = new Thickness(0, 2, 0, 4),
            Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent),
        };
        AutomationProperties.SetAutomationId(list, "MarkdownOutlineList");
        AutomationProperties.SetName(list, MarkdownCopy("文档标题，按回车打开位置", "Document headings, press Enter to go to a heading"));
        ScrollViewer.SetHorizontalScrollMode(list, ScrollMode.Disabled);
        ScrollViewer.SetHorizontalScrollBarVisibility(list, ScrollBarVisibility.Disabled);
        list.SelectionChanged += (_, args) =>
        {
            if (args.AddedItems.FirstOrDefault() is ListViewItem row) JumpFromOutline(row);
        };
        list.PreviewKeyDown += (_, args) =>
        {
            if (args.Key is not (VirtualKey.Enter or VirtualKey.Space) || list.XamlRoot is not { } root) return;
            for (var element = FocusManager.GetFocusedElement(root) as DependencyObject;
                element is not null && element != list; element = VisualTreeHelper.GetParent(element))
            {
                if (element is not ListViewItem row) continue;
                args.Handled = true;
                if (ReferenceEquals(list.SelectedItem, row)) JumpFromOutline(row);
                else list.SelectedItem = row;
                break;
            }
        };
        _outlineList = list;

        _outlineLimit = new TextBlock { TextWrapping = TextWrapping.Wrap, Margin = new Thickness(12, 4, 8, 8),
            Style = SurfaceGeometry.Style("FwCaptionTextStyle"), Visibility = Visibility.Collapsed };

        _outlineContent = new Grid { MinWidth = 174 };
        _outlineContent.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _outlineContent.RowDefinitions.Add(new RowDefinition());
        _outlineContent.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _outlineContent.Children.Add(header);
        Grid.SetRow(list, 1);
        _outlineContent.Children.Add(list);
        Grid.SetRow(_outlineLimit, 2);
        _outlineContent.Children.Add(_outlineLimit);

        _outlineRail = new Border
        {
            BorderThickness = new Thickness(0, 0, 1, 0), Padding = new Thickness(7, 9, 7, 0),
            Visibility = Visibility.Collapsed, Background = ThemeBrush("FwCanvasBrush"),
        };
        AutomationProperties.SetAutomationId(_outlineRail, "MarkdownOutlineRail");
        _editor.Children.Add(_outlineRail);

        _outlinePopupSurface = new Border { Padding = new Thickness(8), CornerRadius = new CornerRadius(8),
            BorderThickness = new Thickness(1), Style = SurfaceGeometry.Style("FwDocumentPanelStyle") };
        _outlineFlyout = new Flyout { Placement = FlyoutPlacementMode.BottomEdgeAlignedLeft, Content = _outlinePopupSurface };
        _outlineFlyout.Opened += (_, _) =>
        {
            if (_outlineFlyout.IsOpen) _outlineList.Focus(FocusState.Keyboard);
        };
        _outlineFlyout.Closed += (_, _) =>
        {
            if (_closed) return;
            RefreshOutlineLayout();
            var root = _outlineButton?.XamlRoot;
            if (root is not null && CanShowOutline && FocusManager.GetFocusedElement(root) is not Control { IsEnabled: true })
                _outlineButton!.Focus(FocusState.Programmatic);
        };
        _editor.SizeChanged += (_, _) => RefreshOutlineLayout();
    }

    private bool CanShowOutline => !_closed && !_editing && _showRendered &&
        _markdownEditor is { IsReady: true, View.Visibility: Visibility.Visible, View.Opacity: 1, Headings.Count: > 0 };
    private bool HasOutlineRail => _editor.ActualWidth >= OutlineRailBreakpoint;
    private bool OutlineHasFocus()
    {
        if (_outlineContent?.XamlRoot is not { } root) return false;
        for (var item = FocusManager.GetFocusedElement(root) as DependencyObject; item is not null; item = VisualTreeHelper.GetParent(item))
            if (ReferenceEquals(item, _outlineContent)) return true;
        return false;
    }

    private void RefreshOutlineTheme()
    {
        if (_outlineRail is null) return;
        _outlineRail.Background = ThemeBrush("FwCanvasBrush");
        _outlineRail.BorderBrush = ThemeBrush("FwStrokeBrush");
    }

    private void RefreshOutlineEntries(MarkdownVisualEditor editor)
    {
        var list = _outlineList!;
        _outlineDocument = editor.OutlineDocument;
        list.Items.Clear();
        var headings = editor.Headings;
        var minimum = headings.Count == 0 ? 1 : headings.Min(x => x.Level);
        for (var index = 0; index < headings.Count; index++)
        {
            var heading = headings[index];
            var title = string.IsNullOrWhiteSpace(heading.Title) ? MarkdownCopy("未命名标题", "Untitled heading") : heading.Title;
            var row = new ListViewItem
            {
                Tag = index, MinHeight = 33, HorizontalContentAlignment = HorizontalAlignment.Stretch,
                Padding = new Thickness(8 + 12 * Math.Min(3, heading.Level - minimum), 5, 8, 5),
                Content = new TextBlock
                {
                    Text = title, TextTrimming = TextTrimming.CharacterEllipsis,
                    TextWrapping = TextWrapping.Wrap, MaxLines = 2,
                    Style = SurfaceGeometry.Style("FwToolbarTextStyle"),
                    FontWeight = heading.Level == minimum ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal,
                    FontSize = 13,
                },
            };
            AutomationProperties.SetName(row, MarkdownCopy($"第 {heading.Level} 级，{title}", $"Level {heading.Level}, {title}"));
            ToolTipService.SetToolTip(row, title);
            list.Items.Add(row);
        }
        _outlineLimit!.Text = MarkdownCopy($"仅显示前 {MarkdownVisualEditor.MaximumOutlineHeadings} 个标题", $"Showing the first {MarkdownVisualEditor.MaximumOutlineHeadings} headings");
        _outlineLimit.Visibility = editor.OutlineTruncated ? Visibility.Visible : Visibility.Collapsed;
        RefreshOutlineLayout();
    }

    private void RefreshOutlineLayout()
    {
        if (_outlineRail is null || _outlineColumn is null || _outlineButton is null) return;
        var available = CanShowOutline;
        var showRail = available && HasOutlineRail && _outlineRequested;
        var popup = _outlineFlyout!;
        var railWasVisible = _outlineRail.Visibility == Visibility.Visible;
        var dismissedRail = !showRail && railWasVisible && OutlineHasFocus();
        var popupHadFocus = popup.IsOpen && OutlineHasFocus();
        if ((!available || HasOutlineRail) && popup.IsOpen) popup.Hide();
        if (showRail && _outlineRail.Child is null)
        {
            _outlinePopupSurface!.Child = null;
            _outlineContent!.Width = double.NaN;
            _outlineContent.RequestedTheme = ElementTheme.Default;
            _outlineContent.MaxHeight = double.PositiveInfinity;
            _outlineRail.Child = _outlineContent;
        }
        _outlineRail.Visibility = showRail ? Visibility.Visible : Visibility.Collapsed;
        _outlineColumn.Width = new GridLength(showRail ? OutlineRailWidth : 0);
        _outlineButton.Visibility = available ? Visibility.Visible : Visibility.Collapsed;
        AutomationProperties.SetItemStatus(_outlineButton, showRail || popup.IsOpen
            ? MarkdownCopy("已展开", "Expanded") : MarkdownCopy("已折叠", "Collapsed"));
        if (available && (dismissedRail || (popupHadFocus && HasOutlineRail)))
            _outlineButton.Focus(FocusState.Programmatic);
    }

    private void ToggleMarkdownOutline()
    {
        if (!CanShowOutline || _outlineButton is null || _outlineFlyout is null || _outlineRail is null) return;
        if (HasOutlineRail)
        {
            _outlineRequested = !_outlineRequested;
            RefreshOutlineLayout();
            return;
        }
        if (_outlineFlyout.IsOpen) { CloseMarkdownOutline(); return; }
        _outlineRail.Child = null;
        _outlineContent!.Width = 264;
        _outlineContent.RequestedTheme = _windowRoot.ActualTheme;
        _outlineContent.MaxHeight = Math.Clamp(_editor.ActualHeight - 36, 164, 436);
        _outlinePopupSurface!.RequestedTheme = _windowRoot.ActualTheme;
        _outlinePopupSurface.Child = _outlineContent;
        _outlineFlyout.ShowAt(_outlineButton);
        RefreshOutlineLayout();
    }

    private void CloseMarkdownOutline()
    {
        if (_outlineFlyout is { IsOpen: true } popup) popup.Hide();
        else _outlineRequested = false;
        RefreshOutlineLayout();
        _outlineButton?.Focus(FocusState.Programmatic);
    }

    private void JumpFromOutline(ListViewItem row)
    {
        if (row.Tag is not int index || !CanShowOutline || _markdownEditor is not { } editor ||
            !editor.JumpToHeading(index, _outlineDocument)) return;
        if (_outlineFlyout is { IsOpen: true }) CloseMarkdownOutline();
    }
}
