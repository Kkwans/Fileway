using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls.Trash;

public sealed partial class TrashControl
{
    private async Task RestoreSelectionAsync(TrashRow[] selection)
    {
        if (_session is not { } session || Busy) return;
        _detailsPopup?.Dispose();
        long epoch = _epoch;
        long generation = _controller.Generation;
        bool Active() => Current(epoch) && _controller.Generation == generation && _session?.Id == session.Id &&
            _session.Account == session.Account;
        var eligible = selection.Where(row => _controller.CanRestore(row.Item, Conflict)).ToArray();
        if (eligible.Length == 0) return;
        var skipped = selection.Except(eligible).ToArray();
        var repeatedPaths = eligible.GroupBy(row => row.Path, StringComparer.OrdinalIgnoreCase)
            .Where(group => group.Count() > 1).Select(group => group.Key).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var choice = new ChoiceBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        AutomationProperties.SetName(choice, "批量恢复的同名策略");
        AutomationProperties.SetAutomationId(choice, "TrashBatchRestorePolicy");
        foreach (var label in new[] { "不覆盖，报告冲突", "保留两份", "替换同名项目", "跳过同名项目" }) choice.Items.Add(label);
        choice.SelectedIndex = 0;
        var hint = new TextBlock { TextWrapping = TextWrapping.Wrap, Style = SurfaceGeometry.Style("FwCaptionTextStyle") };
        var panel = new StackPanel { Spacing = 10, MaxWidth = 460 };
        panel.Children.Add(new TextBlock { Text = $"已选 {selection.Length} 项 · 可恢复 {eligible.Length} 项 · 不提交 {skipped.Length} 项" });
        panel.Children.Add(DialogOrdering.FieldRow("原位置有同名项", choice, 110));
        panel.Children.Add(hint);
        panel.Children.Add(ReadOnlyList(eligible.Select(row => (repeatedPaths.Contains(row.Path) ? "同一位置 · " : "") + row.Path +
            " · " + row.Deleted).Concat(skipped.Select(row => $"不提交 · {row.Path} · {row.Status}"))));
        var dialog = new ContentDialog
        {
            Title = "批量恢复到原位置", Content = ScrollBatch(panel), XamlRoot = XamlRoot, RequestedTheme = ActualTheme,
            CloseButtonText = "取消", DefaultButton = ContentDialogButton.Close,
        };
        void Preview()
        {
            var policy = (FileConflictPolicy)choice.SelectedIndex;
            bool collision = policy == FileConflictPolicy.Replace && repeatedPaths.Count > 0;
            dialog.IsPrimaryButtonEnabled = !collision && eligible.All(row => _controller.CanRestore(row.Item, policy));
            dialog.PrimaryButtonText = policy == FileConflictPolicy.Replace ? $"替换并恢复 {eligible.Length} 项" : $"恢复 {eligible.Length} 项";
            hint.Text = policy switch
            {
                FileConflictPolicy.Replace when collision => "选中项目有相同的原位置。请逐项确认替换，或选择保留两份。",
                FileConflictPolicy.Replace when !dialog.IsPrimaryButtonEnabled => "当前权限或记录状态不允许替换。",
                FileConflictPolicy.Replace => "已有的同名项目将移入回收站，再恢复所选项目。",
                FileConflictPolicy.KeepBoth => "遇到同名项目时，为恢复项另取名称。",
                FileConflictPolicy.Skip => "同名记录会留在回收站，其他项目继续恢复。",
                _ => "恢复时由服务器检查原位置。遇到同名项目会报告冲突，不覆盖已有文件。",
            };
        }
        choice.SelectionChanged += (_, _) => Preview();
        Preview();
        _dialog = dialog;
        Render(synchronize: false);
        try
        {
            if (await dialog.ShowAsync() != ContentDialogResult.Primary || !Active() || !dialog.IsPrimaryButtonEnabled) return;
            var conflict = (FileConflictPolicy)choice.SelectedIndex;
            if (!Records.SelectedItems.Cast<TrashRow>().ToHashSet().SetEquals(selection) ||
                !eligible.All(row => _controller.CanRestore(row.Item, conflict)))
            {
                SetFeedback("选择或权限已变化", "没有提交任何恢复操作，请重新选择。", InfoBarSeverity.Warning);
                return;
            }
            _dialog = null;
            _batchRestoring = true;
            Render(synchronize: false);
            var results = await _controller.RestoreBatchAsync(eligible.Select(row => row.Item).ToArray(), conflict);
            if (!Active()) return;
            if (conflict == FileConflictPolicy.Replace || results.Any(entry => entry.Status == RestoreStatus.Unknown))
                await _controller.RefreshAsync();
            if (!Active()) return;
            Records.SelectedItems.Clear();
            _feedback = null;
            Render();
            int restored = results.Count(entry => entry.Status == RestoreStatus.Restored);
            int pending = results.Count(entry => entry.Status == RestoreStatus.Unknown);
            int unsent = skipped.Length + results.Count(entry => entry.Status == RestoreStatus.NotSent);
            var summary = $"恢复 {restored} · 跳过 {results.Count(entry => entry.Status == RestoreStatus.Skipped)} · " +
                $"冲突 {results.Count(entry => entry.Status == RestoreStatus.Conflict)} · 失败 {results.Count(entry => entry.Status == RestoreStatus.Failed)} · " +
                $"待核实 {pending} · 未提交 {unsent}";
            var report = new StackPanel { Spacing = 10, MaxWidth = 460 };
            report.Children.Add(new TextBlock { Text = summary, TextWrapping = TextWrapping.Wrap });
            if (pending > 0) report.Children.Add(new TextBlock { Text = "已停止后续恢复。请先核实操作记录，避免重复提交。", TextWrapping = TextWrapping.Wrap });
            var origins = eligible.ToDictionary(row => row.Item.Reference, row => row.Deleted);
            report.Children.Add(ReadOnlyList(results.Select(entry => $"{entry.Item.DisplayPath} · {origins[entry.Item.Reference]} · {entry.Detail}")
                .Concat(skipped.Select(row => $"未提交 · {row.Path} · {row.Status}"))));
            dialog = new ContentDialog { XamlRoot = XamlRoot, RequestedTheme = ActualTheme,
                Title = "批量恢复结果", CloseButtonText = "关闭", Content = ScrollBatch(report) };
            _dialog = dialog;
            await dialog.ShowAsync();
        }
        catch (Exception)
        {
            if (Active()) SetFeedback("批量恢复未完成", "请刷新并核实操作记录，不要重复提交。", InfoBarSeverity.Warning);
        }
        finally
        {
            if (ReferenceEquals(_dialog, dialog)) _dialog = null;
            _batchRestoring = false;
            if (!_disposed) Render(synchronize: false);
        }
    }

    private ScrollViewer ScrollBatch(StackPanel content) => new()
    {
        Content = content, MaxHeight = DialogOrdering.ContentMaxHeight(this, 450),
    };

    private static TextBox ReadOnlyList(IEnumerable<string> entries) => new()
    {
        IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap,
        Text = string.Join(Environment.NewLine, entries), MaxHeight = 260, MinWidth = 320,
    };
}
