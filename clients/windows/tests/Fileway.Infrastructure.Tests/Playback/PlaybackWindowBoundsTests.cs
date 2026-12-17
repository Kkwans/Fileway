using Fileway.App.MediaSurfaces;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class PlaybackWindowBoundsTests
{
    private static readonly PlaybackWindowBounds Frame = new(-1100, -100, -100, 500);

    [Theory]
    [InlineData(-1100, 100, 10, -1090, -100, -100, 500)]
    [InlineData(-108, 100, 11, -1100, -100, -90, 500)]
    [InlineData(-600, -100, 12, -1100, -80, -100, 500)]
    [InlineData(-1093, -93, 13, -1090, -80, -100, 500)]
    [InlineData(-108, -100, 14, -1100, -80, -90, 500)]
    [InlineData(-600, 492, 15, -1100, -100, -100, 520)]
    [InlineData(-1100, 492, 16, -1090, -100, -100, 520)]
    [InlineData(-108, 492, 17, -1100, -100, -90, 520)]
    [InlineData(-1092, -92, 1, -1100, -100, -100, 500)]
    [InlineData(-109, 491, 1, -1100, -100, -100, 500)]
    public void HitTestMatchesResizeOnAllEdgesAndNegativeMonitor(int x, int y, int hit,
        int left, int top, int right, int bottom)
    {
        Assert.Equal(hit, Frame.HitTestResize(x, y, 8));
        Assert.Equal(new PlaybackWindowBounds(left, top, right, bottom), Frame.Resize(hit, 10, 20, 96));
    }

    [Theory]
    [InlineData(0, 480, 270, 384, 216)]
    [InlineData(96, 480, 270, 384, 216)]
    [InlineData(120, 600, 338, 480, 270)]
    [InlineData(144, 720, 405, 576, 324)]
    [InlineData(192, 960, 540, 768, 432)]
    public void MovingCornerClampsAtTheOwnerMinimumWithoutShiftingTheOppositeCorner(
        int dpi, int width, int height, int miniWidth, int miniHeight)
    {
        Assert.Equal((width, height), PlaybackWindowBounds.Minimum((uint)dpi, false));
        Assert.Equal((miniWidth, miniHeight), PlaybackWindowBounds.Minimum((uint)dpi, true));
        var topLeft = Frame.Resize(13, 2000, 2000, (uint)dpi);
        Assert.Equal(new PlaybackWindowBounds(Frame.Right - width, Frame.Bottom - height, Frame.Right, Frame.Bottom), topLeft);
        Assert.Equal(topLeft, Frame.Resize(13, 3000, 3000, (uint)dpi));
        var bottomRight = Frame.Resize(17, -2000, -2000, (uint)dpi);
        Assert.Equal(new PlaybackWindowBounds(Frame.Left, Frame.Top, Frame.Left + width, Frame.Top + height), bottomRight);
        Assert.Equal(bottomRight, Frame.Resize(17, -3000, -3000, (uint)dpi));
    }

    [Fact]
    public void RepeatedPerpendicularMotionDoesNotChangeRequestedBounds()
    {
        Assert.Equal(Frame, Frame.Resize(10, 0, 40, 96));
        Assert.Equal(Frame, Frame.Resize(15, 40, 0, 96));
        Assert.Equal(Frame.Resize(11, 20, 1, 96), Frame.Resize(11, 20, 400, 96));
    }
}
