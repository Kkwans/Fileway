"""Episode detail presentation must reflect the final focus-preserving state."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
DETAIL = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8-sig")
SEASON = DETAIL.split("private async Task BuildSeasonSectionAsync", 1)[1].split("private Grid BuildTextEpisode", 1)[0]
LAYOUT = SEASON.split("void Layout(double actualWidth)", 1)[1].split("void ShowEpisodes()", 1)[0]


class EpisodeDisclosureLayout(unittest.TestCase):
    def test_focus_retention_precedes_every_toolbar_publication(self):
        retain = LAYOUT.index("visibleRows = grid.Children.Count;")
        for presentation in ("seeAll.Visibility =", "bool showLocation =", "locateResume.Visibility =",
                             "Grid.SetRow(commands,", "Grid.SetColumn(commands,", "SetDisclosure(seeAll,",
                             "more.Visibility ="):
            self.assertEqual(LAYOUT.count(presentation), 1)
            self.assertLess(retain, LAYOUT.index(presentation))

    def test_location_and_optional_extra_toolbar_row_use_final_disclosure_state(self):
        self.assertIn("bool showLocation = collapsible && !expanded && lastIndex >= preview;", LAYOUT)
        self.assertIn("bool toolsOnSecondLine = tight || showLocation", LAYOUT)
        self.assertIn("locateResume.Visibility = showLocation ? Visibility.Visible : Visibility.Collapsed;", LAYOUT)
        self.assertIn("more.Visibility = showingAll ? Visibility.Visible : Visibility.Collapsed;", LAYOUT)

    def test_focus_and_manual_disclosure_keep_existing_native_controls(self):
        self.assertIn("FocusManager.GetFocusedElement(Root.XamlRoot)", LAYOUT)
        self.assertIn("grid.Children.IndexOf(element) >= visibleRows", LAYOUT)
        self.assertIn("item.Visibility = index < visibleRows ? Visibility.Visible : Visibility.Collapsed;", LAYOUT)
        self.assertNotIn("grid.Children.Clear()", LAYOUT)
        self.assertNotIn(".Focus(", LAYOUT)
        self.assertIn("expanded = !expanded;\n            Layout(width);", SEASON)
        self.assertIn("_measure.Add(Layout);", SEASON)


if __name__ == "__main__":
    unittest.main()
