"""Source and color contracts for the featured primary button only, not rendering."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"
KEY = "{http://schemas.microsoft.com/winfx/2006/xaml}Key"
NAME = "{http://schemas.microsoft.com/winfx/2006/xaml}Name"


def named(parent, attr, name):
    return next(node for node in parent.iter() if node.get(attr) == name)


def luminance(color):
    assert color.startswith("#FF") and len(color) == 9
    def linear(component):
        unit = int(component, 16) / 255
        return unit / 12.92 if unit <= .04045 else ((unit + .055) / 1.055) ** 2.4
    return sum(w * linear(color[i:i + 2]) for w, i in zip((.2126, .7152, .0722), (3, 5, 7)))


def ratio(a, b):
    lo, hi = sorted((luminance(a), luminance(b)))
    return (hi + .05) / (lo + .05)


class CinemaHeroPrimaryAction(unittest.TestCase):
    def setUp(self):
        self.xaml = ET.parse(APP / "Views/CinemaWindow.xaml").getroot()
        self.design = ET.parse(APP / "Styles/Design.xaml").getroot()
        self.hero = (APP / "Views/CinemaWindow.Hero.cs").read_text(encoding="utf-8")

    def test_only_featured_primary_takes_the_new_opaque_film_palette(self):
        self.assertEqual(self.hero.count('Resources["CinemaHeroPrimaryButtonStyle"]'), 1)
        for sibling in ("CinemaWindow.Detail.cs", "CinemaWindow.Presentation.cs", "CinemaWindow.Management.cs", "CinemaWindow.xaml.cs"):
            self.assertNotIn("CinemaHeroPrimaryButtonStyle", (APP / "Views" / sibling).read_text(encoding="utf-8"))
        colors = {node.get(KEY): node.get("Color") for node in self.xaml.iter()
                  if node.get(KEY, "").startswith("CinemaHeroPrimary") and node.get("Color")}
        normal, hovered, pressed, focus, label = [
            colors["CinemaHeroPrimary" + n + "Brush"] for n in ("Fill", "Hover", "Pressed", "Focus", "Text")
        ]
        self.assertLess(luminance(pressed), luminance(normal))
        self.assertLess(luminance(normal), luminance(hovered))
        for fill in (normal, hovered, pressed):
            self.assertGreaterEqual(ratio(fill, label), 4.5)
            self.assertGreaterEqual(ratio(fill, focus), 3)

    def test_system_contrast_pair_and_radius_override_are_local(self):
        high = named(self.xaml, KEY, "HighContrast")
        original_hc = named(self.design, KEY, "HighContrast")
        for new, prev in (("Fill", "Background"), ("Hover", "Hover"), ("Pressed", "Pressed"), ("Text", "Foreground")):
            self.assertEqual(named(high, KEY, "CinemaHeroPrimary" + new + "Brush").get("ResourceKey"),
                             named(original_hc, KEY, "FwPrimaryButton" + prev + "Brush").get("ResourceKey"))
        self.assertEqual(named(high, KEY, "CinemaHeroPrimaryFocusBrush").get("ResourceKey"), "SystemColorWindowColorBrush")
        hero = named(self.xaml, KEY, "CinemaHeroPrimaryButtonStyle")
        detail = named(self.xaml, KEY, "CinemaDetailPlaybackButtonStyle")
        nav = named(self.xaml, KEY, "CinemaNavigationButtonStyle")
        get_setters = lambda style: {s.get("Property"): s.get("Value") for s in style}
        self.assertEqual(get_setters(hero)["ui:ButtonStateBrushes.FocusCornerRadius"], "8")
        self.assertNotIn("ui:ButtonStateBrushes.FocusCornerRadius", get_setters(detail))
        self.assertNotIn("ui:ButtonStateBrushes.FocusCornerRadius", get_setters(nav))
        focus = named(nav, NAME, "FocusRing")
        self.assertEqual((focus.get("Margin"), focus.get("BorderThickness"), focus.get("IsHitTestVisible")), ("2", "1", "False"))
        slots = (APP / "Controls/ButtonStateBrushes.cs").read_text(encoding="utf-8")
        self.assertIn('new PropertyMetadata(new CornerRadius(5))', slots)

    def test_featured_primary_keeps_click_focus_and_measured_layout(self):
        required = (
            'if (token.IsCancellationRequested) return;',
            'if (verified != null) _ = StartAsync(verified.Version, false, token, verified.Queue);',
            'else if (playable) _ = PlayCardAsync(card, token);',
            'else Go(new(Card: card));',
            'primary.ClearValue(Control.BackgroundProperty);',
            'primary.ClearValue(Control.ForegroundProperty);',
            'AutomationProperties.SetAutomationId(primary, "CinemaHeroPrimary");',
            'primary.MinHeight = 42;',
            'primary.MinWidth = 142;',
            'primary.Padding = new Thickness(17, 9, 17, 9);',
            'primary.CornerRadius = new CornerRadius(10);',
            'labelPanel.Spacing = 10;',
            'primary.IsPressed || primary.FocusState != FocusState.Unfocused',
            'var primaryLabel = (TextBlock)labelPanel.Children[0];',
            'primaryLabel.SetBinding(TextBlock.ForegroundProperty, HeroForeground());',
            'primaryLabel.Text = text;',
            'labelPanel.Children[0] = PrimaryIcon(true);',
        )
        for source in required:
            self.assertIn(source, self.hero)
        style = named(self.xaml, KEY, "CinemaHeroPrimaryButtonStyle")
        self.assertFalse(any(s.get("Property") in ("Height", "Width", "MinHeight", "MinWidth", "IsEnabled", "IsTabStop")
                             for s in style))
        self.assertNotIn('primary.IsEnabled =', self.hero)


if __name__ == "__main__":
    unittest.main()
