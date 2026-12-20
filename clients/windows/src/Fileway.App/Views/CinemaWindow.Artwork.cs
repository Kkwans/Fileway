using System.Runtime.InteropServices.WindowsRuntime;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    // Read the palette and the bounded sharp image from the same authorized still.
    private static async Task<DecodedArtwork> DecodeSceneAsync(IRandomAccessStream source, int requestedWidth,
        bool portraitCover, CancellationToken token)
    {
        var decoder = await BitmapDecoder.CreateAsync(source).AsTask(token);
        var edge = portraitCover ? 800 : Math.Clamp(requestedWidth, 1920, 2560);
        var scale = Math.Min(1, edge / (double)Math.Max(decoder.PixelWidth, decoder.PixelHeight));
        var transform = new BitmapTransform
        {
            ScaledWidth = Math.Max(1, (uint)Math.Round(decoder.PixelWidth * scale)),
            ScaledHeight = Math.Max(1, (uint)Math.Round(decoder.PixelHeight * scale)),
            InterpolationMode = BitmapInterpolationMode.Fant,
        };
        var sample = await ImagePreviewDecoder.ReadAmbientAsync(decoder, token);
        token.ThrowIfCancellationRequested();
        var data = await decoder.GetPixelDataAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Premultiplied,
            transform, ExifOrientationMode.RespectExifOrientation, ColorManagementMode.ColorManageToSRgb).AsTask(token);
        token.ThrowIfCancellationRequested();
        int width = (int)transform.ScaledWidth, height = (int)transform.ScaledHeight;
        if (decoder.OrientedPixelWidth != decoder.PixelWidth) (width, height) = (height, width);
        var pixels = data.DetachPixelData();
        if (pixels.Length != width * height * 4) throw new InvalidDataException("Invalid artwork dimensions.");
        var ambient = sample is null || portraitCover ? null : await sample.CreateBackdropAsync(dark: true);
        token.ThrowIfCancellationRequested();
        return new(FromPixels(width, height, pixels), ambient, RequiredVeil(sample), sample);
    }

    private static WriteableBitmap FromPixels(int width, int height, byte[] pixels)
    {
        var result = new WriteableBitmap(width, height);
        using (var output = result.PixelBuffer.AsStream()) output.Write(pixels);
        result.Invalidate();
        return result;
    }
}
