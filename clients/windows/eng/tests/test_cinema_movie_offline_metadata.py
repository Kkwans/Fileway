"""Source-only checks for the bounded offline movie metadata notice."""
import unittest
from pathlib import Path

WINDOWS = Path(__file__).parents[2]
VIEWS = WINDOWS / "src/Fileway.App/Views"


class CinemaMovieOfflineMetadataTests(unittest.TestCase):
    def test_offline_status_stays_local_to_playable_movie(self):
        source = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        body = source.split("private async Task DetailAsync", 1)[1].split("private FrameworkElement ComposeDetailIntro", 1)[0]
        self.assertIn('if (detail.HasOfflineMetadata && card.Ref.Kind == "movie" && card.CanPlay)', body)
        note = body.split('if (detail.HasOfflineMetadata && card.Ref.Kind == "movie" && card.CanPlay)', 1)[1].split("Sections.Children.Add", 1)[0]
        self.assertIn('!_access.HighContrast', note)
        self.assertIn('CinemaDetailOfflineMetadata', note)
        self.assertIn('intro.Children.Add(status)', note)
        self.assertNotIn('IsEnabled', note)
        self.assertNotIn('RenderAsync', note)
        self.assertNotIn('Warn(', note)

    def test_copy_points_to_existing_refresh_not_a_new_action(self):
        xaml = (VIEWS / "CinemaWindow.xaml").read_text(encoding="utf-8")
        view = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        self.assertIn('x:Name="CatalogRefresh"', xaml)
        self.assertIn('Click="Refresh_Click"', xaml)
        self.assertIn('AutomationProperties.Name="刷新本页"', xaml)
        self.assertIn('可用顶部的「刷新本页」重试', view)
        self.assertIn('Use the refresh button at the top of the page.', view)


if __name__ == "__main__":
    unittest.main()
