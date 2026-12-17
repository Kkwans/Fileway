using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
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
        var confirmation = new TrashBatchReview();
        var lines = eligible.Select(row => new TrashBatchReviewRow(row,
            repeatedPaths.Contains(row.Path) ? "原位置相同" : "",
            repeatedPaths.Contains(row.Path) ? "所选项目中有同名目标" : ""))
            .Concat(skipped.Select(row => new TrashBatchReviewRow(row, "不提交", row.Status)));
        confirmation.ConfigureConfirmation(selection.Length, eligible.Length, lines.ToArray());
        var choice = confirmation.Policy;
        var dialog = new ContentDialog
        {
            Title = "批量恢复到原位置", XamlRoot = XamlRoot, RequestedTheme = ActualTheme,
            Content = PrepareBatchReview(confirmation), CloseButtonText = "取消", DefaultButton = ContentDialogButton.None,
        };
        // Safe initial focus without the SDK restyling Cancel as a second primary action.
        DialogOrdering.FocusCloseButton(dialog);
        void Preview()
        {
            var policy = (FileConflictPolicy)choice.SelectedIndex;
            bool collision = policy == FileConflictPolicy.Replace && repeatedPaths.Count > 0;
            dialog.IsPrimaryButtonEnabled = !collision && eligible.All(row => _controller.CanRestore(row.Item, policy));
            dialog.PrimaryButtonText = policy == FileConflictPolicy.Replace ? $"替换并恢复 {eligible.Length} 项" : $"恢复 {eligible.Length} 项";
            confirmation.Explanation = policy switch
            {
                FileConflictPolicy.Replace when collision => "选中项目有相同的原位置。请逐项确认替换，或选择保留两份。",
                FileConflictPolicy.Replace when !dialog.IsPrimaryButtonEnabled => "当前权限或记录状态不允许替换。",
                FileConflictPolicy.Replace => "已有的同名项目将移入回收站，再恢复所选项目。",
                FileConflictPolicy.KeepBoth => "同名时保留两份。服务器会为恢复项另取名称，实际新名称见恢复结果。",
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
            var report = new TrashBatchReview();
            report.ConfigureResults(results, eligible, skipped);
            dialog = new ContentDialog
            {
                XamlRoot = XamlRoot, RequestedTheme = ActualTheme, Title = "批量恢复结果",
                CloseButtonText = "关闭", DefaultButton = ContentDialogButton.None, Content = PrepareBatchReview(report),
            };
            DialogOrdering.FocusCloseButton(dialog);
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

    private TrashBatchReview PrepareBatchReview(TrashBatchReview review)
    {
        review.Width = Math.Min(480, Math.Max(0, (XamlRoot?.Size.Width ?? 548) - 80));
        review.MaxHeight = DialogOrdering.ContentMaxHeight(this, 450, reserved: 190, minimum: 150);
        if (XamlRoot is { } root)
        {
            void SizeChanged(XamlRoot sender, XamlRootChangedEventArgs args)
            {
                review.Width = Math.Min(480, Math.Max(0, sender.Size.Width - 80));
                review.MaxHeight = Math.Clamp(sender.Size.Height - 190, 150, 450);
            }

            review.Loaded += (_, _) => root.Changed += SizeChanged;
            review.Unloaded += (_, _) => root.Changed -= SizeChanged;
        }
        return review;
    }
}
