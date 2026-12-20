using System.Collections.ObjectModel;
using System.ComponentModel;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Data;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App.Controls.Transfers;

/// <summary>Presentation only. Page navigation and record selection never execute transfer work.</summary>
public sealed partial class TransferCenterControl : UserControl, IDisposable
{
    internal FwPageHeader CaptionHeader => TransfersHeader;
    private TransferDirection _direction = TransferDirection.Download;
    private readonly Microsoft.UI.Dispatching.DispatcherQueueTimer _clock;
    private ObservableCollection<TransferCenterRow>? _rows;
    private readonly ObservableCollection<TransferSection> _sections = [];
    private readonly CollectionViewSource _grouped = new() { IsSourceGrouped = true, ItemsPath = new PropertyPath(nameof(TransferSection.Rows)) };
    private bool _groupsDirty = true;
    private bool _loading, _loaded, _more;
    private string? _error;
    private int _total;
    internal event EventHandler<TransferTaskRef>? FolderRequested;
    internal event EventHandler<TransferTaskRef[]>? PauseVisibleRequested;
    public event EventHandler? CloseRequested;
    public event EventHandler? DirectionChanged;
    public event EventHandler? RefreshRequested;
    public event EventHandler? MoreRequested;
    public event EventHandler<TransferTaskRef>? DetailsRequested;
    public event EventHandler<TransferTaskRef>? PauseRequested;
    public event EventHandler<TransferTaskRef>? RemoveRequested;
    public TransferDirection Direction => _direction;

    public TransferCenterControl()
    {
        InitializeComponent(); Fileway.App.Controls.FloatingNotice.Attach(LoadError);
        TransfersHeader.BodyHost = HistoryHeader;
        TransfersHeader.KeyDown += Panel_KeyDown;
        _grouped.Source = _sections;
        Records.ItemsSource = _grouped.View;
        Records.ContainerContentChanging += Records_ContainerContentChanging;
        _clock = DispatcherQueue.CreateTimer(); _clock.Interval = TimeSpan.FromSeconds(1);
        _clock.Tick += (_, _) =>
        {
            if (_rows is null || Visibility != Visibility.Visible) return;
            foreach (var row in _rows) row.RefreshClock();
            UpdateFooter();
        };
        Loaded += (_, _) => _clock.Start(); Unloaded += (_, _) => _clock.Stop();
    }
    public void Dispose()
    {
        _clock.Stop();
        if (_rows is not null) _rows.CollectionChanged -= RowsChanged;
        FloatingNotice.Detach(LoadError);
    }

    private void RowsChanged(object? sender, System.Collections.Specialized.NotifyCollectionChangedEventArgs e) => _groupsDirty = true;
    internal void ResetFilters()
    {
        _groupsDirty = true;
        _sections.Clear();
        if (_rows is not null) _rows.CollectionChanged -= RowsChanged;
        _rows = null;
        StateFilter.SelectedIndex = 0;
    }

    internal void SetCounts(int? downloads, int? uploads)
    {
        DownloadsTab.Content = downloads is null ? "下载" : $"下载  {downloads}";
        UploadsTab.Content = uploads is null ? "上传" : $"上传  {uploads}";
    }

    public void SelectDirection(TransferDirection direction)
    {
        if (_direction != direction) ResetFilters();
        _direction = direction;
        UploadsTab.IsChecked = direction == TransferDirection.Upload;
        DownloadsTab.IsChecked = direction == TransferDirection.Download;
        EmptyState.IconName = direction == TransferDirection.Upload ? "upload-simple" : "download-simple";
    }

    public void SetAvailability(bool uploads, bool downloads)
    {
        UploadsTab.IsEnabled = uploads; DownloadsTab.IsEnabled = downloads;
    }

    public void Present(ObservableCollection<TransferCenterRow> rows, bool loading, bool hasLoaded, bool canLoadMore, string? error)
    {
        if (!ReferenceEquals(_rows, rows))
        {
            if (_rows is not null) _rows.CollectionChanged -= RowsChanged;
            _rows = rows;
            _rows.CollectionChanged += RowsChanged;
            _groupsDirty = true;
        }
        _loading = loading; _loaded = hasLoaded; _more = canLoadMore; _error = error;
        if (_groupsDirty || rows.Any(row => row.GroupChanged)) BuildSections();
        var count = _sections.Sum(section => section.Count);
        HistoryLoadingRing.IsActive = loading;
        HistoryLoadingRing.Visibility = loading ? Visibility.Visible : Visibility.Collapsed;
        HistoryRefreshGlyph.Visibility = HistoryLoadingRing.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;
        RefreshButton.IsEnabled = !loading;
        MoreButton.IsEnabled = !loading;
        MoreButton.Visibility = hasLoaded && (canLoadMore || loading) ? Visibility.Visible : Visibility.Collapsed;
        // Never count a pending/failed first read as zero. Keep filtered counts
        // and a reachable continuation even when this page has no matching rows.
        ListFooter.Visibility = _total > 0 || MoreButton.Visibility == Visibility.Visible
            ? Visibility.Visible : Visibility.Collapsed;
        if (error != LoadError.Message)
        {
            LoadError.IsOpen = error is not null;
        }
        LoadError.Message = error;
        EmptyState.Visibility = count == 0 ? Visibility.Visible : Visibility.Collapsed;
        var emptyTitle = _direction == TransferDirection.Upload ? "暂无上传记录" : "暂无下载记录";
        var emptyHint = _direction == TransferDirection.Upload
            ? "从文件列表上传文件后，可在这里查看服务器确认进度。"
            : "从文件列表下载文件后，可在这里查看接收进度与保存位置。";
        EmptyState.Title = loading ? "正在读取记录" : error is not null ? "记录暂不可用" : !hasLoaded ? "等待加载记录"
            : canLoadMore ? "已加载范围内暂无记录" : emptyTitle;
        EmptyState.Description = loading ? "已有任务会继续执行，请稍候。" : error is not null ? "可以重试读取记录，现有任务不会重新提交。"
            : canLoadMore && hasLoaded ? "还有未读取的记录，请选择“加载更多”。" : emptyHint;
        if (count == 0 && _total > 0 && StateFilter.SelectedIndex > 0 && !loading && error is null)
        {
            EmptyState.Title = "暂无匹配的传输任务";
            EmptyState.Description = canLoadMore ? "可加载更多记录，或切换到全部状态。" : "请切换筛选条件以查看其他任务。";
        }
        PauseVisible.Visibility = VisibleRows().Any(row => row.CanPause) ? Visibility.Visible : Visibility.Collapsed;
        UpdateFooter();
    }

    private IEnumerable<TransferCenterRow> VisibleRows() => _sections.SelectMany(section => section.Rows).Where(row => !row.IsBatchHeader);

    private void BuildSections()
    {
        if (_rows is null) return;
        var selected = Records.SelectedItem as TransferCenterRow;
        var filter = (TransferBand)StateFilter.SelectedIndex;
        var groups = new Dictionary<TransferBand, List<TransferCenterRow>>();
        var band = TransferBand.Active;
        _total = 0;
        foreach (var row in _rows)
        {
            row.GroupChanged = false;
            if (!row.IsBatchHeader) _total++;
            // Keep each folder and its children together in the full view. A status
            // filter acts on individual tasks and never counts the folder twice.
            if (filter != TransferBand.All)
            {
                if (row.IsBatchHeader || row.Band != filter) continue;
                band = filter;
            }
            else band = row.BatchId is not null ? TransferBand.Folder : row.Band;
            if (!groups.TryGetValue(band, out var group)) groups[band] = group = [];
            group.Add(row);
        }
        // Do not reset the list or its scroll anchor on a completion or page append.
        for (int i = _sections.Count - 1; i >= 0; --i)
            if (!groups.ContainsKey(_sections[i].Band)) _sections.RemoveAt(i);
        int index = 0;
        foreach (var (key, tasks) in groups.OrderBy(pair => pair.Key))
        {
            string title = key switch
            {
                TransferBand.Active => "进行中",
                TransferBand.Attention => "需要处理", TransferBand.Paused => "已暂停",
                TransferBand.Completed => "已完成", TransferBand.Folder => "文件夹上传", _ => "已结束",
            };
            if (index == _sections.Count || _sections[index].Band != key)
                _sections.Insert(index, new TransferSection(key, title, tasks));
            else _sections[index].Synchronize(tasks);
            ++index;
        }
        if (selected is not null && VisibleRows().Contains(selected)) Records.SelectedItem = selected;
        _groupsDirty = false;
    }

    private void UpdateFooter()
    {
        int count = _sections.Sum(section => section.Count);
        int attention = VisibleRows().Count(row => row.Band == TransferBand.Attention);
        var speed = VisibleRows().Sum(row => row.Speed);
        var label = StateFilter.SelectedIndex <= 0 ? $"已加载 {count} 个传输任务" : $"已筛选 {count} / {_total} 个传输任务";
        if (attention > 0) label += $" · {attention} 个需要处理";
        if (speed > 0) label += $" · 当前列表总速度 {DownloadPresentationPolicy.FormatBytes((long)speed)}/s";
        if (_more && _loaded) label += " · 还有更多记录";
        if (_total == 0 && _loaded && _loading) label = "正在读取更多记录…";
        if (LoadedText.Text != label) LoadedText.Text = label;
    }

    private void StateFilter_Changed(object sender, SelectionChangedEventArgs e)
    {
        if (_rows is null) return;
        _groupsDirty = true;
        Present(_rows, _loading, _loaded, _more, _error);
    }

    private void PauseVisible_Click(object sender, RoutedEventArgs args) =>
        PauseVisibleRequested?.Invoke(this, VisibleRows().Where(row => row.CanPause).Select(row => row.Task).ToArray());
    private void Folder_Click(object sender, RoutedEventArgs args)
    {
        if (sender is FrameworkElement { DataContext: TransferCenterRow row } && row.FolderVisibility == Visibility.Visible)
            FolderRequested?.Invoke(this, row.Task);
    }
    private void Details_Click(object sender, RoutedEventArgs args)
    {
        if (sender is FrameworkElement { DataContext: TransferCenterRow { IsBatchHeader: false } row })
            DetailsRequested?.Invoke(this, row.Task);
    }

    public void FocusRecords() => Records.Focus(FocusState.Keyboard);
    private void Close_Click(object sender, RoutedEventArgs e) => CloseRequested?.Invoke(this, EventArgs.Empty);
    private void Refresh_Click(object sender, RoutedEventArgs e) => RefreshRequested?.Invoke(this, EventArgs.Empty);
    private void More_Click(object sender, RoutedEventArgs e) => MoreRequested?.Invoke(this, EventArgs.Empty);
    private void Uploads_Click(object sender, RoutedEventArgs e) => ChangeDirection(TransferDirection.Upload);
    private void Downloads_Click(object sender, RoutedEventArgs e) => ChangeDirection(TransferDirection.Download);
    private void ChangeDirection(TransferDirection direction)
    {
        var changed = _direction != direction;
        SelectDirection(direction);
        if (changed) DirectionChanged?.Invoke(this, EventArgs.Empty);
    }
    private void Record_Click(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TransferCenterRow { IsBatchHeader: false } row) DetailsRequested?.Invoke(this, row.Task);
    }
    private static void Records_ContainerContentChanging(ListViewBase sender, ContainerContentChangingEventArgs args)
    {
        if (!args.InRecycleQueue && args.Item is TransferCenterRow row)
            args.ItemContainer.Margin = row.RowMargin;
        else
            args.ItemContainer.ClearValue(FrameworkElement.MarginProperty);
    }
    private void Pause_Click(object sender, RoutedEventArgs args) { if (sender is FrameworkElement { DataContext: TransferCenterRow { IsBatchHeader: false } row }) PauseRequested?.Invoke(this, row.Task); }
    private void Remove_Click(object sender, RoutedEventArgs args) { if (sender is FrameworkElement { DataContext: TransferCenterRow { IsBatchHeader: false } row }) RemoveRequested?.Invoke(this, row.Task); }
    private void Records_KeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Handled || e.KeyStatus.WasKeyDown) return;
        for (var parent = e.OriginalSource as DependencyObject; parent is not null && parent != Records; parent = VisualTreeHelper.GetParent(parent))
            if (parent is ButtonBase) return;
        if (e.Key == VirtualKey.Enter && Records.SelectedItem is TransferCenterRow { IsBatchHeader: false } row)
        { e.Handled = true; DetailsRequested?.Invoke(this, row.Task); }
    }
    private void Panel_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || args.Key != VirtualKey.Escape || StateFilter.IsDropDownOpen) return;
        args.Handled = true;
        CloseRequested?.Invoke(this, EventArgs.Empty);
    }
    private void Tabs_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        bool stacked = e.NewSize.Width < Directions.ActualWidth + StateFilter.ActualWidth + 28;
        Grid.SetRow(StateFilter, stacked ? 1 : 0);
        Grid.SetColumn(StateFilter, stacked ? 0 : 2);
        StateFilter.HorizontalAlignment = HorizontalAlignment.Left;
    }

    private void TransferRow_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        var row = sender as Grid ?? (sender as StackPanel)?.Parent as Grid;
        if (row is null || row.Children.LastOrDefault() is not StackPanel actions) return;
        bool stacked = row.ActualWidth - actions.ActualWidth < 380;
        Grid.SetRow(actions, stacked ? 1 : 0);
        Grid.SetColumn(actions, stacked ? 1 : 2);
        Grid.SetColumnSpan(actions, stacked ? 2 : 1);
        row.RowSpacing = stacked ? 6 : 0;
    }

    private void Panel_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        if (sender is Grid grid) grid.Padding = WorkspaceListLayout.Insets(e.NewSize.Width);
        PauseVisibleLabel.Visibility = e.NewSize.Width < 600 ? Visibility.Collapsed : Visibility.Visible;
    }
}

internal enum TransferBand { All, Active, Attention, Paused, Completed, Ended, Folder }

public sealed class TransferSection : INotifyPropertyChanged
{
    private readonly string _title;
    internal TransferSection(TransferBand band, string title, List<TransferCenterRow> rows)
    {
        Band = band;
        _title = title;
        Rows = new(rows);
        Count = rows.Count(row => !row.IsBatchHeader);
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    public ObservableCollection<TransferCenterRow> Rows { get; }
    public string Heading => $"{_title}（{Count}）";
    internal int Count { get; private set; }
    internal TransferBand Band { get; }

    internal void Synchronize(List<TransferCenterRow> rows)
    {
        var expected = rows.ToHashSet();
        for (int i = Rows.Count - 1; i >= 0; --i)
            if (!expected.Contains(Rows[i])) Rows.RemoveAt(i);
        // First-observed order within each group never changes. Only insertions are left.
        for (int i = 0; i < rows.Count; ++i)
            if (i == Rows.Count || !ReferenceEquals(Rows[i], rows[i])) Rows.Insert(i, rows[i]);
        int count = rows.Count(row => !row.IsBatchHeader);
        if (Count == count) return;
        Count = count;
        PropertyChanged?.Invoke(this, new(nameof(Heading)));
    }
}

public sealed class TransferCenterRow : INotifyPropertyChanged
{
    internal TransferBand Band { get; private set; }
    internal bool GroupChanged { get; set; } = true;
    internal bool CanPause { get; private set; }
    private Microsoft.UI.Xaml.Media.Imaging.SvgImageSource? _artwork;
    public Microsoft.UI.Xaml.Media.Imaging.SvgImageSource Artwork => _artwork ??= FileTypePresentation.Artwork(Name, IsBatchHeader);
    public string Summary => string.Join("  ·  ", new[] { Stage, Bytes, Metrics }.Where(value => !string.IsNullOrEmpty(value)));
    public string Percentage => Indeterminate ? "" : $"{Math.Floor(Progress)}%";
    public string ReviewLabel { get; private set; } = "查看详情";
    public Visibility AttentionVisibility => Band == TransferBand.Attention ? Visibility.Visible : Visibility.Collapsed;
    public Visibility DetailsButtonVisibility => Band == TransferBand.Attention ? Visibility.Collapsed : Visibility.Visible;
    public Visibility FolderVisibility => _download is not null && Band == TransferBand.Completed ? Visibility.Visible : Visibility.Collapsed;
    public Visibility RemoveVisibility => CanRemove ? Visibility.Visible : Visibility.Collapsed;
    internal double Speed => _downloadRate is { } downloadRate ? downloadRate.Current.Speed : UploadSpeed;
    private double UploadSpeed => _lastObservation != 0 && TimeProvider.System.GetElapsedTime(_lastObservation).TotalSeconds < 3 ? _rate : 0;

    private void SetBand(TransferBand value)
    {
        GroupChanged |= Band != value;
        Band = value;
    }
    public event PropertyChangedEventHandler? PropertyChanged;
    public TransferTaskRef Task { get; }
    public string Glyph { get; }
    public string IconName { get; }
    public string ProgressName { get; private set; }
    public bool IsBatchHeader { get; }
    public Guid? BatchId { get; }
    public Visibility HeaderVisibility { get; }
    public Visibility DetailVisibility { get; }
    public Thickness RowMargin { get; }
    internal UploadStatus Status { get; private set; }
    private long? ConfirmedBytes { get; set; }
    private long? TotalBytes { get; set; }
    private readonly UploadBatchInfo? _batch;
    public string Name { get; private set; } = "";
    public string Stage { get; private set; } = "";
    public string Bytes { get; private set; } = "";
    public Visibility BytesVisibility => string.IsNullOrEmpty(Bytes) ? Visibility.Collapsed : Visibility.Visible;
    public string Destination { get; private set; } = "";
    public string Metrics { get; private set; } = "";
    public Visibility MetricsVisibility => string.IsNullOrEmpty(Metrics) ? Visibility.Collapsed : Visibility.Visible;
    public string AccessibleName => IsBatchHeader ? $"{Name}，文件夹上传批次，{Stage}，{Bytes}"
        : string.Join("，", new[] { Name, Stage, Bytes, Metrics }.Where(text => text.Length > 0));
    public double Progress { get; private set; }
    public bool Indeterminate { get; private set; }
    public Visibility ProgressVisibility { get; private set; } = Visibility.Visible;
    public bool CanTogglePause { get; private set; }
    public Visibility PauseVisibility => CanTogglePause ? Visibility.Visible : Visibility.Collapsed;
    public bool CanRemove { get; private set; }
    public string PauseIcon { get; private set; } = "pause";
    public string PauseLabel { get; private set; } = "暂停下载";
    public Visibility ActionsVisibility { get; }
    private DownloadItem? _download;
    private DownloadTransferRate? _downloadRate;
    private long _generation;
    private long _lastBytes, _lastObservation;
    private TimeSpan _lastElapsed;
    private double _rate;
    internal TransferCenterRow(TransferTaskRef task, TransferDirection direction, Guid? batchId = null)
    {
        BatchId = batchId;
        Task = task; Glyph = direction == TransferDirection.Upload ? "\uE898" : "\uE896";
        IconName = direction == TransferDirection.Upload ? "upload-simple" : "download-simple";
        ProgressName = direction == TransferDirection.Upload ? "服务器确认上传进度" : "下载接收进度";
        ActionsVisibility = direction == TransferDirection.Download ? Visibility.Visible : Visibility.Collapsed;
        HeaderVisibility = Visibility.Collapsed; DetailVisibility = Visibility.Visible;
        RowMargin = new Thickness(batchId.HasValue ? 24 : 0, 0, 0, 0);
    }
    internal TransferCenterRow(UploadBatchInfo batch)
    {
        _batch = batch; BatchId = batch.Id; IsBatchHeader = true;
        Task = default; Glyph = ""; IconName = "folder"; ProgressName = "文件夹上传总进度";
        Name = batch.Name; ActionsVisibility = Visibility.Collapsed;
        HeaderVisibility = Visibility.Visible; DetailVisibility = Visibility.Collapsed;
        RowMargin = new Thickness(0);
    }
    internal void UpdateBatch(IReadOnlyList<TransferCenterRow> children)
    {
        if (_batch is null) return;
        var total = (int)Math.Clamp(_batch.ItemCount, 0, int.MaxValue);
        var done = children.Count(row => row.Status == UploadStatus.Completed);
        var failed = children.Count(row => row.Status is UploadStatus.Failed or UploadStatus.OutcomeUnknown
            or UploadStatus.Conflict or UploadStatus.SourceChanged);
        Stage = failed > 0 ? $"{done}/{total} 已完成 · {failed} 项需处理" : $"{done}/{total} 已完成";

        var summary = new List<string> { $"计划 {total} 个文件" };
        if (_batch.TotalBytes > 0) summary.Add("总大小 " + DownloadPresentationPolicy.FormatBytes(_batch.TotalBytes));
        if (children.Count < total) summary.Add($"已显示 {children.Count} 条任务");
        var active = children.Count(row => UploadPresentationPolicy.IsActiveUpload(row.Status));
        if (active > 0) summary.Add($"{active} 项处理中");
        var waiting = children.Count(row => row.Status is UploadStatus.WaitingNetwork or UploadStatus.WaitingAuthentication or UploadStatus.NotStarted);
        if (waiting > 0) summary.Add($"{waiting} 项等待");
        var paused = children.Count(row => row.Status == UploadStatus.Paused);
        if (paused > 0) summary.Add($"{paused} 项已暂停");
        var canceled = children.Count(row => row.Status == UploadStatus.Canceled);
        if (canceled > 0) summary.Add($"{canceled} 项已取消");
        var skipped = children.Count(row => row.Status == UploadStatus.Skipped);
        if (skipped > 0) summary.Add($"{skipped} 项已跳过");
        SetBand(children.Any(row => row.Band == TransferBand.Attention) ? TransferBand.Attention :
            active > 0 ? TransferBand.Active : paused > 0 ? TransferBand.Paused :
            done == total ? TransferBand.Completed : TransferBand.Ended);
        Bytes = string.Join(" · ", summary);

        // Percent is meaningful only when the whole batch and its actual source sizes are known.
        var uploading = children.Any(row => row.Status == UploadStatus.Uploading);
        var knownSizes = children.Count == total && children.All(row => row.TotalBytes.HasValue);
        var totalBytes = knownSizes ? children.Sum(row => (double)row.TotalBytes.GetValueOrDefault()) : 0;
        var confirmed = children.Sum(row => (double)row.ConfirmedBytes.GetValueOrDefault());
        Progress = totalBytes > 0 ? Math.Clamp(confirmed * 100 / totalBytes, 0, 100) : 0;
        ProgressVisibility = uploading && (!knownSizes || totalBytes > 0) ? Visibility.Visible : Visibility.Collapsed;
        Indeterminate = uploading && (!knownSizes || !children.Any(row => row.ConfirmedBytes.HasValue));
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(null));
    }
    internal void Update(UploadItem item, bool canCreate)
    {
        Status = item.Status;
        SetBand(UploadPresentationPolicy.Tone(item) == UploadPresentationTone.Warning ? TransferBand.Attention :
            item.Status == UploadStatus.Completed && item.Snapshot.RemotePublished ? TransferBand.Completed :
            item.Status == UploadStatus.Paused ? TransferBand.Paused :
            UploadPresentationPolicy.IsActiveUpload(item.Status) ? TransferBand.Active :
            item.Status is UploadStatus.Skipped or UploadStatus.Canceled ? TransferBand.Ended : TransferBand.Attention);
        ReviewLabel = item.Status switch
        {
            UploadStatus.Conflict => "查看冲突", UploadStatus.OutcomeUnknown => "查看核实方式", _ => "查看详情",
        };
        CanPause = UploadPresentationPolicy.PrimaryUploadCommand(item) == UploadCommand.Pause;
        CanTogglePause = CanPause || item.Status == UploadStatus.Paused && UploadPresentationPolicy.CanUsePrimary(item, canCreate);
        PauseIcon = CanPause ? "pause" : "play";
        PauseLabel = CanPause ? "暂停上传" : "恢复上传";
        if (_generation != item.Snapshot.Generation)
        {
            _generation = item.Snapshot.Generation;
            _lastBytes = 0; _lastElapsed = default; _rate = 0;
        }
        if (item.Status == UploadStatus.Uploading && item.Progress is { } sent) Sample(sent.SentBytes, sent.Elapsed);
        else _rate = 0;
        ConfirmedBytes = item.Snapshot.ConfirmedOffset;
        TotalBytes = item.Snapshot.TotalBytes;
        ProgressVisibility = item.Status is UploadStatus.Uploading or UploadStatus.Paused or UploadStatus.Failed or UploadStatus.Canceled
            ? Visibility.Visible : Visibility.Collapsed;
        var p = UploadPresentationPolicy.Progress(item);
        Metrics = Speed > 0 ? $"{DownloadPresentationPolicy.FormatBytes((long)Speed)}/s" : "";
        Update(item.Name, UploadPresentationPolicy.UploadItemStatusLabel(item), p.ConfirmedText, item.DestinationDisplayPath, p.Value, p.IsIndeterminate);
    }
    internal void Update(DownloadItem item)
    {
        _download = item;
        var status = DownloadPresentationPolicy.EffectiveStatus(item);
        SetBand(DownloadPresentationPolicy.Tone(item) == DownloadPresentationTone.Warning ? TransferBand.Attention :
            status == DownloadStatus.Completed ? TransferBand.Completed : status == DownloadStatus.Paused ? TransferBand.Paused :
            status == DownloadStatus.Canceled ? TransferBand.Ended : TransferBand.Active);
        CanPause = item.CanPause;
        ReviewLabel = status switch
        {
            DownloadStatus.Conflict => "查看冲突", DownloadStatus.OutcomeUnknown => "查看核实方式", _ => "查看详情",
        };
        var p = DownloadPresentationPolicy.Progress(item);
        (_downloadRate ??= new()).Observe(item);
        var showReceived = status == DownloadStatus.Downloading;
        var showConfirmed = !showReceived && DownloadPresentationPolicy.HasRetainedProgress(item);
        ProgressVisibility = showReceived || showConfirmed ? Visibility.Visible : Visibility.Collapsed;
        ProgressName = showConfirmed ? "磁盘确认写入进度" : "下载接收进度";
        CanTogglePause = item.CanPause || item.CanResume;
        CanRemove = item.Snapshot.Uncertainty == TransferUncertainty.None && status is not (DownloadStatus.Publishing or DownloadStatus.Reconciling or DownloadStatus.Canceling or DownloadStatus.OutcomeUnknown);
        PauseIcon = item.CanResume ? "play" : "pause"; PauseLabel = item.CanResume ? "继续下载" : "暂停下载";
        var bytes = status == DownloadStatus.Completed ? DownloadPresentationPolicy.FileSizeText(item)
            : showConfirmed ? p.FlushedText : showReceived ? p.ActivityText : string.Empty;
        Update(item.Name, DownloadPresentationPolicy.Stage(item), bytes, item.DestinationDisplayPath,
            showConfirmed ? p.ConfirmedValue : p.Value, showReceived && p.IsIndeterminate);
        RefreshClock();
    }
    private void Sample(long bytes, TimeSpan elapsed)
    {
        if (elapsed == _lastElapsed) return;
        var seconds = (elapsed - _lastElapsed).TotalSeconds;
        if (seconds > 0 && bytes >= _lastBytes)
        {
            var sample = (bytes - _lastBytes) / seconds;
            _rate = _rate <= 0 ? sample : _rate * 0.6 + sample * 0.4;
        }
        else _rate = 0;
        _lastBytes = bytes; _lastElapsed = elapsed; _lastObservation = TimeProvider.System.GetTimestamp();
    }

    internal void RefreshClock()
    {
        if (_download is not { } item)
        {
            if (UploadSpeed == 0 && Metrics.Length != 0) SetMetrics("");
            return;
        }
        var status = DownloadPresentationPolicy.EffectiveStatus(item);
        var end = status == DownloadStatus.Completed ? item.Snapshot.UpdatedAt ?? DateTimeOffset.UtcNow : DateTimeOffset.UtcNow;
        var elapsed = item.Snapshot.CreatedAt is { } start ? end - start : item.Progress?.Elapsed ?? TimeSpan.Zero;
        var elapsedText = Duration(elapsed);
        var (speed, remaining) = _downloadRate?.Current ?? default;
        var rate = speed >= 1 ? $"{DownloadPresentationPolicy.FormatBytes((long)speed)}/s" : null;
        var metrics = status switch
        {
            DownloadStatus.Downloading when rate is not null && remaining is > 0 =>
                $"{rate}  ·  剩余 " +
                $"{Duration(TimeSpan.FromSeconds(Math.Min(remaining.Value / speed, TimeSpan.MaxValue.TotalSeconds / 2)))}  ·  已用 {elapsedText}",
            DownloadStatus.Downloading when rate is not null => $"{rate}  ·  已用 {elapsedText}",
            DownloadStatus.Downloading => "速度 —  ·  已用 " + elapsedText,
            DownloadStatus.Completed when item.Snapshot.UpdatedAt is not null && item.Snapshot.CreatedAt is not null => "总耗时 " + elapsedText,
            _ => string.Empty,
        };
        SetMetrics(metrics);
    }
    private void SetMetrics(string metrics)
    {
        if (Metrics == metrics) return;
        Metrics = metrics;
        PropertyChanged?.Invoke(this, new(nameof(Metrics)));
        PropertyChanged?.Invoke(this, new(nameof(MetricsVisibility)));
        PropertyChanged?.Invoke(this, new(nameof(AccessibleName)));
        PropertyChanged?.Invoke(this, new(nameof(Summary)));
    }
    private static string Duration(TimeSpan value) => value < TimeSpan.Zero ? "0:00" : value.TotalHours >= 1 ? $"{(int)value.TotalHours}:{value.Minutes:00}:{value.Seconds:00}" : $"{(int)value.TotalMinutes}:{value.Seconds:00}";
    private void Update(string name, string stage, string bytes, string destination, double progress, bool indeterminate)
    {
        if (Name != name) _artwork = null;
        Name = name; Stage = stage; Bytes = bytes; Destination = destination; Progress = progress; Indeterminate = indeterminate;
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(null));
    }
}
