using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using Windows.UI;
using Windows.UI.ViewManagement;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private const double DetailShelfStart = .8;
    private Storyboard? _detailPaletteTransition;

    // The image stays framed by the window. Keep the opaque end of the gradient
    // with the reading surface even as it scrolls across the brightest part.
    private void UpdateDetailShelf()
    {
        if (DetailShelfShade.Fill is not LinearGradientBrush shelf) return;
        double shift = Math.Clamp(SceneOffset / Math.Max(1, Scene.Height), 0, 1);
        shelf.StartPoint = new Windows.Foundation.Point(0, -shift);
        shelf.EndPoint = new Windows.Foundation.Point(0, 1 - shift);
    }

    private void ApplyDetailPalette(ImageAmbientSample? sample)
    {
        _detailPaletteTransition?.Stop();
        _detailPaletteTransition = null;

        bool contrast = _access.HighContrast;
        bool detail = _detailScene && !contrast;
        var tone = detail && sample != null ? DetailHeroTone(sample) : null;
        var hero = tone ?? Color.FromArgb(255, 0x2A, 0x34, 0x41);
        var reading = detail ? DetailCanvas(hero, .36) : Color.FromArgb(255, 11, 16, 23);
        var canvas = tone.HasValue ? DetailCanvas(hero, .64) : reading;
        var background = contrast ? _ui.UIElementColor(UIElementType.Window) : canvas;
        var transition = detail && sample != null && MotionEnabled ? new Storyboard() : null;

        var brush = new SolidColorBrush(background);
        if (Root.Background is SolidColorBrush previous) Fade(brush, previous.Color, background);
        Root.Background = SceneFade.Fill = brush;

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
                var rgb = !shelf ? reading : stop.Offset is >= .6 and <= .7 ? hero : canvas;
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

    private struct DetailHue
    {
        public double Coverage, Weight, Red, Green, Blue;

        public void Include(double share, double weight, int r, int g, int b)
        {
            Coverage += share;
            Weight += share * weight;
            Red += share * weight * r;
            Green += share * weight * g;
            Blue += share * weight * b;
        }
    }

    // Keep PhoneMediaDesign's alpha/value gates and saturation weighting. Use the
    // whole existing 48x32 sample, so a cool environment and a warm foreground
    // do not average to an almost gray (or arbitrarily red) canvas.
    private static Color? DetailHeroTone(ImageAmbientSample sample)
    {
        Span<DetailHue> hues = stackalloc DetailHue[12];
        hues.Clear();
        int count = 0, brightness = 0;
        var pixels = sample.Pixels;
        for (int i = 0; i < pixels.Length; i += 4)
        {
            if (pixels[i + 3] < 180) continue;
            int r = pixels[i + 2], g = pixels[i + 1], b = pixels[i];
            int peak = Math.Max(r, Math.Max(g, b));
            count++;
            brightness += peak;
            if (peak / 255f is < .10f or > .92f) continue;
            int range = peak - Math.Min(r, Math.Min(g, b));
            double saturation = range / (double)peak;
            if (range < 8 || saturation < .095) continue;

            // Split each vote between adjacent 30-degree sectors across the red seam.
            double hue = peak == r ? (g - b) / (double)range :
                peak == g ? 2 + (b - r) / (double)range : 4 + (r - g) / (double)range;
            hue = (hue + 6) % 6 * 2;
            int sector = (int)hue;
            double fraction = hue - sector;
            // Moderate orange/red often covers faces. Let competing scenery speak
            // while keeping a genuinely warm or saturated palette warm.
            double distance = Math.Min(Math.Abs(hue - .6), Math.Abs(hue - 12.6));
            double warm = Math.Clamp(2 - distance / .8, 0, 1) * Math.Clamp((.8 - saturation) / .25, 0, 1);
            double weight = (.4 + 1.6 * Math.Min(.44, saturation)) * (1 - .75 * warm);
            hues[sector].Include(1 - fraction, weight, r, g, b);
            hues[(sector + 1) % hues.Length].Include(fraction, weight, r, g, b);
        }
        if (count == 0) return null;

        // Small subtitles or a lone logo should not color a monochrome film.
        int area = sample.Width * sample.Height;
        var best = new DetailHue();
        foreach (var hue in hues)
            if (hue.Coverage > area * .025 && hue.Weight > best.Weight) best = hue;

        double value = Math.Clamp(brightness / (double)count, .22 * 255, .34 * 255);
        double max = Math.Max(best.Red, Math.Max(best.Green, best.Blue));
        double min = Math.Min(best.Red, Math.Min(best.Green, best.Blue));
        if (max <= min)
        {
            byte gray = (byte)Math.Round(value);
            return Color.FromArgb(255, gray, gray, gray);
        }
        double confidence = Math.Clamp((best.Coverage / area - .025) / .055, 0, 1);
        double chroma = Math.Clamp((max - min) / max, .36, .5) * confidence;
        byte Channel(double channel) => (byte)Math.Round(value * (1 - chroma * (max - channel) / (max - min)));
        return Color.FromArgb(255, Channel(best.Red), Channel(best.Green), Channel(best.Blue));
    }

    // Oklab interpolation. The linear transforms into and out of Lab cancel
    // when interpolating the cube roots of LMS directly.
    private static Color DetailCanvas(Color tone, double amount)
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
        bool gray = tone.R == tone.G && tone.G == tone.B;
        double baseG = Linear(0x10);
        double baseR = gray ? baseG : Linear(0x0E);
        double baseB = gray ? baseG : Linear(0x15);
        double Mix(double x, double y, double z)
        {
            double start = Math.Cbrt(x * baseR + y * baseG + z * baseB);
            double end = Math.Cbrt(x * r + y * g + z * b);
            double mixed = start + amount * (end - start);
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
