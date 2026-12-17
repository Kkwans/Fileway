using Fileway.App.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;

namespace Fileway.App.Views;

public sealed partial class TextWindow
{
    private static string MarkdownCopy(string chinese, string english) => Localization.IsEnglish ? english : chinese;

    private Grid BuildMarkdownToolbar(StackPanel left)
    {
        left.Children.Add(CreateOutlineButton());
        left.Children.Add(_renderButton);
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
