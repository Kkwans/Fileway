"""Compile-free source contract for the recent-watch progress treatment."""
from pathlib import Path
import re
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"


def section(code, start, stop, start_offset=0):
    begin = code.index(start, start_offset)
    return code[begin:code.index(stop, begin + len(start))]


def read(name):
    return (VIEWS / f"CinemaWindow.{name}.cs").read_text(encoding="utf-8")


class CinemaRecentWatchProgressContract(unittest.TestCase):
    def setUp(self):
        self.presentation = read("Presentation")
        self.tile = section(self.presentation, "private FrameworkElement Tile(", "private static string EpisodeResumeText")
        start = self.tile.index("bool completedEpisode")
        self.progress = section(self.tile, "if (card.Progress is", "if (showResume || completedEpisode)", start)

    def test_recent_watch_palette_is_reachable_from_rail_and_explicit_continue_gallery_only(self):
        self.assertIn("bool continuing = (landscape || continueGallery) && queue is null && card.ContinueVersion != null;", self.tile)
        self.assertIn('RailSection(library?.Name ?? RowName(row.Id), data.Items, row.Id == "continue",', read("xaml"))
        self.assertIn("strip.Children.Add(Tile(card, landscape, token, homeRail: homeRail))", self.presentation)
        self.assertIn("Tile(episode, true, activeToken, activeQueue, resume)", read("Detail"))
        self.assertNotIn("Tile(episode, true, activeToken, null", read("Detail"))
        self.assertIn('Tile(card, false, token, catalog: true,\n                    continueGallery: route.Row == "continue")',
                      self.presentation)
        self.assertIn("landscape ? 9d / 16 : 1.5", self.tile)
        self.assertIn("if (catalog) button.Style", self.tile)
        self.assertIn('RailSection("作品预览", group.Preview, false,', read("Discovery"))
        self.assertIn("RailSection(library.Name, items.Items, false,", read("Discovery"))

    def test_native_value_and_high_contrast_remain_authoritative(self):
        self.assertIn("bool completedEpisode = isEpisode && !showResume && card.CanPlay && card.Progress is 1;", self.tile)
        self.assertIn("bool edgeTrack = (continuing || isEpisode) && !_access.HighContrast;", self.tile)
        self.assertIn("if (card.Progress is > 0 and <= 1 && !completedEpisode)", self.progress)
        self.assertIn("Height = 4, Maximum = 1, Value = card.Progress.Value,", self.progress)
        self.assertIn("Margin = edgeTrack ? new Thickness(0) : new Thickness(10, 0, 10, 8),", self.progress)
        self.assertIn('AutomationProperties.SetName(progress, card.Title + " · 观看进度");', self.progress)
        self.assertIn("if (!_access.HighContrast)\n            {\n                progress.Opacity = 0;", self.progress)
        self.assertIn("visual.Children.Add(fill);\n            }\n            visual.Children.Add(progress);", self.progress)

    def test_blue_and_ink_share_one_border_without_claiming_additional_height(self):
        for name, argb in (("Fill", "255, 130, 185, 255"), ("Edge", "255, 9, 16, 26"), ("Track", "20, 9, 16, 26")):
            self.assertIn(f"RecentWatchProgress{name}Brush = new(Color.FromArgb({argb}));", self.presentation)
        for value in ("card.Progress.Value", "1 - card.Progress.Value"):
            self.assertIn(f"new GridLength({value}, GridUnitType.Star)", self.progress)
        recent = section(self.progress, "if (continuing)", "else fill.Children.Add(")
        self.assertEqual(len(re.findall(r"\bnew Border\b", recent)), 1)
        self.assertIn("Height = progress.Height, Margin = progress.Margin,", self.progress)
        self.assertIn("Background = RecentWatchProgressFillBrush,", recent)
        self.assertIn("BackgroundSizing = BackgroundSizing.InnerBorderEdge,", recent)
        self.assertIn("BorderThickness = new Thickness(0, 0, 0, 1),", recent)
        self.assertIn("IsHitTestVisible = false,", recent)
        self.assertIn("AutomationProperties.SetAccessibilityView(completed, AccessibilityView.Raw);", recent)
        self.assertNotRegex(recent, r"\b(MinWidth|MinHeight|Height|Width|Margin|Padding)\s*=")
        self.assertIn("continuing ? RecentWatchProgressTrackBrush : edgeTrack ? ContinueRailTrackBrush : FilmTrackBrush", self.progress)
        self.assertIn("edgeTrack ? ContinueRailFillBrush : HeroAccentBrush", self.progress)


if __name__ == "__main__":
    unittest.main()