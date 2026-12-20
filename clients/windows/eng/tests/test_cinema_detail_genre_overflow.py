"""Scope and accessibility contracts for hidden Cinema detail overflow facts."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
DETAIL = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8-sig")
INTRO = DETAIL.split("private StackPanel BuildDetailIntro(", 1)[1].split("private Button DetailAction(", 1)[0]
GENRES = DETAIL.split("private void AddGenreReader(", 1)[1].split("private Task ShowSynopsisAsync(", 1)[0]
READER = DETAIL.split("private async Task ReadDetailTextAsync(", 1)[1].split("private async Task BuildSeasonSectionAsync(", 1)[0]


class CinemaDetailGenreOverflow(unittest.TestCase):
    def test_year_runtime_and_episode_count_precede_ordinary_category_copy(self):
        facts = INTRO.split("var metadata = string.Join", 1)[1].split("targetCaption =", 1)[0]
        positions = [facts.index(key) for key in ("card.Year", "card.EpisodeCount", "card.Duration", "card.GenreLabel")]
        self.assertEqual(positions, sorted(positions))
        self.assertIn("card.Duration is { TotalMinutes: >= 1 }", facts)
        self.assertIn(".Where(value => !string.IsNullOrWhiteSpace(value))", facts)
        self.assertIn("MaxLines = 2", facts)
        self.assertIn("rating.Foreground = HeroRatingBrush", facts)
        self.assertLess(facts.index("facts.Inlines.Add(rating)"), facts.index("Text = metadata"))

    def test_button_starts_collapsed_is_sibling_and_requires_real_categories(self):
        self.assertIn("text.Children.Add(facts);", INTRO)
        self.assertIn("if (card.GenreLabel is { Length: > 0 } genres)", INTRO)
        self.assertIn("AddGenreReader(text, facts, genres, english, token);", INTRO)
        self.assertIn("Visibility = Visibility.Collapsed", GENRES)
        self.assertIn("column.Children.Add(button);", GENRES)
        self.assertIn("facts.IsTextTrimmedChanged", GENRES)
        self.assertIn("button.LostFocus", GENRES)
        self.assertIn("if (button.Visibility != visibility)", GENRES)
        self.assertNotIn("Grid.SetColumn", GENRES)
        self.assertNotIn(".MaxLines =", GENRES)

    def test_button_and_scroll_are_real_keyboard_controls_and_reader_is_untruncated(self):
        self.assertIn('AutomationProperties.SetAutomationId(button, "CinemaReadGenres")', GENRES)
        self.assertIn('"查看完整影片分类"', GENRES)
        self.assertIn('"完整影片分类", "CinemaGenres"', GENRES)
        self.assertIn('Label(body, 15, lines: 0)', READER)
        self.assertIn('text.TextTrimming = TextTrimming.None;', READER)
        self.assertIn("Content = content, IsTabStop = true", READER)
        self.assertIn("VerticalScrollBarVisibility = ScrollBarVisibility.Auto", READER)
        self.assertIn('AutomationProperties.SetName(scroll, readerName)', READER)
        self.assertIn("DialogOrdering.FocusCloseButton(dialog)", READER)
        self.assertIn("Root.SizeChanged -= Resize", READER)

    def test_no_stale_return_focus_or_altered_synopsis_semantics(self):
        self.assertIn('facts.IsTextTrimmed || reading || button.FocusState != FocusState.Unfocused', GENRES)
        self.assertGreaterEqual(GENRES.count('token.IsCancellationRequested'), 3)
        self.assertIn("button.IsLoaded && button.IsEnabled", GENRES)
        self.assertIn("if (completed) button.Focus(restore);", GENRES)
        self.assertIn("ReferenceEquals(button.XamlRoot, root)", GENRES)
        self.assertIn("ReferenceEquals(Root.XamlRoot, root)", GENRES)
        self.assertIn("ReadDetailTextAsync(english ? \"Synopsis\" : \"剧情简介\", title, overview,", DETAIL)
        self.assertIn('"Synopsis text" : "简介正文", "CinemaSynopsis", english, token)', DETAIL)


if __name__ == "__main__":
    unittest.main()
