using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class BatchRenameReview : UserControl
{
    public BatchRenameReview() => InitializeComponent();

    internal void Configure(FrameworkElement anchor, BatchRenamePreview preview, IReadOnlyList<FileRow> selected, int intended)
    {
        Width = Math.Clamp(anchor.ActualWidth - 96, 230, 460);
        Height = DialogOrdering.ContentMaxHeight(anchor, 425, reserved: 200, minimum: 250);

        // Keep the returned quantities separate from the original selection.
        // A plan-wide error can have no individual rejected row.
        int unresolved = preview.Items.Count(item => !item.Valid);
        Headline.Text = preview.Valid && preview.Executable is not null
            ? $"可重命名 {intended} 项"
            : unresolved > 0 ? $"需要核对 {unresolved} 项" : "未能确认重命名计划";
        Summary.Text = $"拟更改 {intended} 项 · 保留原名 {selected.Count - intended} 项";
        if (preview.Error is { Message.Length: > 0 } failure)
        {
            Explanation.Text = failure.Message;
            Explanation.Visibility = Visibility.Visible;
        }

        // Number in the original local edit list, which also includes names that stay.
        // The presentation order never rearranges or reconstructs the frozen executable.
        var ordinals = new Dictionary<string, int>(selected.Count, StringComparer.Ordinal);
        for (int index = 0; index < selected.Count; index++)
            ordinals.TryAdd(selected[index].File.Resource.WirePath, index + 1);
        ReviewRows.ItemsSource = preview.Items.Select(item => new BatchRenameReviewRow(
                item.Source.DisplayName, item.Target.DisplayName, ordinals.GetValueOrDefault(item.Source.WirePath), item.Valid,
                item.Valid ? "" : item.Error?.Message ?? "未通过检查，请核对名称。"))
            .OrderBy(row => row.Valid)
            .ToArray();
    }
}

internal sealed record BatchRenameReviewRow(string Source, string Target, int Ordinal, bool Valid, string Reason)
{
    public string Heading => (Ordinal > 0 ? $"第 {Ordinal} 项" : "未能定位到原项") + (Valid ? "" : " · 未通过");
    public Visibility ReasonVisibility => Reason.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
    public override string ToString() => "BatchRenameReviewRow (private names redacted)";
}
