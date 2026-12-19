"""Source-only checks for the bounded offline movie metadata notice."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

WINDOWS = Path(__file__).parents[2]
VIEWS = WINDOWS / "src/Fileway.App/Views"


class CinemaMovieOfflineMetadataTests(unittest.TestCase):
    def test_offline_status_stays_local_to_playable_movie(self):
        source = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        body = source.split("private async Task DetailAsync", 1)[1].split("private FrameworkElement ComposeDetailIntro", 1)[0]
        self.assertIn('if (detail.HasOfflineMetadata && card.Ref.Kind == "movie" && card.CanPlay)', body)
        note = body.split('if (detail.HasOfflineMetadata && card.Ref.Kind == "movie" && card.CanPlay)', 1)[1].split("Sections.Children.Add", 1)[0]
        self.assertIn('Root.Resources["CinemaDetailOfflineMetadataTemplate"]', note)
        self.assertIn('if (metadataStatus is not null) intro.Children.Add(metadataStatus);', note)
        self.assertLess(note.index("intro.Children.Add(actions)"), note.index("intro.Children.Add(metadataStatus)"))
        self.assertNotIn('IsEnabled', note)
        self.assertNotIn('RenderAsync', note)
        self.assertNotIn('Warn(', note)

    def test_copy_points_to_existing_refresh_not_a_new_action(self):
        xaml = (VIEWS / "CinemaWindow.xaml").read_text(encoding="utf-8")
        view = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        self.assertIn('x:Name="CatalogRefresh"', xaml)
        self.assertIn('Click="Refresh_Click"', xaml)
        self.assertIn('AutomationProperties.Name="刷新本页"', xaml)
        self.assertIn('可在顶部选择「刷新本页」', view)
        self.assertIn('Try the refresh button above.', view)

    def test_status_wraps_within_the_existing_reading_column(self):
        view = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        self.assertIn("metadataStatus.MaxWidth = Math.Max(0, text.MaxWidth - metadataStatus.Margin.Left - metadataStatus.Margin.Right);", view)
        root = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
        ui = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
        key = "{http://schemas.microsoft.com/winfx/2006/xaml}Key"
        template = next(x for x in root.iter(f"{ui}DataTemplate")
                        if x.get(key) == "CinemaDetailOfflineMetadataTemplate")
        border = template.find(f"{ui}Border")
        label = border.find(f"{ui}TextBlock")
        self.assertEqual(border.get("Background"), "{ThemeResource CinemaDetailDialogBrush}")
        self.assertEqual(label.get("Foreground"), "{ThemeResource FwTextSecondaryBrush}")
        self.assertEqual(label.get("AutomationProperties.AutomationId"), "CinemaDetailOfflineMetadata")
        self.assertEqual(label.get("TextWrapping"), "Wrap")
        self.assertIsNone(label.get("MaxLines"))
        for control in (border, label):
            self.assertIsNone(control.get("Height"))
        ordinary, high_contrast = (next(x for x in root.iter(f"{ui}ResourceDictionary") if x.get(key) == theme)
                                   for theme in ("Default", "HighContrast"))
        ordinary_surface = next(x for x in ordinary if x.get(key) == "CinemaDetailDialogBrush")
        high_contrast_surface = next(x for x in high_contrast if x.get(key) == "CinemaDetailDialogBrush")
        self.assertTrue(ordinary_surface.get("Color").startswith("#FF"))
        self.assertEqual(high_contrast_surface.get("ResourceKey"), "SystemColorWindowColorBrush")


if __name__ == "__main__":
    unittest.main()
