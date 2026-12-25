"""Source contracts for the measured Hero viewport; not a native capture."""
from pathlib import Path
import unittest


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App/Views"
PRESENTATION = (APP / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
FEATURED = PRESENTATION.split("private void ShowFeatured(", 1)[1].split("private bool IsKeyboardInside(", 1)[0]
HEIGHT = FEATURED.split("void UpdateSceneHeight()", 1)[1].split("void Resize(", 1)[0]
RESIZE = FEATURED.split("void Resize(double width)", 1)[1].split("box.SizeChanged +=", 1)[0]
MEASUREMENT = FEATURED.split("box.SizeChanged +=", 1)[1].split("_measure.Add(Resize)", 1)[0]


class CinemaHeroMeasuredScene(unittest.TestCase):
    def test_scene_uses_floor_until_mounted_measurement_and_keeps_it_on_equal_size(self):
        self.assertIn("double? measuredHeight = null;", FEATURED)
        self.assertIn("FeaturedSceneHeight(measuredHeight ?? box.MinHeight);", HEIGHT)
        self.assertIn("if (Scene.Height != height) Scene.Height = height;", HEIGHT)
        self.assertNotIn("box.ActualHeight", FEATURED)
        self.assertEqual(FEATURED.count("Scene.Height = height;"), 1)

    def test_actual_size_is_published_only_for_current_mounted_scene(self):
        guard = "box.Parent is not null && !token.IsCancellationRequested && args.NewSize.Height > 0"
        self.assertIn(guard, MEASUREMENT)
        self.assertLess(MEASUREMENT.index(guard), MEASUREMENT.index("measuredHeight = args.NewSize.Height;"))
        self.assertLess(MEASUREMENT.index("measuredHeight = args.NewSize.Height;"), MEASUREMENT.index("UpdateSceneHeight();"))
        self.assertEqual(FEATURED.count("measuredHeight ="), 2)

    def test_current_route_and_contrast_offset_still_sampled_on_existing_callbacks(self):
        height_expression = PRESENTATION.split("private double FeaturedSceneHeight(double contentHeight) =>", 1)[1].split(";", 1)[0]
        self.assertIn("Math.Ceiling(contentHeight) + (_homeScene && !_access.HighContrast ? 139 : 119)", height_expression)
        self.assertIn("Math.Clamp(height * .43 - 55, 206, 418)", RESIZE)
        self.assertIn("Math.Clamp(width * .54, 410, 672)", RESIZE)
        self.assertIn("Math.Min(width * .07, height * .084)", RESIZE)
        self.assertIn("Grid.SetRow(dots, wrapSelectors ? 1 : 0);", RESIZE)
        self.assertIn("HomeReadingEdge.Offset = edge;", RESIZE)
        self.assertLess(RESIZE.index("box.MinHeight ="), RESIZE.index("UpdateSceneHeight();"))
        self.assertLess(RESIZE.index("UpdateSceneHeight();"), RESIZE.index("if (active is not"))
        self.assertNotIn("measuredHeight =", RESIZE)
        self.assertIn("Resize(ContentWidth);", MEASUREMENT)

    def test_slide_switch_keeps_existing_geometry_and_ownership_order(self):
        present = FEATURED.split("void Present(int index)", 1)[1].split("bool IsHeroMenuOpen()", 1)[0]
        self.assertLess(present.index("Resize(ContentWidth)"), present.index("hero.Children.Clear()"))
        self.assertIn("ReferenceEquals(VisualTreeHelper.GetParent(box), Sections)", present)
        self.assertIn("if (_closed || load.IsCancellationRequested || _slideRequest != load ||", FEATURED)
        self.assertNotIn("MotionEnabled", RESIZE)

    def test_render_retires_old_measurement_before_new_route_and_hero(self):
        shell = (APP / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
        render = shell.split("private async Task RenderAsync(", 1)[1].split("private void ShowSearchRecovery(", 1)[0]
        retire = render.index("_current?.Cancel()")
        clear = render.index("_measure.Clear()")
        detach = render.index("Sections.Children.Clear()")
        self.assertLess(retire, clear)
        self.assertLess(clear, detach)
        self.assertLess(detach, render.index("await HomeAsync(token)"))
        layout = shell.split("private void WindowLayoutChanged(", 1)[1].split("private void SearchTextChanged(", 1)[0]
        self.assertIn("MeasureCinemaContent();", layout)
        measure = layout.split("private void MeasureCinemaContent()", 1)[1]
        self.assertIn("var width = ContentWidth;", measure)
        self.assertIn("foreach (var measure in _measure) measure(width);", measure)

    def test_scroll_uses_actual_scene_and_art_still_has_shared_viewport(self):
        shell = (APP / "CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
        self.assertIn("SceneOffset / Math.Max(1, Scene.Height * .8)", shell)
        self.assertIn("_restoringSceneOffset > 0 ? _restoringSceneOffset : Scroll.VerticalOffset", shell)
        self.assertIn("if (Scroll.VerticalOffset > 0) _restoringSceneOffset = 0;", shell)
        self.assertIn("if (token.IsCancellationRequested || restoreScene && _restoringSceneOffset <= 0) return;", shell)
        self.assertIn("BackdropClip.Rect = new Windows.Foundation.Rect(0, 0, width, height)", PRESENTATION)
        xaml = (APP / "CinemaWindow.xaml").read_text(encoding="utf-8-sig")
        self.assertIn('<Grid Margin="0,0,0,9">', xaml)
        self.assertIn('SizeChanged="BackdropViewportChanged"', xaml)


if __name__ == "__main__":
    unittest.main()
