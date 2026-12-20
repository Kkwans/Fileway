using Microsoft.UI.Windowing;
using Windows.Graphics;

namespace Fileway.App.Views;

internal static class DocumentWindowLayout
{
    internal static void Center(AppWindow window, double scale, int width = 1080, int height = 800)
    {
        var work = DisplayArea.GetFromWindowId(window.Id, DisplayAreaFallback.Primary).WorkArea;
        int margin = (int)Math.Round(24 * scale);
        int w = Math.Min((int)Math.Round(width * scale), Math.Max(1, work.Width - 2 * margin));
        int h = Math.Min((int)Math.Round(height * scale), Math.Max(1, work.Height - 2 * margin));
        window.MoveAndResize(new RectInt32(work.X + (work.Width - w) / 2, work.Y + (work.Height - h) / 2, w, h));
    }
}
