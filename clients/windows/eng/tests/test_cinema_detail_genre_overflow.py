"""Scope and accessibility contracts for hidden Cinema detail overflow facts."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
DETAIL = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8-sig")
SYNOPSIS = (VIEWS / "CinemaWindow.DetailSynopsis.cs").read_text(encoding="utf-8-sig")
INTRO = DETAIL.split("private StackPanel BuildDetailIntro(", 1)[1].split("private Button DetailAction(", 1)[0]
GENRES = DETAIL.split("private void AddGenreReader(", 1)[1].split("private async Task ReadDetailTextAsync(", 1)[0]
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

    def test_no_stale_return_focus_after_genre_dialog(self):
        self.assertIn('facts.IsTextTrimmed || reading || button.FocusState != FocusState.Unfocused', GENRES)
        self.assertGreaterEqual(GENRES.count('token.IsCancellationRequested'), 3)
        self.assertIn("button.IsLoaded && button.IsEnabled", GENRES)
        self.assertIn("if (completed) button.Focus(restore);", GENRES)
        self.assertIn("ReferenceEquals(button.XamlRoot, root)", GENRES)
        self.assertIn("ReferenceEquals(Root.XamlRoot, root)", GENRES)

    def test_full_width_synopsis_follows_the_artwork_and_precedes_credits(self):
        flow = DETAIL.split("private async Task DetailAsync(", 1)[1].split("private FrameworkElement ComposeDetailIntro(", 1)[0]
        before, synopsis = INTRO.split("private StackPanel BuildDetailSynopsis(", 1)
        self.assertNotIn("card.Overview", before)
        self.assertIn("!string.IsNullOrWhiteSpace(card.Overview)", flow)
        self.assertLess(flow.index("await BuildSeasonSectionAsync"), flow.index("Sections.Children.Add(BuildDetailSynopsis"))
        self.assertLess(flow.index("Sections.Children.Add(BuildDetailSynopsis"), flow.index("BuildDetailCredits("))
        self.assertIn("intro.MinHeight = hasBackdrop && !_access.HighContrast", before)
        self.assertIn("Scene.Height * DetailShelfStart", before)
        self.assertIn("section.Children.Add(heading);", synopsis)
        self.assertIn("section.Children.Add(synopsis);", synopsis)
        for restriction in ("MaxWidth", "HorizontalAlignment.Left", "new Button", "new Grid"):
            self.assertNotIn(restriction, synopsis)
        self.assertIn("synopsis.UpdateTypography(_ui.TextScaleFactor, _access.HighContrast)", synopsis)
        self.assertNotIn("AddSynopsisReader(", DETAIL)

    def test_synopsis_measures_without_a_link_before_fitting_the_inline_action(self):
        self.assertIn("const int PreviewLines = 3;", SYNOPSIS)
        self.assertIn("MeasurePreview(availableSize.Width)", SYNOPSIS)
        measure = SYNOPSIS.split("private string? MeasurePreview(", 1)[1]
        order = [measure.index(step) for step in (
            "probe.MaxLines = PreviewLines;", "probe.MaxLines = PreviewLines + 1;",
            "if (probe.DesiredSize.Height <= height) return null;",
            "probe.Inlines.Add(new Hyperlink", "StringInfo.ParseCombiningCharacters",
            "candidate.Text =", " + Ellipsis;",
        )]
        self.assertEqual(order, sorted(order))
        self.assertGreater(measure.rindex("probe.Measure(limit);"), order[-1])
        self.assertIn("probe.FontFamily = _paragraph.FontFamily;", measure)
        self.assertIn("probe.FontSize = _paragraph.FontSize;", measure)
        self.assertIn("probe.LineHeight = _paragraph.LineHeight;", measure)
        self.assertNotIn("IsTextTrimmedChanged", SYNOPSIS)

    def test_synopsis_text_remains_selectable_and_the_native_link_keeps_its_identity(self):
        self.assertIn("IsTextSelectionEnabled = true", SYNOPSIS)
        self.assertIn('AutomationProperties.SetAutomationId(_paragraph, "CinemaDetailSynopsis")', SYNOPSIS)
        self.assertIn('AutomationProperties.SetAutomationId(_toggle, "CinemaToggleSynopsis")', SYNOPSIS)
        self.assertIn("readonly Hyperlink _toggle", SYNOPSIS)
        self.assertIn("AutomationProperties.SetName(_toggle, _expanded", SYNOPSIS)
        self.assertIn("_expanded = !_expanded;", SYNOPSIS)
        self.assertIn("_paragraph.Inlines.Add(_body);", SYNOPSIS)
        self.assertIn("if (!hasLink) _paragraph.Inlines.Add(_toggle);", SYNOPSIS)
        self.assertIn("_paragraph.Focus(FocusState.Keyboard)", SYNOPSIS)
        self.assertIn("_paragraph.Inlines.Remove(_toggle);", SYNOPSIS)
        self.assertNotIn(".Inlines.Clear()", SYNOPSIS)


if __name__ == "__main__":
    unittest.main()
