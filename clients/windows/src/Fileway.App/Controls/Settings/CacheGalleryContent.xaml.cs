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

    public CacheGalleryContent(ILocalCacheGalleryService service, AccountKey account, Func<bool> isCurrent, CancellationToken lifetime)
    {
        _service = service;
        _account = account;
        _isCurrent = isCurrent;
        _cancellation = CancellationTokenSource.CreateLinkedTokenSource(lifetime);
        _token = _cancellation.Token;
        InitializeComponent();
        Loaded += OnLoaded;
    }

    private bool IsCurrent => !_token.IsCancellationRequested && _isCurrent();

    private async void OnLoaded(object sender, RoutedEventArgs e)
    {
        Loaded -= OnLoaded;
        await LoadAsync(refresh: true, page: 0);
    }

    private async void Refresh_Click(object sender, RoutedEventArgs e) => await LoadAsync(refresh: true, page: 0);
    private async void Previous_Click(object sender, RoutedEventArgs e) => await LoadAsync(refresh: false, page: _page - 1);
    private async void Next_Click(object sender, RoutedEventArgs e) => await LoadAsync(refresh: false, page: _page + 1);

    private async Task LoadAsync(bool refresh, int page)
    {
        if (_busy || !IsCurrent) return;
        _busy = true;
        RefreshButton.IsEnabled = PreviousButton.IsEnabled = NextButton.IsEnabled = false;
        Progress.Visibility = Visibility.Visible;
        Progress.IsIndeterminate = true;
        SetStatus("正在读取本机缩略图…", announce: false);
        Tiles.Children.Clear();
        Tiles.Visibility = Visibility.Collapsed;
        try
        {
            if (refresh || _gallery is null)
                _gallery = await _service.ListCacheImagesAsync(_account, _token);
            if (!IsCurrent) return;
            var gallery = _gallery;
            int pages = Math.Max(1, (gallery.Images.Count + PageSize - 1) / PageSize);
            _page = Math.Clamp(page, 0, pages - 1);
            int index = 0, missing = 0;
            foreach (var item in gallery.Images.Skip(_page * PageSize).Take(PageSize))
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
                catch (Exception)
                {
                    if (!IsCurrent) return;
                    missing++;
                }
            }
            _summary = gallery.Images.Count == 0
                ? "还没有缩略图"
                : gallery.Truncated
                    ? $"最近 {gallery.Images.Count} 张缩略图"
                    : $"{gallery.Images.Count} 张缩略图";
            if (pages > 1) _summary += $" · 第 {_page + 1} / {pages} 页";
            _summaryNote = gallery.Images.Count == 0
                ? "浏览文件时成功载入的图片缩略图会出现在这里。"
                : missing > 0 ? $"本页 {missing} 张已清理或无法读取，可以刷新。" : string.Empty;
            SetStatus(_summary, _summaryNote);
            Tiles.Visibility = index > 0 ? Visibility.Visible : Visibility.Collapsed;
            Pager.Visibility = pages > 1 ? Visibility.Visible : Visibility.Collapsed;
            PreviousButton.IsEnabled = _page > 0;
            NextButton.IsEnabled = _page + 1 < pages;
            RefreshButton.Content = "刷新";
        }
        catch (Exception)
        {
            if (!IsCurrent) return;
            _gallery = null;
            Pager.Visibility = Visibility.Collapsed;
            SetStatus("暂时无法读取缩略图", "请检查本机缓存目录后重试。");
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
                foreach (var tile in Tiles.Children.OfType<Button>()) tile.IsEnabled = true;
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
        var details = $"{item.LastUsed.ToLocalTime():g} · {DownloadPresentationPolicy.FormatBytes(item.Bytes)}";
        var button = new Button
        {
            Style = (Style)Application.Current.Resources["FwSecondaryButtonStyle"],
            HorizontalAlignment = HorizontalAlignment.Stretch,
            HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Height = 108,
            IsEnabled = false,
            Padding = new Thickness(6),
            Content = new Image { Source = bitmap, Stretch = Stretch.Uniform, Height = 96 },
        };
        AutomationProperties.SetName(button, $"{caption}，{details}");
        AutomationProperties.SetAutomationId(button, $"CacheImage{index + 1}");
        ToolTipService.SetToolTip(button, $"{caption} · {details}");
        button.Click += (_, _) =>
        {
            if (!IsCurrent) return;
            _viewed = button;
            PreviewImage.Source = bitmap;
            PreviewSurface.Visibility = BackButton.Visibility = Visibility.Visible;
            Tiles.Visibility = GalleryActions.Visibility = GalleryIntroduction.Visibility = Visibility.Collapsed;
            SetStatus(caption, details);
            UpdatePreviewHeight(GalleryLayout.ActualWidth);
            BackButton.Focus(FocusState.Programmatic);
        };
        PositionTile(button, index);
        Tiles.Children.Add(button);
    }

    private void Back_Click(object sender, RoutedEventArgs e)
    {
        PreviewImage.Source = null;
        PreviewSurface.Visibility = BackButton.Visibility = Visibility.Collapsed;
        Tiles.Visibility = GalleryActions.Visibility = GalleryIntroduction.Visibility = Visibility.Visible;
        SetStatus(_summary, _summaryNote);
        _viewed?.Focus(FocusState.Programmatic);
        _viewed = null;
    }

    public void Dispose()
    {
        _cancellation.Cancel();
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
