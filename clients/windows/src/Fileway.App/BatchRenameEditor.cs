using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

internal sealed class BatchRenameEditor
{
    private readonly RemoteFile[] _files;
    private readonly Dictionary<int, string> _overrides = [];
    private readonly ChoiceBox _rule = new();
    private readonly TextBox _text = Field("规则文字");
    private readonly TextBox _search = Field("查找文字");
    private readonly TextBox _start = Field("起始序号", "1");
    private readonly TextBox _padding = Field("最少位数", "3");
    private readonly CheckBox _keepExtension = new() { Content = "保留文件扩展名", IsChecked = true };
    private readonly TextBlock _count = new() { TextWrapping = TextWrapping.Wrap };
    private readonly ListView _list = new() { Height = 164, SelectionMode = ListViewSelectionMode.Single };
    private readonly TextBox _manual = Field("单独修改所选项");
    private readonly Button _reset = new() { Content = "恢复规则", Style = SurfaceGeometry.Style("FwSecondaryButtonStyle") };
    private readonly TextBlock _selected = new() { TextWrapping = TextWrapping.Wrap, Style = SurfaceGeometry.Style("FwCaptionTextStyle") };
    private readonly StackPanel _number = new() { Orientation = Orientation.Horizontal, Spacing = 8 };
    private RenameChange[] _changes = [];
    private bool _updating;

    internal ContentDialog Dialog { get; }
    internal BatchRenameItem[] Changes => _changes.Where(change => change.Changed)
        .Select(change => new BatchRenameItem(change.Source, change.Name)).ToArray();

    internal BatchRenameEditor(FrameworkElement anchor, RemoteFile[] files)
    {
        _files = files;
        foreach (var rule in new[] { "添加前缀", "添加后缀", "替换文字", "连续编号" }) _rule.Items.Add(rule);
        _rule.SelectedIndex = 0;
        _start.Width = 120;
        _padding.Width = 100;
        _number.Children.Add(_start);
        _number.Children.Add(_padding);
        var panel = new StackPanel { Spacing = 8, MinWidth = 340, MaxWidth = 460 };
        panel.Children.Add(DialogOrdering.FieldRow("命名规则", _rule, 80));
        panel.Children.Add(_search);
        panel.Children.Add(_text);
        panel.Children.Add(_number);
        panel.Children.Add(_keepExtension);
        panel.Children.Add(_count);
        panel.Children.Add(_list);
        panel.Children.Add(_selected);
        var manual = new Grid { ColumnSpacing = 8 };
        manual.ColumnDefinitions.Add(new());
        manual.ColumnDefinitions.Add(new() { Width = GridLength.Auto });
        manual.Children.Add(_manual);
        _reset.VerticalAlignment = VerticalAlignment.Bottom;
        Grid.SetColumn(_reset, 1);
        manual.Children.Add(_reset);
        panel.Children.Add(manual);
        ToolTipService.SetToolTip(_reset, "取消当前项目的手动调整，重新应用规则");
        AutomationProperties.SetName(_list, "原名与新名，选择项目后可单独修改");
        AutomationProperties.SetAutomationId(_list, "BatchRenameDifferences");
        AutomationProperties.SetAutomationId(_rule, "BatchRenameRule");
        Dialog = new ContentDialog
        {
            Title = $"批量重命名 {files.Length} 项", PrimaryButtonText = "检查服务器冲突", CloseButtonText = "取消",
            Content = new ScrollViewer { Content = panel, MaxHeight = DialogOrdering.ContentMaxHeight(anchor, 580) },
        };
        _rule.SelectionChanged += (_, _) => Preview();
        foreach (var field in new[] { _text, _search, _start, _padding }) field.TextChanged += (_, _) => Preview();
        _keepExtension.Click += (_, _) => Preview();
        _list.SelectionChanged += (_, _) => { if (!_updating) ShowSelection(); };
        _manual.TextChanged += (_, _) =>
        {
            if (_updating || _list.SelectedIndex < 0 || _manual.Text == _changes[_list.SelectedIndex].Name) return;
            _overrides[_list.SelectedIndex] = _manual.Text;
            Preview();
        };
        _reset.Click += (_, _) => { _overrides.Remove(_list.SelectedIndex); Preview(); };
        Preview();
    }

    private void Preview()
    {
        if (_updating) return;
        var rule = (RenameRule)_rule.SelectedIndex;
        _text.Header = rule switch { RenameRule.Suffix => "后缀", RenameRule.Replace => "替换为（留空则删除）",
            RenameRule.Number => "编号前缀（可选）", _ => "前缀" };
        _search.Visibility = rule == RenameRule.Replace ? Visibility.Visible : Visibility.Collapsed;
        _number.Visibility = rule == RenameRule.Number ? Visibility.Visible : Visibility.Collapsed;
        _keepExtension.Visibility = rule != RenameRule.Prefix ? Visibility.Visible : Visibility.Collapsed;
        var options = new RenameOptions(rule, _text.Text, _search.Text, _start.Text, _padding.Text, _keepExtension.IsChecked == true);
        _changes = BatchRenamePolicy.Preview(_files, options, _overrides);
        int changed = _changes.Count(c => c.Changed), errors = _changes.Count(c => c.Error is not null);
        _count.Text = $"更改 {changed} · 不变 {_changes.Length - changed} · 需修正 {errors} · 手动 {_overrides.Count}";
        Dialog.IsPrimaryButtonEnabled = errors == 0 && changed > 0;
        int selected = Math.Max(0, _list.SelectedIndex);
        _updating = true;
        _list.ItemsSource = _changes.Select((c, i) =>
            $"{i + 1}. {(c.Error is null ? "" : "需修正 · ")}{c.Source.DisplayName} → {(c.Changed ? c.Name : "不变")}").ToArray();
        _list.SelectedIndex = selected;
        if (_list.IsLoaded && _list.SelectedItem is { } row) _list.ScrollIntoView(row);
        _updating = false;
        ShowSelection();
    }

    private void ShowSelection()
    {
        int index = _list.SelectedIndex;
        if (index < 0) return;
        _updating = true;
        var change = _changes[index];
        _selected.Text = $"原名  {change.Source.DisplayName}" + (change.Error is null ? "" : "\n" + change.Error);
        _reset.IsEnabled = _overrides.ContainsKey(index);
        if (_manual.Text != change.Name) _manual.Text = change.Name;
        _updating = false;
    }

    private static TextBox Field(string label, string text = "") =>
        new() { Header = label, Text = text, Style = SurfaceGeometry.Style("FwTextBoxStyle") };
}
