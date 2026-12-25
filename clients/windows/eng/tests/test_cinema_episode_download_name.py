"""Source contracts for the single-episode download button's target identity."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"


def section(text, start, stop):
    start_index = text.index(start)
    return text[start_index:text.index(stop, start_index + len(start))]


class CinemaEpisodeDownloadName(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.detail = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        cls.presentation = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")
        cls.season = section(cls.detail, "async Task ReadSeasonAsync(", "graphic.Checked +=")

    def test_invoke_stays_on_same_authorized_scoped_target_and_visible_label_stays_short(self):
        self.assertIn("if (!CanPublish()) return;", self.season)
        self.assertIn("var target = unresolved ? null : match ?? pageItems.FirstOrDefault(x => x.CanPlay);", self.season)
        self.assertIn("if (target != null)", self.season)
        self.assertIn("if (CanDownload)", self.season)
        expected = (
            'string downloadLabel = english ? "Download episode" : "下载本集";',
            'var heading = EpisodeDownloadActionName($"{card.Title} · {season.Label}", target, english);',
            "playback.Children.Add(DetailAction(downloadLabel,",
            '() => _ = ChooseDownloadAsync(target, null, selectedToken, episodeHeading: heading), "download-simple",',
            'fullName: downloadLabel + " · " + heading));',
        )
        for line in expected:
            self.assertIn(line, self.season, msg=f"Missing source contract: {line}")
        positions = [self.season.index(line) for line in expected]
        self.assertEqual(positions, sorted(positions))
        self.assertEqual(self.season.count("EpisodeDownloadActionName("), 1)
        self.assertIn("_scope == card.Ref.Scope && _page.Card?.Ref == selection.Ref && current.Id == season.Id", self.season)

    def test_full_name_is_only_uia_name_and_tooltip_not_content(self):
        button = section(self.detail, "private Button DetailAction(", "private void StyleDetailAction(")
        self.assertIn("var button = Command(text, action, icon, playbackPrimary);", button)
        self.assertIn("if (fullName is not null) Hint(button, fullName);", button)
        hint = section(self.presentation, "private static void Hint(", "private Button Tile(")
        self.assertIn("AutomationProperties.SetName(element, name);", hint)
        self.assertIn("ToolTipService.SetToolTip(element, name);", hint)
        self.assertNotIn("Content =", hint)

    def test_named_numbered_episode_retains_ordinal_and_title_without_duplicate_fallback(self):
        self.assertIn("private static string EpisodeDownloadActionName(", self.detail)
        lines = section(self.detail, "private static string EpisodeDownloadActionName(", "private Grid BuildTextEpisode(")
        self.assertIn('episode.UsesEpisodeOrdinalTitle ? "" : episode.Title.Trim()', lines)
        self.assertIn("episode.EpisodeNumber is > 0 ? EpisodeDisplayOrdinal(episode, english) : null", lines)
        self.assertIn('if (ordinal is null) return title.Length == 0 ? label : $"{label} · {title}";', lines)
        self.assertIn("string.Equals(title, ordinal, StringComparison.OrdinalIgnoreCase)", lines)
        self.assertIn('return $"{label} · {ordinal}";', lines)
        self.assertIn('return $"{label} · {ordinal} · {title}";', lines)

    def test_season_primary_and_untargeted_actions_are_unchanged(self):
        self.assertIn('downloads.Content = DetailAction(english ? "Download episodes" : "下载剧集",', self.season)
        self.assertIn('() => _ = ChooseDownloadAsync(card, season, selectedToken, pageItems), "download-simple",', self.season)
        self.assertIn('var primary = DetailAction(primaryLabel,', self.season)
        self.assertIn('"play", playbackPrimary: true, fullName: primaryName', self.season)
        self.assertIn('playback.Children.Add(DetailAction(english ? "Choose source" : "选择片源",', self.season)


if __name__ == "__main__":
    unittest.main()
