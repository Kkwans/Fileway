using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using Windows.UI;
using Windows.UI.ViewManagement;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private Storyboard? _detailPaletteTransition;

    private void ApplyDetailPalette(ImageAmbientSample? sample)
    {
        _detailPaletteTransition?.Stop();
        _detailPaletteTransition = null;

        bool contrast = _access.HighContrast;
        bool detail = _detailScene && !contrast;
        var tone = detail ? DetailHeroTone(sample) : Color.FromArgb(255, 11, 16, 23);
        var canvas = detail ? DetailCanvas(tone) : tone;
        var background = contrast ? _ui.UIElementColor(UIElementType.Window) : canvas;
        var transition = detail && sample != null && MotionEnabled ? new Storyboard() : null;

        var brush = new SolidColorBrush(background);
        if (Root.Background is SolidColorBrush previous) Fade(brush, previous.Color, background);
        Root.Background = brush;

        // Preserve the desktop framing and the bright-art protection. As on the
        // phone, the lower edge picks up the hero tone before meeting the canvas.
        Tint(DetailReadingShade.Fill);
        Tint(DetailBrightReadingShade.Fill);
        Tint(DetailChromeShade.Fill);
        Tint(DetailShelfShade.Fill, shelf: true);
        if (transition != null && transition.Children.Count > 0)
        {
            _detailPaletteTransition = transition;
            transition.Begin();
        }

        void Tint(Brush fill, bool shelf = false)
        {
            if (fill is not LinearGradientBrush gradient) return;
            foreach (var stop in gradient.GradientStops)
            {
                var from = stop.Color;
                var rgb = shelf && stop.Offset is >= .6 and <= .8 ? tone : canvas;
                var to = Color.FromArgb(from.A, rgb.R, rgb.G, rgb.B);
                stop.Color = to;
                Fade(stop, from, to);
            }
        }

        void Fade(DependencyObject target, Color from, Color to)
        {
            if (transition == null || from.Equals(to)) return;
            var animation = new ColorAnimation
            {
                From = from, To = to, Duration = TimeSpan.FromMilliseconds(380),
                EnableDependentAnimation = true, FillBehavior = FillBehavior.Stop,
            };
            Storyboard.SetTarget(animation, target);
            Storyboard.SetTargetProperty(animation, "Color");
            transition.Children.Add(animation);
        }
    }

    // PhoneMediaDesign.extractDominantHeroTone on the existing straight BGRA sample.
    private static Color DetailHeroTone(ImageAmbientSample? sample)
    {
        var fallback = Color.FromArgb(255, 0x2A, 0x34, 0x41);
        if (sample == null) return fallback;
        int stepX = Math.Max(1, sample.Width / 16), stepY = Math.Max(1, sample.Height / 16);
        double red = 0, green = 0, blue = 0, total = 0;
        var pixels = sample.Pixels;
        for (int y = stepY / 2; y < sample.Height; y += stepY)
        for (int x = stepX / 2; x < sample.Width; x += stepX)
        {
            int i = (y * sample.Width + x) * 4;
            if (pixels[i + 3] < 180) continue;
            int r = pixels[i + 2], g = pixels[i + 1], b = pixels[i];
            int peak = Math.Max(r, Math.Max(g, b));
            if (peak / 255f is < .10f or > .92f) continue;
            float saturation = (peak - Math.Min(r, Math.Min(g, b))) / (float)peak;
            double weight = .4 + saturation * 1.6;
            red += r * weight;
            green += g * weight;
            blue += b * weight;
            total += weight;
        }
        if (total <= 0) return fallback;

        int avgR = (int)(red / total), avgG = (int)(green / total), avgB = (int)(blue / total);
        int max = Math.Max(avgR, Math.Max(avgG, avgB)), min = Math.Min(avgR, Math.Min(avgG, avgB));
        int range = max - min;
        float s = Math.Clamp(range / (float)max, .16f, .44f);
        float v = Math.Clamp(max / 255f, .22f, .34f);
        // Normalized RGB channel positions preserve HSV hue. Android assigns
        // hue zero to a gray pixel before applying the saturation floor.
        byte Channel(int channel, bool redAxis = false)
        {
            float position = range > 0 ? (channel - min) / (float)range : redAxis ? 1 : 0;
            return (byte)(255 * v * (1 - s * (1 - position)) + .5f);
        }
        return Color.FromArgb(255, Channel(avgR, true), Channel(avgG), Channel(avgB));
    }

    // PhoneMediaDetail uses Compose's Oklab lerp(#0E1015, tone, .36).
    // The linear transforms into and out of Lab cancel when interpolating
    // the cube roots of LMS directly.
    private static Color DetailCanvas(Color tone)
    {
        static double Linear(byte channel)
        {
            double c = channel / 255d;
            return c <= .04045 ? c / 12.92 : Math.Pow((c + .055) / 1.055, 2.4);
        }
        static byte Srgb(double c)
        {
            double value = c <= .0031308 ? 12.92 * c : 1.055 * Math.Pow(c, 1 / 2.4) - .055;
            return (byte)Math.Clamp(value * 255 + .5, 0, 255);
        }
        double r = Linear(tone.R), g = Linear(tone.G), b = Linear(tone.B);
        double baseR = Linear(0x0E), baseG = Linear(0x10), baseB = Linear(0x15);
        double Mix(double x, double y, double z)
        {
            double start = Math.Cbrt(x * baseR + y * baseG + z * baseB);
            double end = Math.Cbrt(x * r + y * g + z * b);
            double mixed = start + .36 * (end - start);
            return mixed * mixed * mixed;
        }
        double l = Mix(.4122214708, .5363325363, .0514459929);
        double m = Mix(.2119034982, .6806995451, .1073969566);
        double s = Mix(.0883024619, .2817188376, .6299787005);
        return Color.FromArgb(255,
            Srgb(4.0767416621 * l - 3.3077115913 * m + .2309699292 * s),
            Srgb(-1.2684380046 * l + 2.6097574011 * m - .3413193965 * s),
            Srgb(-.0041960863 * l - .7034186147 * m + 1.7076147010 * s));
    }
}
