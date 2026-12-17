using Fileway.Core.Contracts;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;

namespace Fileway.App.Controls.StorageTools;

public sealed partial class StorageAnalysisControl
{
    private const int CapacityListLimit = 10;

    private void Render(StorageAnalysisReport report)
    {
        _results.Children.Clear();

        var title = CapacityHeading(CapacityText("容量报告", "Capacity report"), AutomationHeadingLevel.Level2);
        title.Margin = new Thickness(0, 8, 0, 0);
        _results.Children.Add(title);
        _results.Children.Add(CapacitySummary(report));

        if (report.Truncated || report.SkippedCount > 0)
        {
            var limits = new StackPanel { Spacing = 4 };
            AutomationProperties.SetAutomationId(limits, "CapacityReportLimits");
            if (report.Truncated)
                limits.Children.Add(ReportCaption(CapacityText("此报告仅包含服务器返回的部分结果。", "This report contains only partial results returned by the server.")));
            if (report.SkippedCount > 0)
                limits.Children.Add(ReportCaption(CapacityText($"分析跳过 {report.SkippedCount:N0} 项。", $"Items skipped: {report.SkippedCount:N0}.")));
            _results.Children.Add(limits);
        }

        var directories = report.LargestDirectories.Take(CapacityListLimit)
            .Select(item => new CapacityRankEntry(item.Path, item.Bytes, item.Files)).ToArray();
        var files = report.LargestFiles.Take(CapacityListLimit)
            .Select(item => new CapacityRankEntry(item.Path, item.Size, null)).ToArray();
        if (directories.Length == 0 && files.Length == 0)
        {
            _results.Children.Add(ReportCaption(CapacityText("服务器未返回用于排名的文件或目录。", "The server returned no ranked files or folders.")));
            return;
        }

        var sections = new StackPanel { Spacing = 16, Margin = new Thickness(0, 6, 0, 0) };
        if (directories.Length > 0)
            sections.Children.Add(CapacityRanking(directories, directories: true));
        if (files.Length > 0)
            sections.Children.Add(CapacityRanking(files, directories: false));
        _results.Children.Add(sections);
    }

    private static Grid CapacitySummary(StorageAnalysisReport report)
    {
        var headline = Metric(CapacityText("已扫描大小", "Scanned size"), CapacityBytes(report.ScannedBytes), true, report.ScannedBytes);
        var files = Metric(CapacityText("已扫描文件", "Files scanned"), CapacityCount(report.ScannedFiles), false);
        var directories = Metric(CapacityText("已扫描目录", "Folders scanned"), CapacityCount(report.ScannedDirectories), false);

        var counts = new Grid { ColumnSpacing = 16, VerticalAlignment = VerticalAlignment.Top };
        counts.ColumnDefinitions.Add(new ColumnDefinition());
        counts.ColumnDefinitions.Add(new ColumnDefinition());
        counts.Children.Add(files);
        Grid.SetColumn(directories, 1);
        counts.Children.Add(directories);

        var grid = new Grid
        {
            ColumnSpacing = 24, Padding = new Thickness(0, 2, 0, 0), MaxWidth = 680,
            HorizontalAlignment = HorizontalAlignment.Left,
        };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(5, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(6, GridUnitType.Star) });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        grid.Children.Add(headline);
        grid.Children.Add(counts);
        void Arrange(bool compact)
        {
            grid.RowSpacing = compact ? 10 : 0;
            Grid.SetColumnSpan(headline, compact ? 2 : 1);
            Grid.SetColumn(counts, compact ? 0 : 1);
            Grid.SetColumnSpan(counts, compact ? 2 : 1);
            Grid.SetRow(counts, compact ? 1 : 0);
        }
        var host = new Grid();
        void SetAvailableWidth(double available)
        {
            if (available <= 0) return;
            grid.Width = Math.Min(available, 680);
            Arrange(available < 575);
        }
        Arrange(compact: true);
        host.SizeChanged += (_, args) => SetAvailableWidth(args.NewSize.Width);
        host.Children.Add(grid);
        AutomationProperties.SetAutomationId(grid, "CapacityReportSummary");
        return host;

        static StackPanel Metric(string label, string value, bool emphasis, long? rawBytes = null)
        {
            var captions = new StackPanel { Spacing = 2 };
            captions.Children.Add(ReportCaption(label));
            var metric = new TextBlock
            {
                Text = value, FontSize = emphasis ? 29 : 21, FontWeight = FontWeights.SemiBold,
                Margin = emphasis ? new Thickness() : new Thickness(0, 5, 0, 0),
                TextWrapping = TextWrapping.Wrap,
            };
            if (rawBytes is >= 0) DescribeBytes(metric, rawBytes.Value);
            captions.Children.Add(metric);
            return captions;
        }
    }

    private static StackPanel CapacityRanking(IReadOnlyList<CapacityRankEntry> rows, bool directories)
    {
        var name = directories ? CapacityText("占用较大的目录", "Largest folders") : CapacityText("占用较大的文件", "Largest files");
        var section = new StackPanel { Spacing = 6 };
        section.Children.Add(CapacityHeading(name, AutomationHeadingLevel.Level3));

        // Folder counts include descendants; they are not independent parts of a disk.
        // The reference is only the largest displayed item in this ranking.
        long denominator = directories ? rows.Max(row => row.Bytes) : 0;
        if (denominator > 0)
            section.Children.Add(ReportCaption(CapacityText(
                "横条以本榜最大目录为基准；目录含子目录，不可相加。",
                "Bars compare with the largest folder shown. Folders include descendants; do not add them.")));

        var grid = new Grid { ColumnSpacing = 16 };
        var identity = new ColumnDefinition { Width = new GridLength(3, GridUnitType.Star) };
        var compare = new ColumnDefinition { Width = new GridLength(0) };
        grid.ColumnDefinitions.Add(identity);
        grid.ColumnDefinitions.Add(compare);
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        AutomationProperties.SetAutomationId(grid, directories ? "CapacityDirectoryRanking" : "CapacityFileRanking");
        var bars = new List<(Grid Bar, int Line)>();
        void Arrange(bool compact)
        {
            compare.Width = compact || denominator <= 0 ? new GridLength(0) : new GridLength(2, GridUnitType.Star);
            grid.ColumnSpacing = compact || denominator <= 0 ? 8 : 16;
            foreach (var (bar, line) in bars)
            {
                Grid.SetColumn(bar, compact ? 0 : 1);
                bar.Margin = compact ? new Thickness(28, 0, 0, 8) : new Thickness(0);
                Grid.SetRowSpan(bar, compact ? 1 : 2);
                Grid.SetRow(bar, compact ? line + 2 : line + 1);
            }
        }

        var headerLeft = ReportCaption(CapacityText("名称与位置", "Name and location"));
        headerLeft.Margin = new Thickness(0, 4, 0, 6);
        var headerRight = ReportCaption(CapacityText("大小", "Size"));
        headerRight.TextAlignment = TextAlignment.Right;
        headerRight.Margin = headerLeft.Margin;
        Add(headerLeft, 0, 0);
        Add(headerRight, 0, 2);

        foreach (var row in rows)
        {
            int line = grid.RowDefinitions.Count;
            Add(new Border { Style = SurfaceGeometry.Style("FwDividerStyle"), Height = 1 }, line, 0, columnSpan: 3);
            var (leaf, parent) = ReportPath(row.Path);
            var item = new Grid { ColumnSpacing = 8, Margin = new Thickness(0, 8, 0, 8), VerticalAlignment = VerticalAlignment.Center };
            item.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(20) });
            item.ColumnDefinitions.Add(new ColumnDefinition());
            var icon = new LucideIcon { IconName = directories ? "folder" : "file", Width = 16, Height = 16, VerticalAlignment = VerticalAlignment.Center };
            var labels = new StackPanel { Spacing = 2, MinWidth = 0 };
            var label = new TextBlock
            {
                Text = leaf, FontSize = 14, FontWeight = FontWeights.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis,
                TextWrapping = TextWrapping.Wrap, MaxLines = 2,
            };
            ToolTipService.SetToolTip(label, row.Path);
            // The file/folder control is read-only but the full identity stays available in UIA.
            AutomationProperties.SetName(label, row.Path);
            labels.Children.Add(label);
            if (parent.Length > 0)
            {
                var path = ReportCaption(parent);
                path.TextWrapping = TextWrapping.NoWrap;
                path.TextTrimming = TextTrimming.CharacterEllipsis;
                ToolTipService.SetToolTip(path, row.Path);
                AutomationProperties.SetAccessibilityView(path, AccessibilityView.Raw);
                labels.Children.Add(path);
            }
            icon.SetBinding(ForegroundProperty, new Binding { Source = headerLeft, Path = new PropertyPath(nameof(TextBlock.Foreground)) });
            AutomationProperties.SetAccessibilityView(icon, AccessibilityView.Raw);
            item.Children.Add(icon);
            Grid.SetColumn(labels, 1);
            item.Children.Add(labels);
            Add(item, line + 1, 0);

            var figures = new StackPanel { Spacing = 2, Margin = new Thickness(0, 8, 0, 8), VerticalAlignment = VerticalAlignment.Center };
            var size = new TextBlock
            {
                Text = CapacityBytes(row.Bytes), FontSize = 14, FontWeight = FontWeights.SemiBold,
                TextAlignment = TextAlignment.Right, TextWrapping = TextWrapping.NoWrap,
            };
            if (row.Bytes >= 0) DescribeBytes(size, row.Bytes);
            figures.Children.Add(size);
            if (row.Files is >= 0)
            {
                var itemCount = ReportCaption(CapacityText($"{row.Files.Value:N0} 个文件", $"Files: {row.Files.Value:N0}"));
                itemCount.TextAlignment = TextAlignment.Right;
                figures.Children.Add(itemCount);
            }
            Add(figures, line + 1, 2);

            if (row.Bytes >= 0 && denominator > 0)
            {
                var bar = CapacityComparisonBar((double)row.Bytes / denominator);
                Add(bar, line + 2, 0);
                bars.Add((bar, line));
            }
        }
        Arrange(compact: true);
        grid.SizeChanged += (_, args) => Arrange(args.NewSize.Width < 540);
        section.Children.Add(grid);
        return section;

        void Add(FrameworkElement element, int row, int column, int columnSpan = 1)
        {
            while (grid.RowDefinitions.Count <= row)
                grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            Grid.SetRow(element, row);
            Grid.SetColumn(element, column);
            Grid.SetColumnSpan(element, columnSpan);
            grid.Children.Add(element);
        }
    }

    private static Grid CapacityComparisonBar(double ratio)
    {
        var track = new Grid { Height = 5, VerticalAlignment = VerticalAlignment.Center, IsHitTestVisible = false };
        AutomationProperties.SetAccessibilityView(track, AccessibilityView.Raw);
        AutomationProperties.SetAutomationId(track, "CapacityComparisonBar");
        var background = new Border { Style = SurfaceGeometry.Style("FwDividerStyle"), CornerRadius = new CornerRadius(2.5) };
        Grid.SetColumnSpan(background, 2);
        track.Children.Add(background);
        if (ratio > 0)
        {
            track.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(ratio, GridUnitType.Star) });
            track.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0, 1 - ratio), GridUnitType.Star) });
            var bar = new Border { CornerRadius = new CornerRadius(2.5) };
            void ApplyTheme() => bar.Background = ThemePalette.Brush("FwPrimaryButtonBackgroundBrush", track.ActualTheme);
            track.Loaded += (_, _) => ApplyTheme();
            track.ActualThemeChanged += (_, _) => ApplyTheme();
            track.Children.Add(bar);
        }
        return track;
    }

    private static TextBlock CapacityHeading(string value, AutomationHeadingLevel level)
    {
        var heading = new TextBlock
        {
            Text = value, FontSize = level == AutomationHeadingLevel.Level2 ? 17 : 16,
            FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap,
        };
        AutomationProperties.SetHeadingLevel(heading, level);
        return heading;
    }

    private static void DescribeBytes(TextBlock label, long bytes)
    {
        var exact = CapacityText($"{bytes:N0} 字节", $"{bytes:N0} bytes");
        ToolTipService.SetToolTip(label, exact);
        AutomationProperties.SetName(label, exact);
    }

    private static string CapacityText(string chinese, string english) => Localization.IsEnglish ? english : chinese;
    private static string CapacityBytes(long bytes) => bytes >= 0 ? FormatBytes(bytes) : CapacityText("大小未知", "Size unavailable");
    private static string CapacityCount(long count) => count >= 0 ? $"{count:N0}" : CapacityText("数量未知", "Count unavailable");
    private sealed record CapacityRankEntry(string Path, long Bytes, long? Files);
}
