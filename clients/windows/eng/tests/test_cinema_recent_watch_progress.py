"""Compile-free source contract for the recent-watch progress treatment."""
from pathlib import Path
import re
import unittest
from xml.etree import ElementTree as ET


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
        self.assertIn('button.Style = (Style)Root.Resources["CinemaEpisodeArtworkButtonStyle"]', self.tile)
        self.assertIn("if (catalog || card.Poster == null && card.Backdrop == null) caption.MaxLines = 2;", self.tile)
        self.assertIn('RailSection("作品预览", group.Preview, false,', read("Discovery"))
        self.assertIn("RailSection(library.Name, items.Items, false,", read("Discovery"))

    def test_native_value_and_high_contrast_remain_authoritative(self):
        self.assertIn("bool completedEpisode = isEpisode && !showResume && card.CanPlay && card.Progress is 1;", self.tile)
        self.assertIn("bool edgeTrack = (continuing || isEpisode) && !_access.HighContrast;", self.tile)
        self.assertIn("if (card.Progress is > 0 and <= 1 && !completedEpisode)", self.progress)
        self.assertIn("Height = 4, Maximum = 1, Value = card.Progress.Value,", self.progress)
        self.assertIn("else progress.Margin = edgeTrack ? new Thickness(0) : new Thickness(10, 0, 10, 8);", self.progress)
        self.assertIn('AutomationProperties.SetName(progress, card.Title + " · 观看进度");', self.progress)
        self.assertIn("if (continuing || !_access.HighContrast)", self.progress)
        self.assertIn("if (!continuing) progress.Opacity = 0;", self.progress)
        self.assertIn("visual.Children.Add(fill);\n            }\n            visual.Children.Add(progress);", self.progress)

    def test_theme_swaps_only_visual_painter_and_preserves_one_native_range(self):
        xaml = ET.parse(VIEWS / "CinemaWindow.xaml")
        x, key = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}", "{http://schemas.microsoft.com/winfx/2006/xaml}Key"
        styles = {n.get(key): n for n in xaml.findall(f".//{x}Style")}
        native = styles["CinemaRecentWatchNativeProgressStyle"]
        decorative = styles["CinemaRecentWatchArtworkProgressStyle"]
        self.assertEqual(native.get("TargetType"), "ProgressBar")
        self.assertEqual({n.get("Property"): n.get("Value") for n in native},
            {"Opacity": "{ThemeResource CinemaRecentWatchNativeOpacity}",
             "Margin": "{ThemeResource CinemaRecentWatchNativeMargin}"})
        self.assertEqual(decorative.get("TargetType"), "Grid")
        self.assertEqual({n.get("Property"): n.get("Value") for n in decorative},
            {"Opacity": "{ThemeResource CinemaRecentWatchArtworkOpacity}"})
        by_theme = {n.get(key): {c.get(key): c.text for c in n} for n in
                    xaml.findall(f"./{x}Grid/{x}Grid.Resources/{x}ResourceDictionary/{x}ResourceDictionary.ThemeDictionaries/{x}ResourceDictionary")}
        for theme, native_opacity, grid_opacity, margin in (("Default", "0", "1", "0"), ("HighContrast", "1", "0", "10,0,10,8")):
            for token, value in (("NativeOpacity", native_opacity), ("ArtworkOpacity", grid_opacity), ("NativeMargin", margin)):
                self.assertEqual(by_theme[theme]["CinemaRecentWatch" + token], value)
        self.assertEqual(self.progress.count("new ProgressBar"), 1)
        self.assertIn('if (continuing) progress.Style = (Style)Root.Resources["CinemaRecentWatchNativeProgressStyle"];', self.progress)
        self.assertIn('fill.Style = (Style)Root.Resources["CinemaRecentWatchArtworkProgressStyle"]', self.progress)
        self.assertIn('if (continuing || edgeTrack) AutomationProperties.SetAccessibilityView(fill, AccessibilityView.Raw);', self.progress)

    def test_blue_and_ink_share_one_border_without_claiming_additional_height(self):
        for name, argb in (("Fill", "255, 130, 185, 255"), ("Edge", "255, 9, 16, 26"), ("Track", "20, 9, 16, 26")):
            self.assertIn(f"RecentWatchProgress{name}Brush = new(Color.FromArgb({argb}));", self.presentation)
        for value in ("card.Progress.Value", "1 - card.Progress.Value"):
            self.assertIn(f"new GridLength({value}, GridUnitType.Star)", self.progress)
        recent = section(self.progress, "if (continuing)", "else fill.Children.Add(", self.progress.index("fill.ColumnDefinitions"))
        self.assertEqual(len(re.findall(r"\bnew Border\b", recent)), 1)
        self.assertIn("Height = progress.Height, Margin = continuing ? new Thickness(0) : progress.Margin,", self.progress)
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
