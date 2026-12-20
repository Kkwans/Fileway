using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Graphics.Imaging;

namespace Fileway.App.Controls.Settings;

public sealed partial class CacheGalleryContent : UserControl, IDisposable
{
    private const int PageSize = 6;
    private readonly ILocalCacheGalleryService _service;
    private readonly AccountKey _account;
    private readonly Func<bool> _isCurrent;
    private readonly CancellationTokenSource _cancellation;
    private readonly CancellationToken _token;
    private LocalCacheGallery? _gallery;
    private int _page;
    private bool _busy;
    private string _summary = string.Empty;
    private string _summaryNote = string.Empty;
    private int _columns = 3;
    private double _viewportHeight = double.PositiveInfinity;
    private Button? _viewed;
    private readonly HashSet<LocalCacheImage> _selection = new(ReferenceEqualityComparer.Instance);
    private DateTimeOffset _listedAt;
    private CancellationTokenSource? _cleanup;
    internal bool IsCleaning => _cleanup is not null;
    internal event Action<bool>? ReviewChanged;

    public CacheGalleryContent(ILocalCacheGalleryService service, AccountKey account, Func<bool> isCurrent, CancellationToken lifetime)
    {
        _service = service;
        _account = account;
        _isCurrent = isCurrent;
        _cancellation = CancellationTokenSource.CreateLinkedTokenSource(lifetime);
        _token = _cancellation.Token;
        InitializeComponent();
        if (_service is ILocalCacheGalleryCleanupService)
            GalleryIntroduction.Text = "仅显示当前账号的本机缩略图。点击图片预览，勾选可跨页清理，不影响服务器原件或已下载文件。";
        SortOrder.SelectionChanged += FilterChanged;
        AgeFilter.SelectionChanged += FilterChanged;
        Loaded += OnLoaded;
    }

    private bool IsCurrent => !_token.IsCancellationRequested && _isCurrent();

    private async void OnLoaded(object sender, RoutedEventArgs e)
    {
        Loaded -= OnLoaded;
        await LoadAsync(refresh: true, page: 0);
    }

    private async void FilterChanged(object sender, SelectionChangedEventArgs args)
    {
        if (_gallery is not null) await LoadAsync(refresh: false, page: 0);
    }

    private bool MatchesFilter(LocalCacheImage item)
    {
        int days = AgeFilter.SelectedIndex switch { 1 => 7, 2 => 30, 3 => 90, _ => 0 };
        return days == 0 || item.LastUsed <= _listedAt.AddDays(-days);
    }

    private async void Refresh_Click(object sender, RoutedEventArgs e)
    {
        RemovalFeedback.IsOpen = false;
        await LoadAsync(refresh: true, page: _page);
    }

    private async void Previous_Click(object sender, RoutedEventArgs e) => await LoadAsync(refresh: false, page: _page - 1);
    private async void Next_Click(object sender, RoutedEventArgs e) => await LoadAsync(refresh: false, page: _page + 1);

    private async Task LoadAsync(bool refresh, int page)
    {
        if (_busy || !IsCurrent || _viewed is not null || RemovalReview.Visibility == Visibility.Visible) return;
        _busy = true;
        if (refresh) _selection.Clear();
        SelectionBar.Visibility = Visibility.Collapsed;
        AgeFilter.IsEnabled = SortOrder.IsEnabled = false;
        RefreshButton.IsEnabled = PreviousButton.IsEnabled = NextButton.IsEnabled = false;
        Progress.Visibility = Visibility.Visible;
        Progress.IsIndeterminate = true;
        SetStatus("正在读取本机缩略图…", announce: false);
        // Reserve the previous page's height while its replacement is decoded.
        Tiles.MinHeight = Tiles.ActualHeight;
        Tiles.Children.Clear();
        Tiles.Opacity = 0;
        try
        {
            if (refresh || _gallery is null)
            {
                _gallery = await _service.ListCacheImagesAsync(_account, _token);
                _listedAt = DateTimeOffset.UtcNow;
            }
            if (!IsCurrent) return;
            var gallery = _gallery;
            var filtered = gallery.Images.Where(MatchesFilter).ToArray();
            var ordered = SortOrder.SelectedIndex switch
            {
                1 => filtered.OrderBy(item => item.LastUsed),
                2 => filtered.OrderByDescending(item => item.Bytes),
                3 => filtered.OrderBy(item => item.Bytes),
                _ => filtered.OrderByDescending(item => item.LastUsed),
            };
            int pages = Math.Max(1, (filtered.Length + PageSize - 1) / PageSize);
            _page = Math.Clamp(page, 0, pages - 1);
            int index = 0, missing = 0;
            foreach (var item in ordered.Skip(_page * PageSize).Take(PageSize))
            {
                try
                {
                    var bytes = await _service.ReadCacheImageAsync(_account, item, _token);
                    if (!IsCurrent) return;
                    var bitmap = await DecodeAsync(bytes, _token);
                    if (!IsCurrent) return;
                    AddTile(item, bitmap, index, _page * PageSize + index + missing + 1);
                    index++;
                }
                catch (FilewayException error) when (error.Error.Code is ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired or ErrorCode.SourceChanged)
                {
                    throw;
                }
                catch (Exception)
                {
                    if (!IsCurrent) return;
                    _selection.Remove(item);
                    missing++;
                }
            }
            _summary = gallery.Images.Count == 0
                ? "还没有缩略图"
                : AgeFilter.SelectedIndex > 0
                    ? $"符合条件 {filtered.Length} 张"
                    : $"{(gallery.Truncated ? "最近" : "共")} {filtered.Length} 张缩略图";
            if (filtered.Length > 0) _summary += $" · {DownloadPresentationPolicy.FormatBytes(filtered.Sum(item => item.Bytes))}";
            if (pages > 1) _summary += $" · 第 {_page + 1} / {pages} 页";
            _summaryNote = gallery.Images.Count == 0
                ? "浏览文件时成功载入的图片缩略图会出现在这里。"
                : AgeFilter.SelectedIndex > 0 ? $"筛选范围为{(gallery.Truncated ? "最近使用的" : "已列出的")} {gallery.Images.Count} 张缩略图。"
                : string.Empty;
            if (missing > 0) _summaryNote += $"本页 {missing} 张已清理或无法读取，请刷新。";
            SetStatus(_summary, _summaryNote);
            Pager.Visibility = pages > 1 ? Visibility.Visible : Visibility.Collapsed;
            PreviousButton.IsEnabled = _page > 0;
            NextButton.IsEnabled = _page + 1 < pages;
            RefreshButton.Content = "刷新";
        }
        catch (Exception error)
        {
            if (!IsCurrent) return;
            _gallery = null;
            _selection.Clear();
            Tiles.Children.Clear();
            Pager.Visibility = Visibility.Collapsed;
            SetStatus("暂时无法读取缩略图", error is FilewayException failure ? failure.Error.Message : "请检查本机缓存目录后重试。");
            RefreshButton.Content = "重试";
        }
        finally
        {
            _busy = false;
            if (IsCurrent)
            {
                Progress.IsIndeterminate = false;
                Progress.Visibility = Visibility.Collapsed;
                RefreshButton.IsEnabled = true;
                AgeFilter.IsEnabled = true;
                SortOrder.IsEnabled = _gallery?.Images.Count > 1;
                Tiles.MinHeight = 0;
                Tiles.Opacity = 1;
                foreach (var tile in Tiles.Children.OfType<Grid>())
                    foreach (var control in tile.Children.OfType<Control>()) control.IsEnabled = true;
                ShowGrid();
            }
        }
    }

    private static async Task<BitmapImage> DecodeAsync(byte[] bytes, CancellationToken token)
    {
        using var memory = new MemoryStream(bytes, writable: false);
        using var stream = memory.AsRandomAccessStream();
        var decoder = await BitmapDecoder.CreateAsync(stream).AsTask(token);
        if (decoder.PixelWidth is 0 or > 1024 || decoder.PixelHeight is 0 or > 1024 ||
            decoder.DecoderInformation.CodecId != BitmapDecoder.JpegDecoderId &&
            decoder.DecoderInformation.CodecId != BitmapDecoder.PngDecoderId)
            throw new InvalidDataException("Unexpected cache thumbnail.");
        stream.Seek(0);
        var bitmap = new BitmapImage();
        await bitmap.SetSourceAsync(stream).AsTask(token);
        return bitmap;
    }

    private void SetStatus(string title, string? note = null, bool announce = true)
    {
        StatusText.Text = title;
        StatusNote.Text = note ?? string.Empty;
        StatusNote.Visibility = string.IsNullOrEmpty(note) ? Visibility.Collapsed : Visibility.Visible;
        // One polite payload, not two competing live text elements. The visual
        // note remains a separately navigable non-live TextBlock.
        var accessible = string.IsNullOrEmpty(note) ? title : $"{title}。{note}";
        if (string.Equals(AutomationProperties.GetName(StatusHeading), accessible, StringComparison.Ordinal)) return;
        AutomationProperties.SetName(StatusHeading, accessible);
        if (announce && StatusHeading.IsLoaded)
            FrameworkElementAutomationPeer.CreatePeerForElement(StatusHeading)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
    }

    private void GalleryLayout_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        var width = args.NewSize.Width;
        if (width <= 0 || Tiles is null || PreviewImage is null) return;

        // Keep a usable thumbnail lane without rebuilding tile instances or moving keyboard focus.
        var columns = width < 356 ? 2 : 3;
        if (columns != _columns)
        {
            var compact = columns == 2;
            Grid.SetColumnSpan(SortOrder, compact ? 2 : 1);
            Grid.SetColumnSpan(SelectionSummary, compact ? 2 : 1);
            foreach (var field in new FrameworkElement[] { AgeFilter, SelectionActions })
            {
                Grid.SetRow(field, compact ? 1 : 0);
                Grid.SetColumn(field, compact ? 0 : 1);
                Grid.SetColumnSpan(field, compact ? 2 : 1);
            }
            _columns = columns;
            if (columns == 3) Tiles.ColumnDefinitions.Add(new ColumnDefinition());
            else Tiles.ColumnDefinitions.RemoveAt(2);
            for (int index = 0; index < Tiles.Children.Count; index++)
                if (Tiles.Children[index] is FrameworkElement tile) PositionTile(tile, index);
        }
        UpdatePreviewHeight(width);
    }

    internal void SetViewportHeight(double height)
    {
        _viewportHeight = height;
        if (GalleryLayout.ActualWidth > 0) UpdatePreviewHeight(GalleryLayout.ActualWidth);
    }

    private void PreviewHeader_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (GalleryLayout.ActualWidth > 0) UpdatePreviewHeight(GalleryLayout.ActualWidth);
    }

    private void UpdatePreviewHeight(double width)
    {
        if (PreviewSurface is not { Visibility: Visibility.Visible }) return;
        // Measure the rendered headings rather than assuming one line or
        // a fixed font size. Keep scrolling available in extremely short windows.
        var padding = PreviewSurface.Padding.Top + PreviewSurface.Padding.Bottom +
            PreviewSurface.BorderThickness.Top + PreviewSurface.BorderThickness.Bottom;
        var used = BackButton.ActualHeight + StatusHeading.ActualHeight + 2 * GalleryLayout.Spacing + padding;
        PreviewImage.Height = Math.Min(Math.Clamp(width * .60, 160, 310), Math.Max(92, _viewportHeight - used - 3));
    }

    private void PositionTile(FrameworkElement tile, int index)
    {
        Grid.SetRow(tile, index / _columns);
        Grid.SetColumn(tile, index % _columns);
    }

    private void AddTile(LocalCacheImage item, BitmapImage bitmap, int index, int ordinal)
    {
        var caption = $"缩略图 {ordinal}";
        var size = DownloadPresentationPolicy.FormatBytes(item.Bytes);
        var lastUsed = item.LastUsed.ToLocalTime();
        var details = $"上次使用 {lastUsed:g} · {size}";
        var frame = new Grid { RowSpacing = 4 };
        frame.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        frame.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var button = new Button
        {
            Style = (Style)Application.Current.Resources["FwSecondaryButtonStyle"],
            HorizontalAlignment = HorizontalAlignment.Stretch,
            HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Height = 88,
            IsEnabled = false,
            Padding = new Thickness(4),
            Content = new Image { Source = bitmap, Stretch = Stretch.Uniform, Height = 78 },
        };
        AutomationProperties.SetName(button, $"预览{caption}，{details}");
        AutomationProperties.SetAutomationId(button, $"CacheImage{index + 1}");
        ToolTipService.SetToolTip(button, $"预览本机{caption} · {details}");
        button.Click += (_, _) =>
        {
            if (!IsCurrent || _busy || RemovalReview.Visibility == Visibility.Visible) return;
            _viewed = button;
            PreviewImage.Source = bitmap;
            PreviewSurface.Visibility = BackButton.Visibility = Visibility.Visible;
            HideGrid();
            SetStatus(caption, details);
            UpdatePreviewHeight(GalleryLayout.ActualWidth);
            BackButton.Focus(FocusState.Programmatic);
        };
        frame.Children.Add(button);
        var metadata = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        metadata.Children.Add(new TextBlock { Text = size, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
            FontSize = 12, TextTrimming = TextTrimming.CharacterEllipsis });
        metadata.Children.Add(new TextBlock { Text = lastUsed.ToString("yyyy-MM-dd", System.Globalization.CultureInfo.InvariantCulture),
            Style = (Style)Application.Current.Resources["FwCaptionTextStyle"], TextWrapping = TextWrapping.NoWrap,
            TextTrimming = TextTrimming.CharacterEllipsis });
        ToolTipService.SetToolTip(metadata, details);
        Grid.SetRow(metadata, 1);
        frame.Children.Add(metadata);
        if (_service is ILocalCacheGalleryCleanupService)
        {
            // Keep selection outside the image so neither hit area obscures the other.
            metadata.Margin = new Thickness(32, 0, 0, 0);
            var check = new CheckBox
            {
                IsChecked = _selection.Contains(item), IsEnabled = false,
                MinWidth = 0, Width = 28, HorizontalAlignment = HorizontalAlignment.Left,
                Margin = new Thickness(4, 0, 0, 0),
            };
            AutomationProperties.SetName(check, $"选择{caption}，{details}");
            AutomationProperties.SetAutomationId(check, $"SelectCacheImage{index + 1}");
            ToolTipService.SetToolTip(check, "选择或取消选择这张本机缩略图");
            check.Click += (_, _) =>
            {
                if (!IsCurrent || _busy || RemovalReview.Visibility == Visibility.Visible) return;
                if (check.IsChecked == true) _selection.Add(item); else _selection.Remove(item);
                UpdateSelection();
            };
            Grid.SetRow(check, 1);
            frame.Children.Add(check);
        }
        PositionTile(frame, index);
        Tiles.Children.Add(frame);
    }

    private void HideGrid()
    {
        Tiles.Visibility = GalleryActions.Visibility = GalleryIntroduction.Visibility = Filters.Visibility =
            SelectionBar.Visibility = RemovalFeedback.Visibility = Visibility.Collapsed;
    }

    private void ShowGrid()
    {
        Tiles.Visibility = Tiles.Children.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        Filters.Visibility = _gallery?.Images.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        GalleryActions.Visibility = GalleryIntroduction.Visibility = RemovalFeedback.Visibility = Visibility.Visible;
        UpdateSelection();
    }

    private void Back_Click(object sender, RoutedEventArgs e) => GoBack();

    internal bool GoBack()
    {
        if (!IsCurrent) return false;
        if (RemovalReview.Visibility == Visibility.Visible)
        {
            CancelRemoval();
            return true;
        }
        if (_viewed is null) return false;
        PreviewImage.Source = null;
        PreviewSurface.Visibility = BackButton.Visibility = Visibility.Collapsed;
        ShowGrid();
        SetStatus(_summary, _summaryNote);
        _viewed.Focus(FocusState.Programmatic);
        _viewed = null;
        return true;
    }

    private string SelectionDescription()
    {
        int hidden = _selection.Count(item => !MatchesFilter(item));
        return $"已选 {_selection.Count} 张 · {DownloadPresentationPolicy.FormatBytes(_selection.Sum(item => item.Bytes))}" +
            (hidden == 0 ? "" : $"（含筛选外 {hidden} 张）");
    }

    private void UpdateSelection()
    {
        SelectionBar.Visibility = _selection.Count == 0 ? Visibility.Collapsed : Visibility.Visible;
        SelectionSummary.Text = SelectionDescription();
    }

    private void ClearSelection_Click(object sender, RoutedEventArgs args)
    {
        if (!IsCurrent || _busy) return;
        _selection.Clear();
        foreach (var frame in Tiles.Children.OfType<Grid>())
            foreach (var check in frame.Children.OfType<CheckBox>()) check.IsChecked = false;
        UpdateSelection();
        RefreshButton.Focus(FocusState.Programmatic);
    }

    private void ReviewRemoval_Click(object sender, RoutedEventArgs args)
    {
        if (!IsCurrent || _busy || _selection.Count == 0) return;
        HideGrid();
        RemovalReview.Visibility = Visibility.Visible;
        ReviewChanged?.Invoke(true);
        SetStatus("清理选中的本机缩略图？", SelectionDescription());
        ToolTipService.SetToolTip(CancelRemovalButton, "返回图库并保留选择 (Esc)");
        RemovalImpact.Text = "将清理所有页面中勾选的缩略图，跳过正在使用或已变化的项目。服务器原件和已下载文件不受影响。";
        CancelRemovalButton.Focus(FocusState.Keyboard);
    }

    private void CancelRemoval_Click(object sender, RoutedEventArgs args) => CancelRemoval();

    internal void CancelRemoval()
    {
        if (_cleanup is not null)
        {
            CancelRemovalButton.IsEnabled = false;
            RemovalImpact.Text = "正在停止并核对本次清理结果…";
            _cleanup.Cancel();
            return;
        }
        RemovalReview.Visibility = Visibility.Collapsed;
        ReviewChanged?.Invoke(false);
        ShowGrid();
        SetStatus(_summary, _summaryNote);
        RemoveSelectedButton.Focus(FocusState.Keyboard);
    }

    private async void ConfirmRemoval_Click(object sender, RoutedEventArgs args)
    {
        if (!IsCurrent || _busy || RemovalReview.Visibility != Visibility.Visible ||
            _service is not ILocalCacheGalleryCleanupService cleanup || _selection.Count == 0) return;
        _busy = true;
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(_token);
        _cleanup = stop;
        ConfirmRemovalButton.IsEnabled = false;
        CancelRemovalButton.Content = "停止清理";
        ToolTipService.SetToolTip(CancelRemovalButton, "停止后续清理并核对已提交的结果 (Esc)");
        SetStatus("正在清理本机缩略图", SelectionDescription());
        Progress.Visibility = Visibility.Visible;
        var items = _selection.ToArray();
        Progress.Maximum = items.Length;
        Progress.Value = 0;
        int removed = 0, skipped = 0, changed = 0, unknown = 0;
        long bytes = 0;
        try
        {
            for (int i = 0; i < items.Length && !stop.IsCancellationRequested && IsCurrent; i++)
            {
                RemovalImpact.Text = $"正在核对并清理第 {i + 1} / {items.Length} 张本机缩略图…";
                var item = items[i];
                var result = await cleanup.RemoveCacheImageAsync(_account, item, stop.Token);
                if (!IsCurrent) return;
                Progress.Value = i + 1;
                if (result == CacheImageRemoval.Removed) { ++removed; bytes += item.Bytes; }
                else if (result == CacheImageRemoval.Protected) ++skipped;
                else if (result == CacheImageRemoval.Changed) ++changed;
                else if (result == CacheImageRemoval.Canceled) break;
                else { ++unknown; break; }
            }
        }
        catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
        catch (Exception) { ++unknown; }
        finally
        {
            _cleanup = null;
            _busy = false;
        }
        if (!IsCurrent) return;
        RemovalReview.Visibility = Progress.Visibility = Visibility.Collapsed;
        ConfirmRemovalButton.IsEnabled = CancelRemovalButton.IsEnabled = true;
        ReviewChanged?.Invoke(false);
        GalleryIntroduction.Visibility = GalleryActions.Visibility = RemovalFeedback.Visibility = Visibility.Visible;
        CancelRemovalButton.Content = "返回选择";
        int remaining = items.Length - removed - skipped - changed - unknown;
        RemovalFeedback.Severity = unknown > 0 ? InfoBarSeverity.Warning :
            removed == items.Length ? InfoBarSeverity.Success : InfoBarSeverity.Informational;
        RemovalFeedback.Message = $"已清理本机缩略图 {removed} 张（{DownloadPresentationPolicy.FormatBytes(bytes)}）" +
            (skipped == 0 ? "" : $" · 使用中或受保护 {skipped} 张") +
            (changed == 0 ? "" : $" · 已变化或不存在 {changed} 张") +
            (remaining == 0 ? "" : $" · 未清理 {remaining} 张") +
            (unknown == 0 ? "" : $" · 待核实 {unknown} 张。已停止后续清理，请核对图库，未重复提交。");
        FloatingNotice.Show(RemovalFeedback);
        await LoadAsync(refresh: true, page: _page);
        if (IsCurrent) RefreshButton.Focus(FocusState.Programmatic);
    }

    public void Dispose()
    {
        _cancellation.Cancel();
        FloatingNotice.Detach(RemovalFeedback);
        _selection.Clear();
        PreviewImage.Source = null;
        Tiles.Children.Clear();
        _viewed = null;
        _gallery = null;
        _cancellation.Dispose();
    }
}


/// <summary>One stable native live region with an explicit name, independent of visual line breaks.</summary>
public sealed class CacheGalleryStatusPanel : StackPanel
{
    protected override AutomationPeer OnCreateAutomationPeer() => new StatusAutomationPeer(this);

    private sealed class StatusAutomationPeer(CacheGalleryStatusPanel owner) : FrameworkElementAutomationPeer(owner)
    {
        protected override string GetClassNameCore() => nameof(CacheGalleryStatusPanel);
        protected override AutomationControlType GetAutomationControlTypeCore() => AutomationControlType.Group;
    }
}
