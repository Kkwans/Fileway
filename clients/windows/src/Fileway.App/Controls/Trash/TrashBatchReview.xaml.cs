using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls.Trash;

/// <summary>A bounded native list with one scroll surface; the actions remain in the native dialog footer.</summary>
public sealed partial class TrashBatchReview : UserControl
{
    public TrashBatchReview() => InitializeComponent();

    internal ComboBox Policy => PolicyChoice;
    internal string Explanation
    {
        set => Hint.Text = value;
    }

    internal void ConfigureConfirmation(int selected, int eligible, IReadOnlyList<TrashBatchReviewRow> rows)
    {
        Overview.Text = $"可恢复 {eligible} 项 · 已选择 {selected} 项" +
            (selected > eligible ? $" · 不提交 {selected - eligible} 项" : "");
        PolicyRow.Visibility = Visibility.Visible;
        foreach (var option in new[] { "不覆盖，报告冲突", "保留两份", "替换同名项目", "跳过同名项目" })
            PolicyChoice.Items.Add(option);
        PolicyChoice.SelectedIndex = 0;
        Fill(rows, "名称 · 删除时间 · 原位置", "恢复清单与原位置", "TrashBatchPreview");
    }

    internal void ConfigureResults(IReadOnlyList<RestoreEntry> results, IReadOnlyList<TrashRow> eligible, IReadOnlyList<TrashRow> skipped)
    {
        // Keep the outcome and any verification warning above the scrollable results.
        Grid.SetRow(ReviewOptions, 1);
        Grid.SetRow(ReviewTable, 2);
        ReviewLayout.RowDefinitions[1].Height = GridLength.Auto;
        ReviewLayout.RowDefinitions[2].Height = new GridLength(1, GridUnitType.Star);
        var origins = eligible.ToDictionary(row => row.Item.Reference);
        var statusCounts = results.ToLookup(entry => entry.Status);
        int pending = statusCounts[RestoreStatus.Unknown].Count();
        int restored = statusCounts[RestoreStatus.Restored].Count();
        int unsent = statusCounts[RestoreStatus.NotSent].Count() + skipped.Count;
        Overview.Text = pending > 0 ? $"需要核实 {pending} 项" : $"已恢复 {restored} 项";
        var counts = $"已恢复 {restored} · 已跳过 {statusCounts[RestoreStatus.Skipped].Count()} · " +
            $"冲突 {statusCounts[RestoreStatus.Conflict].Count()} · 失败 {statusCounts[RestoreStatus.Failed].Count()} · " +
            $"待核实 {pending} · 未提交 {unsent}";
        Hint.Text = pending > 0 ? "已停止后续恢复。请先核实操作记录，避免重复提交。\n" + counts : counts;

        var rows = new List<TrashBatchReviewRow>(results.Count + skipped.Count);
        AddGroup("待核实", statusCounts[RestoreStatus.Unknown].Select(Entry));
        AddGroup("未提交", statusCounts[RestoreStatus.NotSent].Select(Entry)
            .Concat(skipped.Select(row => new TrashBatchReviewRow(row, "未提交", row.Status))));
        AddGroup("其他已返回结果", results.Where(entry => entry.Status is not (RestoreStatus.Unknown or RestoreStatus.NotSent)).Select(Entry));
        Fill(rows, "逐项结果 · 原位置", "批量恢复逐项结果", "TrashBatchResults");

        TrashBatchReviewRow Entry(RestoreEntry entry) => new(origins[entry.Item.Reference],
            entry.Status switch
            {
                RestoreStatus.Restored => "已恢复",
                RestoreStatus.Skipped => "已跳过",
                RestoreStatus.Conflict => "同名冲突",
                RestoreStatus.Failed => "恢复失败",
                RestoreStatus.Unknown => "待核实",
                _ => "未提交",
            }, entry.Detail);
        void AddGroup(string section, IEnumerable<TrashBatchReviewRow> entries)
        {
            int start = rows.Count;
            rows.AddRange(entries);
            if (rows.Count > start) rows[start] = rows[start] with { Section = $"{section} · {rows.Count - start} 项" };
        }
    }

    private void Fill(IReadOnlyList<TrashBatchReviewRow> rows, string title, string accessibleName, string automationId)
    {
        ListTitle.Text = title;
        AutomationProperties.SetName(ReviewRows, accessibleName);
        AutomationProperties.SetAutomationId(ReviewRows, automationId);
        ReviewRows.ItemsSource = rows;
    }

    private void Review_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        // Keep a horizontal label only when the selector can show its full policy text.
        bool inline = e.NewSize.Width >= 410;
        PolicyRow.RowSpacing = inline ? 0 : 5;
        Grid.SetRow(PolicyChoice, inline ? 0 : 1);
        Grid.SetColumn(PolicyChoice, inline ? 1 : 0);
        Grid.SetColumnSpan(PolicyChoice, inline ? 1 : 2);
    }

    private void Row_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        var row = (Grid)sender;
        bool inline = e.NewSize.Width >= 415;
        var location = (FrameworkElement)row.Children[2];
        row.ColumnDefinitions[2].Width = inline ? new(1.2, GridUnitType.Star) : new(0);
        Grid.SetRow(location, inline ? 0 : 1);
        Grid.SetColumn(location, inline ? 2 : 1);
    }
}

public sealed record TrashBatchReviewRow(TrashRow Row, string State, string Detail, string Section = "")
{
    public Visibility SectionVisibility => Show(Section);
    public Visibility StateVisibility => Show(State);
    public Visibility DetailVisibility => Show(Detail);
    private static Visibility Show(string value) => value.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
    public override string ToString() => "TrashBatchReviewRow (private paths redacted)";
}
