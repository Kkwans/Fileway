"""Cinema Hero pager focus source contract, not native pixels or a keyboard test."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
X = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
KEY = "{http://schemas.microsoft.com/winfx/2006/xaml}Key"
NAME = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"


class CinemaHeroDotFocusTests(unittest.TestCase):
    def setUp(self):
        self.xml = ET.parse(VIEWS / "CinemaWindow.xaml")
        self.source = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")

    def test_pager_only_keeps_original_button_size_selection_and_invoke(self):
        self.assertEqual(self.source.count('Root.Resources["CinemaHeroDotButtonStyle"]'), 1)
        start = self.source.index("    private void ShowFeatured(")
        end = self.source.index("    private bool IsKeyboardInside(", start)
        hero = self.source[start:end]
        self.assertIn('Style = (Style)Root.Resources["CinemaHeroDotButtonStyle"], Width = 28, Height = 30,', hero)
        self.assertIn('dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);', hero)
        self.assertIn('FeaturedDotDistinctName(featured, count, i)', hero)
        self.assertIn('AutomationProperties.SetItemStatus(button, i == index ? "当前推荐" : "");', hero)
        self.assertIn('mark.Width = i == index ? 18 : 4;', hero)

    def test_existing_mark_tracks_theme_without_replacing_focus_or_selection(self):
        style, = [n for n in self.xml.findall(f".//{X}Style") if n.get(KEY) == "CinemaHeroDotMarkStyle"]
        self.assertEqual(style.get("TargetType"), "Border")
        self.assertEqual({n.get("Property"): n.get("Value") for n in style},
            {"Background": "{ThemeResource CinemaHeroDotMarkBrush}",
             "Opacity": "{ThemeResource CinemaHeroDotUnselectedOpacity}"})
        self.assertIn('Style = (Style)Root.Resources["CinemaHeroDotMarkStyle"]', self.source)
        self.assertIn('if (i == index) mark.Opacity = 1;\n                else mark.ClearValue(UIElement.OpacityProperty);', self.source)

    def test_thin_focus_behind_capsule_is_not_pointer_selection(self):
        style, = [n for n in self.xml.findall(f".//{X}Style") if n.get(KEY) == "CinemaHeroDotButtonStyle"]
        self.assertEqual(style.get("BasedOn"), "{StaticResource FwIconButtonStyle}")
        focus = next(n for n in style.findall(f".//{X}VisualStateGroup") if n.get(NAME) == "FocusStates")
        for pointer_state in ("Unfocused", "PointerFocused"):
            state, = [node for node in focus if node.get(NAME) == pointer_state]
            self.assertEqual(len(state), 0)
        state, = [node for node in focus if node.get(NAME) == "Focused"]
        self.assertEqual([(n.get("Target"), n.get("Value")) for n in state.findall(f".//{X}Setter")],
                         [("FocusRing.Visibility", "Visible")])
        root, = style.findall(f".//{X}ControlTemplate/{X}Grid")
        ring, = [n for n in root if n.get(NAME) == "FocusRing"]
        text, = root.findall(f"{X}ContentPresenter")
        self.assertLess(list(root).index(ring), list(root).index(text))
        self.assertEqual(ring.get("BorderThickness"), "1")
        self.assertEqual(ring.get("Margin"), "2")
        self.assertEqual(ring.get("Visibility"), "Collapsed")
        self.assertEqual(ring.get("IsHitTestVisible"), "False")
        self.assertEqual(text.get("HorizontalAlignment"), "Center")
        self.assertEqual(text.get("VerticalAlignment"), "Center")

    def test_focus_tokens_share_cta_but_high_contrast_uses_system_window_pair(self):
        by_theme = {n.get(KEY): {c.get(KEY): c for c in n} for n in
                    self.xml.findall(f"./{X}Grid/{X}Grid.Resources/{X}ResourceDictionary/{X}ResourceDictionary.ThemeDictionaries/{X}ResourceDictionary")}
        plain, hc = by_theme["Default"], by_theme["HighContrast"]
        self.assertIn("CinemaHeroDotFocusBrush", plain)
        self.assertEqual(plain["CinemaHeroDotFocusBrush"].get("ResourceKey"), "CinemaHeroPrimaryFocusBrush")
        self.assertEqual(plain["CinemaHeroDotFocusSurfaceBrush"].get("Color"), "#D00C1520")
        self.assertEqual(hc["CinemaHeroDotFocusBrush"].get("ResourceKey"), "SystemColorWindowTextColorBrush")
        self.assertEqual(hc["CinemaHeroDotFocusSurfaceBrush"].get("ResourceKey"), "SystemColorWindowColorBrush")
        self.assertEqual(plain["CinemaHeroDotMarkBrush"].get("Color"), "#FF89C1FF")
        self.assertEqual(plain["CinemaHeroDotUnselectedOpacity"].text, "0.8")
        self.assertEqual(hc["CinemaHeroDotMarkBrush"].get("ResourceKey"), "SystemColorWindowTextColorBrush")
        self.assertEqual(hc["CinemaHeroDotUnselectedOpacity"].text, "1")


if __name__ == "__main__":
    unittest.main()
