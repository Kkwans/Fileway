using System.Runtime.InteropServices.WindowsRuntime;
using Fileway.App.Controls.Browser;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.Foundation;
using Windows.Graphics.Imaging;

namespace Fileway.App.Controls.Playback;

public sealed partial class ScreenboxPlayerControls
{
    private IVideoSpriteService? _sprites;
    private RemoteResourceRef? _spriteResource;
    private VideoSpriteGeometry? _spriteGeometry;
    private CancellationTokenSource? _spriteCancellation;
    private bool _spriteAttempted;
    private bool _seekPointerOver;
    private long _spriteEpoch;
    private long _spriteRetryAfter;
    private double _previewSeconds, _previewX;
    private long _previewClock = -1;
    private (int X, int Y)? _displayedTile;
    private bool _placementQueued;
    private readonly TranslateTransform _previewTranslation = new();
    private readonly TranslateTransform _spriteTranslation = new();

    internal void SetSpriteSource(IVideoSpriteService? sprites, RemoteResourceRef? resource)
    {
        _sprites = sprites; _spriteResource = resource;
        SeekPreviewCard.RenderTransform = _previewTranslation;
        SpriteSheetImage.RenderTransform = _spriteTranslation;
        SeekSlider.AddHandler(PointerEnteredEvent, new PointerEventHandler(Sprite_PointerEntered), true);
        SeekSlider.AddHandler(PointerMovedEvent, new PointerEventHandler(Sprite_PointerMoved), true);
        SeekSlider.AddHandler(PointerExitedEvent, new PointerEventHandler(Sprite_PointerExited), true);
        ControlsVisibilityChanged += (_, _) => { if (!ControlsVisible) { _seekPointerOver = false; HideSeekPreview(); } };
    }
    private void Sprite_PointerEntered(object sender, PointerRoutedEventArgs args)
    {
        _seekPointerOver = true;
        Sprite_PointerMoved(sender, args);
        NotifyActivity();
    }
    private void Sprite_PointerMoved(object sender, PointerRoutedEventArgs args)
    {
        if (_disposed || _audioOnly || !SeekSlider.IsEnabled || SeekSlider.ActualWidth <= 0) return;
        var x = Math.Clamp(args.GetCurrentPoint(SeekSlider).Position.X, 0, SeekSlider.ActualWidth);
        ShowSeekPreview(_seeking ? SeekSlider.Value : SeekSlider.Minimum + x / SeekSlider.ActualWidth * (SeekSlider.Maximum - SeekSlider.Minimum), x);
    }
    private void Sprite_PointerExited(object sender, PointerRoutedEventArgs args)
    {
        _seekPointerOver = false;
        if (!_seeking) HideSeekPreview();
        NotifyActivity();
    }
    private void ShowSeekPreview(double seconds, double? x = null)
    {
        if (_disposed || _audioOnly || !double.IsFinite(seconds)) return;
        _previewSeconds = Math.Clamp(seconds, SeekSlider.Minimum, SeekSlider.Maximum);
        _previewX = x ?? (_previewSeconds - SeekSlider.Minimum) / Math.Max(1, SeekSlider.Maximum - SeekSlider.Minimum) * SeekSlider.ActualWidth;
        var second = (long)_previewSeconds;
        if (_previewClock != second)
        {
            SeekPreviewTime.Text = Clock(TimeSpan.FromSeconds(second));
            _previewClock = second;
        }
        if (SeekPreviewCard.Visibility != Visibility.Visible)
        {
            SeekPreviewCard.Visibility = Visibility.Visible;
            PlaceSeekPreview(force: true);
            RenderSpriteTile();
        }
        else if (!_placementQueued)
        {
            // ValueChanged and PointerMoved often describe the same input. Coalesce
            // their layout / native region work while retaining the latest position.
            _placementQueued = DispatcherQueue.TryEnqueue(() =>
            {
                _placementQueued = false;
                if (_disposed || SeekPreviewCard.Visibility != Visibility.Visible) return;
                PlaceSeekPreview();
                RenderSpriteTile();
            });
        }
        if (!_spriteAttempted && Environment.TickCount64 >= _spriteRetryAfter && _sprites is not null && _spriteResource is not null)
        { _spriteAttempted = true; _ = LoadSpriteAsync(); }
    }
    private void PlaceSeekPreview(bool force = false)
    {
        if (_disposed || XamlRoot is null || SeekPreviewCard.Visibility != Visibility.Visible) return;
        var origin = SeekSlider.TransformToVisual(Root).TransformPoint(new Point(0, 0));
        var width = _spriteGeometry is { } geometry ? geometry.Width + 18d : 72d;
        var height = _spriteGeometry is { } image ? image.Height + 44d : 38d;
        var left = Math.Clamp(origin.X + _previewX - width / 2, 8, Math.Max(8, ActualWidth - width - 8));
        var top = Math.Max(8, origin.Y - height - 10);
        // Change only composition offsets during a drag. Margin would invalidate
        // measure/arrange of the entire HUD for every preview position.
        if (!force && _previewTranslation.X == left && _previewTranslation.Y == top) return;
        _previewTranslation.X = left;
        _previewTranslation.Y = top;
        NotifyMaterialBoundsChanged();
    }
    internal Rect? GetSeekPreviewBounds()
    {
        if (_disposed || SeekPreviewCard.Visibility != Visibility.Visible) return null;
        var width = _spriteGeometry is { } geometry ? geometry.Width + 18d : 72d;
        var height = _spriteGeometry is { } image ? image.Height + 44d : 38d;
        return new Rect(_previewTranslation.X, _previewTranslation.Y,
            Math.Max(width, SeekPreviewCard.ActualWidth), Math.Max(height, SeekPreviewCard.ActualHeight));
    }
    private void HideSeekPreview()
    {
        if (SeekPreviewCard.Visibility != Visibility.Visible) return;
        SeekPreviewCard.Visibility = Visibility.Collapsed;
        NotifyMaterialBoundsChanged();
    }
    private void RenderSpriteTile()
    {
        if (_spriteGeometry is not { } geometry) return;
        var (x, y) = geometry.TileAt(TimeSpan.FromSeconds(_previewSeconds));
        if (_displayedTile == (x, y)) return;
        _displayedTile = (x, y);
        _spriteTranslation.X = -x;
        _spriteTranslation.Y = -y;
    }
    private async Task LoadSpriteAsync()
    {
        var epoch = _spriteEpoch;
        var generation = _snapshot.Generation;
        using var cancellation = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        _spriteCancellation = cancellation;
        bool Current() => !_disposed && epoch == _spriteEpoch && _snapshot.Generation == generation && !cancellation.IsCancellationRequested;
        try
        {
            await Task.Delay(180, cancellation.Token);
            if (!Current()) return;
            if (SeekPreviewCard.Visibility != Visibility.Visible) { _spriteAttempted = false; return; }
            await using var asset = await _sprites!.OpenVideoSpriteAsync(_spriteResource!, cancellation.Token);
            if (!Current()) return;
            if (asset is null || !asset.Geometry.IsValid) { RetrySpriteLater(); return; }
            using var random = asset.Sheet.Content.AsRandomAccessStream();
            var decoder = await BitmapDecoder.CreateAsync(random).AsTask(cancellation.Token);
            var geometry = asset.Geometry;
            if (decoder.PixelWidth != geometry.SheetWidth || decoder.PixelHeight != geometry.SheetHeight ||
                decoder.DecoderInformation.CodecId != BitmapDecoder.JpegDecoderId && decoder.DecoderInformation.CodecId != BitmapDecoder.PngDecoderId)
                throw new InvalidDataException("Preview geometry mismatch.");
            using var bitmap = await decoder.GetSoftwareBitmapAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Premultiplied).AsTask(cancellation.Token);
            if (!Current()) return;
            // The HUD can detach/reappear long after the decoder frame is disposed.
            // One independent premultiplied BGRA sheet, bounded by VideoSpriteGeometry.
            var source = BrowserThumbnailController.CopyPreview(bitmap);
            if (!Current()) return;
            _spriteGeometry = geometry;
            SpriteViewport.Width = geometry.Width; SpriteViewport.Height = geometry.Height;
            SpriteViewport.Clip = new RectangleGeometry { Rect = new Rect(0, 0, geometry.Width, geometry.Height) };
            SpriteSheetImage.Width = geometry.SheetWidth; SpriteSheetImage.Height = geometry.SheetHeight;
            SpriteSheetImage.Source = source; SpriteSheetImage.Visibility = Visibility.Visible;
            SpriteViewport.Visibility = Visibility.Visible;
            RenderSpriteTile(); PlaceSeekPreview(force: true);
        }
        catch (OperationCanceledException) { }
        catch (Exception) { if (Current()) RetrySpriteLater(); }
        finally { if (ReferenceEquals(_spriteCancellation, cancellation)) _spriteCancellation = null; }
    }
    private void ResetSpritePreview()
    {
        ++_spriteEpoch; _spriteAttempted = false; _spriteRetryAfter = 0; _spriteGeometry = null;
        _displayedTile = null;
        if (_spriteCancellation is { } cancellation) _ = CancelSpriteAsync(cancellation);
        HideSeekPreview(); SpriteSheetImage.Source = null;
        SpriteSheetImage.Visibility = Visibility.Collapsed;
        SpriteViewport.Visibility = Visibility.Collapsed;
    }
    private void RetrySpriteLater()
    {
        _spriteAttempted = false;
        _spriteRetryAfter = Environment.TickCount64 + 5000;
    }
    private static async Task CancelSpriteAsync(CancellationTokenSource cancellation)
    { try { await cancellation.CancelAsync(); } catch (Exception) { /* Retirement must not interrupt the player. */ } }
}
