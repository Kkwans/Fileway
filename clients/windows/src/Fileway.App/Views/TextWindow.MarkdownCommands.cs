using Fileway.App.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;

namespace Fileway.App.Views;

public sealed partial class TextWindow
{
    private static string MarkdownCopy(string chinese, string english) => Localization.IsEnglish ? english : chinese;

    private FrameworkElement? _formatGroup;
    private readonly List<Button> _formatButtons = [];
    private bool _formatInFlight;

    private Grid BuildMarkdownToolbar(StackPanel left)
    {
        left.Children.Add(CreateOutlineButton());
        left.Children.Add(_renderButton);
        left.Children.Add(BuildMarkdownFormats());
        left.Children.Add(new Border
        {
            Width = 1, Height = 16, Margin = new Thickness(4, 0, 4, 0),
            VerticalAlignment = VerticalAlignment.Center, Style = SurfaceGeometry.Style("FwDividerStrongStyle"),
        });
        left.Children.Add(_findButton);
        left.Children.Add(_wrapButton);
        left.Children.Add(_copyButton);

        SetLabeledMarkdownAction(_editButton, "pencil-simple", MarkdownCopy("编辑", "Edit"), MarkdownCopy("编辑文本", "Edit document"));
        SetLabeledMarkdownAction(_saveButton, "floppy-disk", MarkdownCopy("保存", "Save"), MarkdownCopy("保存修改", "Save changes"));
        SetLabeledMarkdownAction(_discardButton, "x", MarkdownCopy("放弃", "Discard"), MarkdownCopy("放弃修改", "Discard changes"));
        var mutations = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center,
        };
        mutations.Children.Add(_discardButton);
        mutations.Children.Add(_saveButton);
        mutations.Children.Add(_editButton);

        var commands = new Grid
        {
            Padding = new Thickness(16, 5, 16, 5), MinHeight = 46, ColumnSpacing = 12,
        };
        commands.ColumnDefinitions.Add(new ColumnDefinition());
        commands.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var reading = new ScrollViewer
        {
            Content = left, IsTabStop = false, HorizontalScrollMode = ScrollMode.Enabled, HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
            VerticalScrollMode = ScrollMode.Disabled, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
        };
        commands.Children.Add(reading);
        Grid.SetColumn(mutations, 1);
        commands.Children.Add(mutations);
        return commands;
    }

    private FrameworkElement BuildMarkdownFormats()
    {
        var group = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, Visibility = Visibility.Collapsed };
        AutomationProperties.SetAutomationId(group, "MarkdownFormatCommands");
        AutomationProperties.SetName(group, MarkdownCopy("文字格式", "Text formatting"));
        group.Children.Add(new Border
        {
            Width = 1, Height = 16, Margin = new Thickness(4, 0, 4, 0),
            VerticalAlignment = VerticalAlignment.Center, Style = SurfaceGeometry.Style("FwDividerStrongStyle"),
        });
        Add(MarkdownVisualEditor.Format.Bold, "MarkdownBold", "B", MarkdownCopy("加粗", "Bold"), bold: true);
        Add(MarkdownVisualEditor.Format.Italic, "MarkdownItalic", "I", MarkdownCopy("斜体", "Italic"), italic: true);
        Add(MarkdownVisualEditor.Format.OrderedList, "MarkdownOrderedList", "≡", MarkdownCopy("有序列表", "Numbered list"), list: "1");
        Add(MarkdownVisualEditor.Format.BulletList, "MarkdownBulletList", "≡", MarkdownCopy("无序列表", "Bulleted list"), list: "•");
        return _formatGroup = group;

        void Add(MarkdownVisualEditor.Format action, string id, string symbol, string name,
            bool bold = false, bool italic = false, string? list = null)
        {
            var glyph = new TextBlock
            {
                Text = symbol, FontSize = 18,
                FontWeight = bold ? Microsoft.UI.Text.FontWeights.Bold : Microsoft.UI.Text.FontWeights.Normal,
                FontStyle = italic ? Windows.UI.Text.FontStyle.Italic : Windows.UI.Text.FontStyle.Normal,
                VerticalAlignment = VerticalAlignment.Center,
            };
            UIElement visual = glyph;
            if (list is not null)
            {
                var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 2, VerticalAlignment = VerticalAlignment.Center };
                row.Children.Add(new TextBlock { Text = list, FontSize = 10, VerticalAlignment = VerticalAlignment.Center });
                row.Children.Add(glyph);
                visual = row;
            }
            var button = new Button
            {
                Content = visual, Style = SurfaceGeometry.Style("FwTextIconButtonStyle"),
                Width = 36, Height = 36, MinHeight = 36, Padding = new Thickness(0),
            };
            AutomationProperties.SetAutomationId(button, id);
            AutomationProperties.SetName(button, name);
            ToolTipService.SetToolTip(button, name);
            button.Click += (_, _) => _ = ApplyMarkdownFormatAsync(action);
            _formatButtons.Add(button);
            group.Children.Add(button);
        }
    }

    private void RefreshMarkdownFormats()
    {
        if (_formatGroup is null) return;
        var active = !_closed && _editing && _visualEditing &&
            _markdownEditor is { IsReady: true, View.Visibility: Visibility.Visible, View.Opacity: 1 };
        _formatGroup.Visibility = active ? Visibility.Visible : Visibility.Collapsed;
        var enabled = active && !_saving && !_confirmingClose && !_switchingMarkdown && !_formatInFlight;
        foreach (var button in _formatButtons) button.IsEnabled = enabled;
    }

    private async Task ApplyMarkdownFormatAsync(MarkdownVisualEditor.Format action)
    {
        if (_closed || !_editing || !_visualEditing || _saving || _confirmingClose || _switchingMarkdown ||
            _formatInFlight || _markdownEditor is not { IsReady: true } editor) return;
        _formatInFlight = true;
        UpdateCommands();
        try
        {
            // Restore native WebView focus, not just the contenteditable DOM.
            // Unlike a direct click inside the browser, this command starts
            // from the WinUI chrome in a different focus scope.
            editor.View.Focus(FocusState.Programmatic);
            var applied = await editor.FormatAsync(action, _lifetime.Token);
            if (!applied && !_closed && _visualEditing && ReferenceEquals(_markdownEditor, editor))
                ShowToast(MarkdownCopy("当前选区无法应用此格式。", "This format can't be applied to the current selection."));
        }
        catch (OperationCanceledException) when (_closed) { }
        catch (Exception)
        {
            if (!_closed && _visualEditing && ReferenceEquals(_markdownEditor, editor))
                ShowBanner(MarkdownCopy("未能确认格式命令。请查看当前草稿，不要重复提交。", "Could not confirm the format. Check the draft before retrying."), error: true);
        }
        finally
        {
            _formatInFlight = false;
            if (!_closed) UpdateCommands();
        }
    }

    private static Border BuildMarkdownStatus(Grid metadata)
    {
        if (metadata.Children[1] is TextBlock summary) summary.HorizontalAlignment = HorizontalAlignment.Right;
        var bar = new Border
        {
            BorderThickness = new Thickness(0, 1, 0, 0), Padding = new Thickness(16, 5, 16, 5),
            MinHeight = 32, Child = metadata,
        };
        AutomationProperties.SetAutomationId(bar, "MarkdownDocumentStatus");
        return bar;
    }

    private void SetMarkdownViewAction(bool rendered)
    {
        var label = rendered ? MarkdownCopy("源码", "Source") :
            _editing ? MarkdownCopy("可视编辑", "Visual edit") : MarkdownCopy("阅读", "Read");
        var hint = rendered ? MarkdownCopy("切换到源码", "Switch to source") :
            _editing ? MarkdownCopy("切换到可视编辑", "Switch to visual editing") : MarkdownCopy("切换到阅读视图", "Switch to reading view");
        SetLabeledMarkdownAction(_renderButton, rendered ? "file-code" : "book-open", label, hint);
    }

    private static void SetLabeledMarkdownAction(Button button, string icon, string label, string hint)
    {
        button.ClearValue(FrameworkElement.WidthProperty);
        button.MinWidth = 62;
        button.Height = button.MinHeight = 36;
        button.Padding = new Thickness(10, 0, 10, 0);
        if (button.Content is not StackPanel { Children.Count: 2 } row ||
            row.Children[0] is not LucideActionIcon glyph || row.Children[1] is not TextBlock text)
        {
            row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
            glyph = LucideIcon.Action(icon);
            glyph.Width = glyph.Height = 16;
            glyph.SetBinding(IconElement.ForegroundProperty, new Binding { Source = button, Path = new PropertyPath(nameof(Control.Foreground)) });
            text = new TextBlock { FontSize = 13, VerticalAlignment = VerticalAlignment.Center };
            row.Children.Add(glyph);
            row.Children.Add(text);
            button.Content = row;
        }
        glyph.IconName = icon;
        if (text.Text != label) text.Text = label;
        if (AutomationProperties.GetName(button) != hint)
        {
            AutomationProperties.SetName(button, hint);
            ToolTipService.SetToolTip(button, hint);
        }
    }

    private string MarkdownStatusText(bool rendered)
    {
        if (!_editing) return rendered ? MarkdownCopy("阅读", "Reading") : MarkdownCopy("源码", "Source");
        if (_pendingSave is not null) return MarkdownCopy("保存待核对", "Save needs review");
        if (_saving) return MarkdownCopy("保存中", "Saving");
        return _dirty ? MarkdownCopy("未保存的修改", "Unsaved changes") : MarkdownCopy("编辑中", "Editing");
    }
}
