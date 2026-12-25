using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private static void AddBatchDetails(StackPanel panel, string title, IEnumerable<string> entries)
    {
        var rows = entries.ToArray();
        if (rows.Length == 0) return;
        var details = new Expander
        {
            Header = $"{title}（{rows.Length}）", HorizontalAlignment = HorizontalAlignment.Stretch,
            HorizontalContentAlignment = HorizontalAlignment.Stretch,
        };
        // Render the full selectable list only on demand, including every skipped item.
        details.Expanding += (_, _) => details.Content ??= new TextBox
        {
            IsReadOnly = true, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap,
            Text = string.Join(Environment.NewLine, rows), MaxHeight = 210, FontSize = 12,
        };
        panel.Children.Add(details);
    }

    private ScrollViewer BatchPreview(StackPanel panel) => new()
    {
        Content = panel, MaxHeight = Controls.DialogOrdering.ContentMaxHeight(this, 420),
        VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
    };

    private async Task ShowBatchReportAsync(string title, BatchAdmission report, List<string> excluded, bool upload)
    {
        var summary = report.SummaryWithExclusions(excluded.Count);
        if (_disposed || _browserDialog is not null)
        {
            if (!_disposed) SetNotice(title, summary, InfoBarSeverity.Warning);
            return;
        }
        var panel = new StackPanel { Spacing = 10, MaxWidth = 460 };
        panel.Children.Add(new TextBlock { Text = summary, TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(new TextBlock { Text = "请仅重选未提交的项目。待核实项请先查看传输中心和目标目录，避免重复提交。", TextWrapping = TextWrapping.Wrap });
        AddBatchDetails(panel, "未提交", report.Unstarted);
        AddBatchDetails(panel, "待核实", report.Unknown);
        AddBatchDetails(panel, "失败", report.Rejected);
        AddBatchDetails(panel, "预检未包含及原因", excluded);
        var dialog = new ContentDialog { Title = title, Content = BatchPreview(panel), CloseButtonText = "关闭" };
        if (upload) _uploadDialog = dialog;
        else _downloadDialog = dialog;
        try { await ShowBrowserDialogAsync(dialog); }
        finally
        {
            if (ReferenceEquals(_uploadDialog, dialog)) _uploadDialog = null;
            if (ReferenceEquals(_downloadDialog, dialog)) _downloadDialog = null;
        }
    }
}
