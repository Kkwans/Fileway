namespace Fileway.App.MediaSurfaces;

/// <summary>Physical owner bounds for the HUD's manual mouse resize, using Win32 HT* edge values.</summary>
internal readonly record struct PlaybackWindowBounds(int Left, int Top, int Right, int Bottom)
{
    internal const int MiniWidthDip = 384;
    internal const int MiniHeightDip = 216;

    // Manual SetWindowPos does not run a system sizing loop. Give it the same
    // minimum as WM_GETMINMAXINFO, including when crossing a monitor boundary.
    internal static (int Width, int Height) Minimum(uint dpi, bool mini)
    {
        var scale = dpi == 0 ? 1 : dpi / 96d;
        return ((int)Math.Round((mini ? MiniWidthDip : 480) * scale),
            (int)Math.Round((mini ? MiniHeightDip : 270) * scale));
    }

    internal int HitTestResize(int x, int y, int edge)
    {
        var left = x < Left + edge;
        var right = x >= Right - edge;
        if (y < Top + edge) return left ? 13 : right ? 14 : 12;
        if (y >= Bottom - edge) return left ? 16 : right ? 17 : 15;
        return left ? 10 : right ? 11 : 1; // HTCLIENT
    }

    internal PlaybackWindowBounds Resize(int hit, int dx, int dy, uint dpi)
    {
        var (width, height) = Minimum(dpi, mini: false);
        // Clamp the moving edge, never the origin on the opposite side.
        return new(
            hit is 10 or 13 or 16 ? Math.Min(Left + dx, Right - width) : Left,
            hit is 12 or 13 or 14 ? Math.Min(Top + dy, Bottom - height) : Top,
            hit is 11 or 14 or 17 ? Math.Max(Right + dx, Left + width) : Right,
            hit is 15 or 16 or 17 ? Math.Max(Bottom + dy, Top + height) : Bottom);
    }
}
