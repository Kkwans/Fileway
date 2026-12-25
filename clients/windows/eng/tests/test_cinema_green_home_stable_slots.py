"""Check the UGreen home renderer's source wiring without starting WinUI."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"


class GreenHomeStableSlots(unittest.TestCase):
    def test_hero_uses_one_direct_prepend_so_library_controls_stay_attached(self):
        discovery = (VIEWS / "CinemaWindow.Discovery.cs").read_text(encoding="utf-8-sig")
        body = discovery.split("private async Task<IReadOnlyList<CinemaPageCache.HomeLibraryShelf>> GreenSectionsAsync", 1)[1].split("private sealed record", 1)[0]
        self.assertEqual(body.count("Sections.Children."), 1)
        self.assertIn("foreach (var (_, slot) in slots) Sections.Children.Add(slot);", body)
        self.assertEqual(body.count("ShowFeatured("), 1)
        self.assertIn('if (!showingHero && !RowHidden("hero") && items.Items.Any(c => c.Backdrop != null))', body)

        presentation = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
        hero = presentation.split("private void ShowFeatured", 1)[1].split("private bool IsKeyboardInside", 1)[0]
        self.assertEqual(hero.count("Sections.Children."), 1)
        self.assertIn("Sections.Children.Insert(0, box);", hero)
        self.assertIn("ReferenceEquals(VisualTreeHelper.GetParent(box), Sections)", hero)

    def test_only_home_renderers_call_the_shared_hero_mount(self):
        call_files = {
            path.name for path in VIEWS.glob("CinemaWindow*.cs")
            if any("ShowFeatured(" in line and "private void" not in line
                   for line in path.read_text(encoding="utf-8-sig").splitlines())
        }
        self.assertEqual(call_files, {"CinemaWindow.Discovery.cs", "CinemaWindow.xaml.cs"})


if __name__ == "__main__":
    unittest.main()
