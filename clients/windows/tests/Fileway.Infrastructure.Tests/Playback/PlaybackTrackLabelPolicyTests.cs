using Fileway.App.Controls.Playback;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class PlaybackTrackLabelPolicyTests
{
    [Theory]
    [InlineData("English", "eng", "英语")]
    [InlineData(" JAPANESE ", "jpn", "日语")]
    [InlineData("FR", "fr", "法语")]
    [InlineData("Chinese", "zho", "中文")]
    [InlineData("Chinese", "chi", "中文")]
    [InlineData("zh", "zh", "中文")]
    [InlineData("Cantonese", "yue", "粤语")]
    [InlineData("Portuguese", "por", "葡萄牙语")]
    [InlineData("英语", "en", "英语")]
    public void ChineseMenuLocalizesOnlyAnExactRedundantLanguageTitle(string title, string language, string expected)
    {
        var track = Track(title, language) with { Codec = "ass", External = true };

        Assert.Equal((expected, "ass · 外挂"), PlaybackTrackLabelPolicy.Describe(track, english: false));
    }

    [Theory]
    [InlineData("English SDH", "eng", "英语")]
    [InlineData("English (commentary)", "eng", "英语")]
    [InlineData("Director Commentary", "eng", "英语")]
    [InlineData("English", "jpn", "日语")]
    [InlineData("en", "eng", "英语")]
    [InlineData("zh", "zho", "中文")]
    [InlineData("English (US)", "en-US", "")]
    [InlineData("Simplified Chinese", "zh-Hans", "")]
    [InlineData("Traditional Chinese (Taiwan)", "zh-Hant-TW", "")]
    [InlineData("普通话（简体旁白）", "zh-Hans", "简体中文")]
    [InlineData("English", "en-GB-x-fan", "en-GB-x-fan")]
    [InlineData("Mystery", "x-fan", "x-fan")]
    [InlineData("x-fan", "x-fan", "")]
    [InlineData("Language unspecified", "und", "")]
    [InlineData("und", "und", "")]
    [InlineData("English", null, "")]
    [InlineData("English", "", "")]
    public void AsideFromExactKnownLanguageDuplicatesKeepProviderTitles(string title, string? language, string detail)
    {
        Assert.Equal((title, detail), PlaybackTrackLabelPolicy.Describe(Track(title, language), english: false));
    }

    [Theory]
    [InlineData("English", "eng", "English", "")]
    [InlineData("eng", "eng", "eng", "")]
    [InlineData("English SDH", "eng", "English SDH", "English")]
    [InlineData("日语", "jpn", "日语", "")]
    [InlineData("Traditional Chinese (Taiwan)", "zh-Hant-TW", "Traditional Chinese (Taiwan)", "")]
    [InlineData(null, "eng", "English", "")]
    [InlineData(null, null, "Track 71", "")]
    public void EnglishModePreservesExistingTitleAndNameFallback(string? title, string? language, string expected, string detail)
    {
        Assert.Equal((expected, detail), PlaybackTrackLabelPolicy.Describe(Track(title, language), english: true));
    }

    [Theory]
    [InlineData(null, "jpn", "日语")]
    [InlineData("  ", "en-US", "英语（美国）")]
    [InlineData(null, "zh-Hant-TW", "繁体中文（台湾）")]
    [InlineData("", "und", "语言未标注")]
    [InlineData(null, "x-fan", "x-fan")]
    [InlineData(null, null, "轨道 71")]
    public void ChineseMenuPreservesExistingEmptyTitleFallback(string? title, string? language, string expected)
    {
        Assert.Equal((expected, ""), PlaybackTrackLabelPolicy.Describe(Track(title, language), english: false));
    }

    [Theory]
    [InlineData("eng", "ass", "English", "eng")]
    [InlineData("英语", "ass", "English", "英语")]
    [InlineData("English", "ass", "英语", "英语")]
    [InlineData("eng", "srt", "英语", "英语")]
    public void MenuPreservesOnlyNewlyAmbiguousLabels(string otherTitle, string otherCodec,
        string firstExpected, string secondExpected)
    {
        var tracks = new[]
        {
            Track("English", "eng") with { Id = 71, Codec = "ass" },
            Track(otherTitle, "eng") with { Id = 72, Codec = otherCodec, Selected = false },
            Track("Japanese", "jpn") with { Id = 73, Codec = "ass", Selected = false },
        };

        var labels = PlaybackTrackLabelPolicy.DescribeMenu(tracks, english: false);

        Assert.Equal((firstExpected, "ass"), labels[0]);
        Assert.Equal((secondExpected, otherCodec), labels[1]);
        Assert.Equal(("日语", "ass"), labels[2]);
    }

    [Theory]
    [InlineData("英语，ass")]
    [InlineData("英语 · ass")]
    public void MenuAlsoAvoidsCollisionsOnlyVisibleAfterFormatting(string authoredTitle)
    {
        var tracks = new[]
        {
            Track("English", "eng") with { Codec = "ass" },
            Track(authoredTitle, null) with { Id = 72, Selected = false },
        };

        var labels = PlaybackTrackLabelPolicy.DescribeMenu(tracks, english: false);

        Assert.Equal(("English", "ass"), labels[0]);
        Assert.Equal((authoredTitle, ""), labels[1]);
        Assert.Equal("English，ass", PlaybackTrackLabelPolicy.AutomationName(labels[0].Title, labels[0].Detail, english: false));
        Assert.Equal("English · ass", PlaybackTrackLabelPolicy.ToolTip(labels[0].Title, labels[0].Detail));
    }

    [Theory]
    [InlineData(true, "English", "eng")]
    [InlineData(false, "英语", "英语")]
    public void DifferentPickerKindsDoNotShareAnAmbiguityGroup(bool english, string audioExpected, string subtitleExpected)
    {
        var tracks = new[]
        {
            Track("English", "eng") with { Kind = MediaTrackKind.Audio },
            Track("eng", "eng") with { Id = 72, Selected = false },
        };

        var labels = PlaybackTrackLabelPolicy.DescribeMenu(tracks.Where(track => track.Kind == MediaTrackKind.Audio).ToArray(), english);
        Assert.Equal((audioExpected, ""), labels[0]);
        labels = PlaybackTrackLabelPolicy.DescribeMenu(tracks.Where(track => track.Kind == MediaTrackKind.Subtitle).ToArray(), english);
        Assert.Equal((subtitleExpected, ""), labels[0]);
    }
    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void MenuFallbackDoesNotIntroduceNewCollisionsBetweenFormattingGroups(bool reverse)
    {
        var tracks = new[]
        {
            Track("English", "eng") with { Id = 71, Codec = "ass" },
            Track("英语，ass", null) with { Id = 72 },
            Track("英语 · ass", null) with { Id = 73 },
            Track("Japanese", "jpn") with { Id = 74, Codec = "ass" },
            Track("jpn", "jpn") with { Id = 75, Codec = "ass" },
            Track("French", "fre") with { Id = 76, Codec = "ass" },
        };
        (string Title, string Detail)[] expected =
            [("English", "ass"), ("英语，ass", ""), ("英语 · ass", ""), ("Japanese", "ass"), ("jpn", "ass"), ("法语", "ass")];
        if (reverse)
        {
            Array.Reverse(tracks);
            Array.Reverse(expected);
        }
        var labels = PlaybackTrackLabelPolicy.DescribeMenu(tracks, english: false);

        for (int i = 0; i < labels.Length; i++) Assert.Equal(expected[i], labels[i]);
        Assert.Equal(labels.Length, labels.Select(label => PlaybackTrackLabelPolicy.ToolTip(label.Title, label.Detail)).Distinct().Count());
        Assert.Equal(labels.Length, labels.Select(label => PlaybackTrackLabelPolicy.AutomationName(label.Title, label.Detail, english: false)).Distinct().Count());
    }
    private static MediaTrack Track(string? title, string? language) =>
        new(71, MediaTrackKind.Subtitle, title, language, Codec: null, Selected: true, External: false);
}
