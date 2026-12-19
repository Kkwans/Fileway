"""Verify movie CTA wiring and unchanged WinUI input semantics without a desktop."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"


def between(text, first, after):
    at = text.index(first)
    return text[at:text.index(after, at + len(first))]


class CinemaMoviePrimaryAction(unittest.TestCase):
    def setUp(self):
        self.detail = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        self.actions = between(self.detail, "private async Task DetailAsync(", "private FrameworkElement ComposeDetailIntro(")

    def test_ready_and_resume_movies_follow_the_original_exact_routes(self):
        movie = between(self.actions, "if (detail.Seasons.Count == 0)", "await BuildSeasonSectionAsync")
        self.assertIn('if (card.ContinueVersion is { } resume)\n                playback.Children.Add(DetailAction("继续观看", () => _ = StartAsync(resume, false, token), icon: "play", playbackPrimary: true));', movie)
        self.assertIn('else if (card.CanPlay)\n                playback.Children.Add(DetailAction("播放", () => _ = PlayCardAsync(card, token), icon: "play", playbackPrimary: true));', movie)
        self.assertEqual(movie.count('icon: "play", playbackPrimary: true'), 2)
        self.assertIn('if (card.CanPlay)\n                playback.Children.Add(DetailAction("选择片源", () => _ = PlayCardAsync(card, token, choose: true)));', movie)
        self.assertIn('if (CanDownload && detail.CanDownload)', movie)

    def test_reuses_existing_decorative_path_with_native_button_metrics(self):
        detail_action = between(self.detail, "private Button DetailAction(", "private sealed class DetailCoverPanel")
        self.assertIn('button = Command(text, action, icon, playbackPrimary)', detail_action)
        self.assertIn('StyleDetailAction(button, playbackPrimary);', detail_action)
        self.assertIn('icon == "play"', detail_action)
        self.assertIn("Width = 13, Height = 14, VerticalAlignment = VerticalAlignment.Center", detail_action)
        self.assertIn("new Thickness(0, 1, 0, 0), IsHitTestVisible = false", detail_action)
        self.assertIn("AutomationProperties.SetAccessibilityView(play, AccessibilityView.Raw)", detail_action)
        self.assertIn("content.Children[0] = play;", detail_action)
        self.assertIn("CinemaDetailPlaybackButtonStyle", detail_action)
        self.assertIn("button.MinHeight = 40;", detail_action)
        self.assertIn("button.MinWidth = 148;", detail_action)
        self.assertIn("Control.ForegroundProperty", detail_action)
        self.assertIn("play.SetBinding(Microsoft.UI.Xaml.Shapes.Shape.FillProperty, PlaybackForeground())", detail_action)
        self.assertIn("label.SetBinding(TextBlock.ForegroundProperty, PlaybackForeground())", detail_action)

    def test_only_playback_changes_the_three_shared_template_brush_slots(self):
        xaml = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
        ns = {"p": xaml.tag.partition("}")[0][1:]}
        key = "{http://schemas.microsoft.com/winfx/2006/xaml}Key"
        resources = xaml.find("p:Grid/p:Grid.Resources/p:ResourceDictionary", ns)
        styles = {node.get(key): node for node in resources.findall("p:Style", ns)}
        style = styles["CinemaDetailPlaybackButtonStyle"]
        self.assertEqual(style.get("BasedOn"), "{StaticResource CinemaDetailPrimaryButtonStyle}")
        slots = {
            "ui:ButtonStateBrushes.PointerOver": "Hover",
            "ui:ButtonStateBrushes.Pressed": "Pressed",
            "FocusVisualPrimaryBrush": "Focus",
        }
        self.assertEqual({setter.get("Property"): setter.get("Value") for setter in style}, {
            slot: "{ThemeResource CinemaDetailPlayback" + part + "Brush}" for slot, part in slots.items()
        })
        template_style = styles["CinemaNavigationButtonStyle"]
        default_slots = {setter.get("Property"): setter.get("Value") for setter in template_style}
        for slot, name in zip(slots, ("Pointer", "Pressed", "Focus")):
            self.assertEqual(default_slots[slot], "{ThemeResource CinemaNav" + name + "Brush}")
        for part, color in (("Hover", "Highlight"), ("Pressed", "Highlight"), ("Focus", "HighlightText")):
            high_contrast = next(node for node in resources.iter() if node.get(key) == "HighContrast")
            brush = next(node for node in high_contrast if node.get(key) == "CinemaDetailPlayback" + part + "Brush")
            self.assertEqual(brush.get("ResourceKey"), "SystemColor" + color + "ColorBrush")
        template = template_style.find(".//p:ControlTemplate/p:Grid", ns)
        name = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"
        groups = template.findall("p:VisualStateManager.VisualStateGroups/p:VisualStateGroup", ns)
        states = {group.get(name): {state.get(name): state for state in group} for group in groups}
        self.assertEqual(set(states["CommonStates"]), {"Normal", "PointerOver", "Pressed", "Disabled"})
        self.assertEqual(set(states["FocusStates"]), {"Unfocused", "PointerFocused", "Focused"})
        self.assertEqual([node.get("Storyboard.TargetName") for node in states["FocusStates"]["Focused"].iter()
                          if node.get("Storyboard.TargetName")], ["FocusRing"])
        self.assertEqual([node.get("Storyboard.TargetName") for node in states["CommonStates"]["Disabled"].iter()
                          if node.get("Storyboard.TargetName")], ["Surface"])
        borders = {node.get(name): node for node in template.findall("p:Border", ns)}
        self.assertEqual(borders["PointerLayer"].get("Background"), "{TemplateBinding ui:ButtonStateBrushes.PointerOver}")
        self.assertEqual(borders["PressedLayer"].get("Background"), "{TemplateBinding ui:ButtonStateBrushes.Pressed}")
        self.assertEqual(borders["FocusRing"].get("BorderBrush"), "{TemplateBinding FocusVisualPrimaryBrush}")
        self.assertEqual(borders["FocusRing"].get("BorderThickness"), "1")
        detail_action = between(self.detail, "private Button DetailAction(", "private sealed class DetailCoverPanel")
        self.assertIn('bool playbackPrimary = false', detail_action)
        series = between(self.detail, "var primary = DetailAction(primaryLabel,", "if (pageItems.Count > 0)")
        self.assertIn('"play", playbackPrimary: true, fullName: primaryName', series)
        self.assertIn("playback.Children.Add(primary);", series)
        management = (VIEWS / "CinemaWindow.Management.cs").read_text(encoding="utf-8")
        self.assertIn('Resources["CinemaDetailPrimaryButtonStyle"]', management)
        self.assertNotIn("CinemaDetailPlaybackButtonStyle", management)

    def test_cta_enabled_fill_keeps_label_and_thin_focus_ring_legible(self):
        xaml = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
        key = "{http://schemas.microsoft.com/winfx/2006/xaml}Key"

        def luminance(brush):
            color = next(node.get("Color") for node in xaml.iter() if node.get(key) == brush)
            self.assertEqual(color[:3], "#FF", "CTA enabled colors must be opaque")

            def linear(component):
                s = int(component, 16) / 255
                return s / 12.92 if s <= .04045 else ((s + .055) / 1.055)**2.4

            return sum(weight * linear(color[i:i+2]) for weight, i in zip((.2126, .7152, .0722), (3, 5, 7)))

        def ratio(a, b):
            lo, hi = sorted((a, b))
            return (hi + .05) / (lo + .05)

        default = luminance("CinemaDetailPrimaryBrush")
        hovered = luminance("CinemaDetailPlaybackHoverBrush")
        pressed = luminance("CinemaDetailPlaybackPressedBrush")
        text = luminance("CinemaDetailPrimaryTextBrush")
        focused = luminance("CinemaDetailPlaybackFocusBrush")
        self.assertLess(pressed, default)
        self.assertLess(default, hovered)
        for fill in (default, hovered, pressed):
            self.assertGreaterEqual(ratio(text, fill), 4.5)
            self.assertGreaterEqual(ratio(focused, fill), 3.0)

    def test_button_click_label_and_source_permissions_remain_native(self):
        code = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8")
        command = between(code, "private static Button Command(", "private void SetSearchAuthorization(")
        self.assertIn("button.Click += (_, _) => action();", command)
        self.assertIn("AutomationProperties.SetName(button, text);", command)
        self.assertIn("ToolTipService.SetToolTip(button, text);", command)


if __name__ == "__main__":
    unittest.main()