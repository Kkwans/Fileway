using System.Runtime.InteropServices.WindowsRuntime;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    // Both images come from the authorized still. Keep the sharp copy bounded
    // (including very tall posters) and never request a frame from the player.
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
        var contrast = RequiredVeil(sample);
        var (atmosphere, extension) = await Task.Run(() =>
        {
            var colors = GradeAtmosphere(sample, out var highlights);
            if (!portraitCover) FeatherEdges(pixels, width, height, highlights, token);
            return (colors, portraitCover ? null : ExtendEdges(pixels, width, height));
        }, token);
        token.ThrowIfCancellationRequested();
        return new(FromPixels(width, height, pixels), atmosphere is null || sample is null
            ? null : FromPixels(sample.Width, sample.Height, atmosphere), contrast,
            extension is null ? null : FromPixels(extension.Width, extension.Height, extension.Pixels));
    }

    private static WriteableBitmap FromPixels(int width, int height, byte[] pixels)
    {
        var result = new WriteableBitmap(width, height);
        using (var output = result.PixelBuffer.AsStream()) output.Write(pixels);
        result.Invalidate();
        return result;
    }

    // Give coloured midtones more weight than letterboxing or a studio-white
    // surround. Keep the spatial variation of the existing preview blur.
    private static byte[]? GradeAtmosphere(ImageAmbientSample? sample, out double highlights)
    {
        highlights = 0;
        if (sample is null) return null;
        var px = sample.Pixels;
        int visible = 0, light = 0, midtones = 0;
        for (int i = 0; i < px.Length; i += 4)
        {
            if (px[i + 3] < 176) { px[i + 3] = 0; continue; }
            visible++;
            var peak = Math.Max(px[i], Math.Max(px[i + 1], px[i + 2]));
            var low = Math.Min(px[i], Math.Min(px[i + 1], px[i + 2]));
            if (low > 202) light++;
            if (peak < 24 || low > 222) { px[i + 3] = 0; continue; }
            midtones++;
            px[i + 3] = (byte)Math.Min(255, 60 + (peak - low) * 3);
        }
        if (visible == 0) return null;
        highlights = Math.Clamp((light / (double)visible - .04) / .39, 0, 1);
        if (midtones == 0) return null;
        return sample.BuildBackdrop(dark: true);
    }

    // Blend just the outer seam. Even at a corner, retain at least 90% of
    // the original alpha. The wider falloff is outside the image, in ExtendEdges.
    private static void FeatherEdges(byte[] pixels, int width, int height, double highlights, CancellationToken token)
    {
        var seam = Math.Min(12, Math.Min(width, height) * .012);
        for (int y = 0; y < height; y++)
        {
            if ((y & 31) == 0) token.ThrowIfCancellationRequested();
            var vertical = Math.Min(y, height - y - 1);
            for (int x = 0, i = y * width * 4; x < width; x++, i += 4)
            {
                var distance = Math.Min(vertical, Math.Min(x, width - x - 1));
                var opacity = .90 + .10 * Math.Min(1, (distance + .5) / seam);
                var gain = opacity;
                if (highlights > 0)
                {
                    var light = Math.Min(pixels[i], Math.Min(pixels[i + 1], pixels[i + 2]));
                    // Compress studio whites in RGB only, independently of coverage.
                    if (light > 155) gain *= 1 - .72 * highlights * (light - 155) / light;
                }
                if (gain >= 1) continue;
                for (int c = 0; c < 3; c++) pixels[i + c] = (byte)Math.Round(pixels[i + c] * gain);
                pixels[i + 3] = (byte)Math.Ceiling(pixels[i + 3] * opacity);
            }
        }
    }

    // Extend only the edge colours into the space around the still. The
    // low-resolution layer sits behind the untouched composition and is
    // magnified separately, so the fade never consumes the first or last row.
    private static ImageAmbientSample ExtendEdges(byte[] pixels, int width, int height)
    {
        double scale = 160d / Math.Max(width, height);
        int w = Math.Max(1, (int)Math.Round(width * scale)), h = Math.Max(1, (int)Math.Round(height * scale));
        var halo = new byte[w * h * 4];
        for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++)
        {
            // Match the independent surround's scale about its centre.
            var u = ((x + .5) / w - .5) * SurroundScale + .5;
            var v = ((y + .5) / h - .5) * SurroundScale + .5;
            var distance = Math.Max(Math.Abs(u - .5), Math.Abs(v - .5)) - .5;
            if (distance < -.03) continue;
            var fade = Math.Clamp(distance * 2 / (SurroundScale - 1), 0, 1);
            var opacity = 1 - fade * fade * (3 - 2 * fade);
            int sx = Math.Clamp((int)(u * width), 0, width - 1);
            int sy = Math.Clamp((int)(v * height), 0, height - 1);
            for (int c = 0; c < 4; c++)
                halo[(y * w + x) * 4 + c] = (byte)Math.Round(pixels[(sy * width + sx) * 4 + c] * opacity);
        }
        return new(w, h, halo);
    }

    private const double SurroundScale = 1.08;
}
