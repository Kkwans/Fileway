"""Source contract: this does not test native WinUI tooltip or UIA delivery."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"


class ContinueCardSupplementaryTextContract(unittest.TestCase):
    def setUp(self):
        self.presentation = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")
        start = self.presentation.index("    private FrameworkElement Tile(")
        end = self.presentation.index("    private static void BindHomeRailShortcut(", start)
        self.tile = self.presentation[start:end]
        start = self.tile.index("        if ((homeRail || continueGallery) && continuing")
        end = self.tile.index("        if (queue != null) button.IsEnabled", start)
        self.supplement = self.tile[start:end]

    def test_only_valid_cast_resume_with_nonempty_supplement_gets_tooltip(self):
        self.assertIn("bool continuing = (landscape || continueGallery) && queue is null && card.ContinueVersion != null;", self.tile)
        self.assertIn('if ((homeRail || continueGallery) && continuing && !string.IsNullOrWhiteSpace(supplementary)', self.supplement)
        self.assertIn('&& (remaining is null || card.Position is { Ticks: > 0 }))', self.supplement)
        self.assertEqual(self.tile.count("SetHelpText("), 1)
        self.assertEqual(self.tile.count("ToolTipService.SetToolTip("), 1)

    def test_remaining_or_fallback_never_repeats_series_and_episode_title(self):
        remaining = self.tile.index("TimeSpan? remaining =")
        reuse = self.tile.index("string supplementary = info;")
        prefix = self.tile.index('info = $"第 {episode} 集"')
        end = self.tile.index('var secondary = Label(info, 13);')
        metadata = self.tile[remaining:reuse]
        self.assertIn('card.Position is { } position && card.Duration is { } duration && duration > position', metadata)
        self.assertIn('? duration - position : null;', metadata)
        self.assertIn('Math.Ceiling(left.TotalMinutes)', metadata)
        self.assertIn('Description(card with { Rating = null, EpisodeNumber = null, SeasonNumber = null })', metadata)
        self.assertLess(reuse, prefix)
        self.assertLess(prefix, end)
        self.assertNotIn('card.Title', metadata)
        self.assertNotIn('SeriesTitle', metadata)
        self.assertIn('AutomationProperties.SetHelpText(button, supplementary);', self.supplement)
        self.assertIn(r'ToolTipService.SetToolTip(button, detailsName + "\n" + supplementary);', self.supplement)

    def test_unknown_duration_fallback_requires_same_exact_checkpoint(self):
        self.assertIn("ContinueTileWatchTime(card, continuing, Localization.IsEnglish) ??", self.tile)
        facts = self.presentation.split("private static string? ContinueTileWatchTime", 1)[1].split(
            "private static string EpisodeResumeText", 1)[0]
        for guard in ("continuing && card.Duration is null && card.Progress is null",
                      "card.Position is { TotalSeconds: >= 1 } watched",
                      "card.ContinueVersion is { Duration: null, Position: { } verified } version",
                      "version.Item == card.Ref && watched == verified"):
            self.assertIn(guard, facts)
        self.assertIn('已看 {(int)watched.TotalMinutes}:{watched.Seconds:00}', facts)
        self.assertIn('Watched {(int)watched.TotalMinutes}:{watched.Seconds:00}', facts)
        self.assertNotIn("ProgressBar", facts)
        self.assertNotIn("%", facts)

    def test_original_name_and_visual_layout_remain_authoritative(self):
        self.assertIn('var accessibleTitle = continuing ? card.Title : title;', self.tile)
        self.assertIn('var detailsName = (queue == null ? "查看详情 · " : card.CanPlay ? "播放 · " : "暂无可用片源 · ") + accessibleTitle;', self.tile)
        self.assertIn('Hint(button, detailsName);', self.tile)
        self.assertNotIn('AutomationProperties.SetName(', self.supplement)
        self.assertIn('Label(title, 15, true, lines: isEpisode ? 2 : 1)', self.tile)
        self.assertIn('var secondary = Label(info, 13);', self.tile)
        self.assertIn('else button.Click += (_, _) => Go(new(Card: card));', self.tile)
        self.assertIn('Hint(play, (card.ContinueVersion == null ? "播放 · " : "继续播放 · ") + accessibleTitle);', self.tile)


if __name__ == "__main__":
    unittest.main()
