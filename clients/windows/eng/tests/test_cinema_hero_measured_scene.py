"""Source contracts for the measured Hero viewport; not a native capture."""
from pathlib import Path
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
PRESENTATION = (APP / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
FEATURED = PRESENTATION.split("private void ShowFeatured(", 1)[1].split("private bool IsKeyboardInside(", 1)[0]
RESIZE = FEATURED.split("void Resize(double width)", 1)[1].split("box.SizeChanged +=", 1)[0]
MEASUREMENT = FEATURED.split("box.SizeChanged +=", 1)[1].split("_measure.Add(Resize)", 1)[0]


class CinemaHeroMeasuredScene(unittest.TestCase):
    def test_scene_uses_floor_only_before_layout(self):
        self.assertIn("if (box.ActualHeight <= 0) Scene.Height = FeaturedSceneHeight(box.MinHeight);", RESIZE)
        self.assertEqual(RESIZE.count("Scene.Height ="), 1)
        self.assertNotIn("FeaturedSceneHeight(box.ActualHeight)", FEATURED)

    def test_actual_size_is_published_only_for_current_mounted_scene(self):
        self.assertIn("box.Parent is not null && !token.IsCancellationRequested && args.NewSize.Height > 0", MEASUREMENT)
        self.assertIn("Scene.Height = FeaturedSceneHeight(args.NewSize.Height);", MEASUREMENT)
        self.assertIn("Resize(ContentWidth);", MEASUREMENT)
        self.assertEqual(FEATURED.count("Scene.Height ="), 2)

    def test_slide_switch_keeps_existing_geometry_and_ownership_order(self):
        present = FEATURED.split("void Present(int index)", 1)[1].split("bool IsHeroMenuOpen()", 1)[0]
        self.assertLess(present.index("Resize(ContentWidth)"), present.index("hero.Children.Clear()"))
        self.assertIn("ReferenceEquals(VisualTreeHelper.GetParent(box), Sections)", present)
        self.assertIn("if (_closed || load.IsCancellationRequested || _slideRequest != load ||", FEATURED)
        self.assertNotIn("MotionEnabled", RESIZE)

    def test_scroll_uses_actual_scene_and_art_still_has_shared_viewport(self):
        shell = (APP / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
        self.assertIn("Scroll.VerticalOffset / Math.Max(1, Scene.Height * .8)", shell)
        self.assertIn("BackdropClip.Rect = new Windows.Foundation.Rect(0, 0, width, height)", PRESENTATION)
        xaml = (APP / "CinemaWindow.xaml").read_text(encoding="utf-8-sig")
        self.assertIn('<Grid Margin="0,0,0,9">', xaml)
        self.assertIn('SizeChanged="BackdropViewportChanged"', xaml)


if __name__ == "__main__":
    unittest.main()
