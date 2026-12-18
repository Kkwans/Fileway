"""Offline regression for the WinUI subtitle action source, without a desktop."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET


APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"
PICKER = APP / "Controls" / "Playback" / "ScreenboxTrackPicker.xaml"
DESIGN = APP / "Styles" / "Design.xaml"
XAML = "http://schemas.microsoft.com/winfx/2006/xaml"
PICKER_CODE = PICKER.with_suffix(".xaml.cs")
NS = {"p": "http://schemas.microsoft.com/winfx/2006/xaml/presentation", "ui": "using:Fileway.App.Controls"}


def unique(elements):
    result, = tuple(elements)
    return result


def named(root, path, value):
    return unique(node for node in root.findall(path, NS) if node.get(f"{{{XAML}}}Name") == value)


def horizontal_edges(value):
    parts = [float(part) for part in value.split(",")]
    if len(parts) in (1, 2):
        return parts[0], parts[0]
    if len(parts) == 4:
        return parts[0], parts[2]
    raise ValueError(f"Unsupported WinUI inset: {value}")


@dataclass(frozen=True)
class ActionAxis:
    presenter: str
    button: str
    icon_left: float
    label_left: float
    height: float


def resolve_action_template(button, *resource_roots):
    """Resolve the production style and presenter, not just the button setter."""
    def resolve(element, attribute, seen=frozenset()):
        reference = element.get(attribute)
        if not reference:
            return {}
        match = re.fullmatch(r"\{StaticResource ([\w.-]+)\}", reference)
        if match is None or (key := match.group(1)) in seen:
            raise ValueError(f"Invalid or recursive style reference: {reference}")
        style = unique(s for root in resource_roots for s in root.findall(".//p:Style", NS)
                       if s.get(f"{{{XAML}}}Key") == key)
        if style.get("TargetType") != "Button":
            raise ValueError("Subtitle action style targets a different control")
        setters = resolve(style, "BasedOn", seen | {key})
        setters.update({s.attrib["Property"]: s.get("Value") if "Value" in s.attrib else unique(s)
                        for s in style.findall("p:Setter", NS)})
        return setters

    values = resolve(button, "Style") | button.attrib
    template = values["Template"]
    root = template if template.tag == f"{{{NS['p']}}}ControlTemplate" else template.find("p:ControlTemplate", NS)
    if root is None:
        raise ValueError("Button ControlTemplate missing")
    return values, root


def action_axis(button, *resource_roots):
    values, root = resolve_action_template(button, *resource_roots)
    presenter = unique(root.findall(".//p:ContentPresenter", NS))

    def effective(element, prop, fallback):
        value = element.get(prop, fallback)
        match = re.fullmatch(r"\{TemplateBinding (\w+)\}", value)
        return values[match.group(1)] if match else value

    panel = button.find("p:StackPanel", NS)
    glyph = panel.find("ui:LucideIcon", NS)
    label = panel.find("p:TextBlock", NS)
    if panel.get("Orientation") != "Horizontal" or list(panel) != [glyph, label]:
        raise ValueError("Action icon and label no longer share a horizontal row")
    # These are source-space coordinates rather than measured or optical pixels.
    glyph_margin_left, glyph_margin_right = horizontal_edges(glyph.get("Margin", "0"))
    icon_left = glyph_margin_left + sum(horizontal_edges(value)[0] for value in (
        effective(root, "BorderThickness", "0"), effective(presenter, "Padding", "0"),
        button.get("Margin", "0"), panel.get("Margin", "0"),
    ))
    label_left = (icon_left + float(glyph.attrib["Width"]) + glyph_margin_right
                  + float(panel.get("Spacing", "0")) + horizontal_edges(label.get("Margin", "0"))[0])
    return ActionAxis(effective(presenter, "HorizontalAlignment", "Stretch"),
                      values.get("HorizontalAlignment", "Stretch"),
                      icon_left, label_left, float(values["Height"]))


class SubtitleActionLayoutContract(unittest.TestCase):
    def setUp(self):
        self.picker = ET.parse(PICKER).getroot()
        self.design = ET.parse(DESIGN).getroot()
        self.actions = named(self.picker, ".//p:Grid", "SubtitleActions")
        self.local = named(self.actions, "p:Button", "AddSubtitleButton")
        self.remote = named(self.actions, "p:Button", "RemoteSubtitleButton")

    def axis(self, action):
        return action_axis(action, self.picker, self.design)

    def test_both_icon_and_label_axes_match_after_template_binding(self):
        local, remote = self.axis(self.local), self.axis(self.remote)
        self.assertEqual(local.presenter, "Left")
        self.assertEqual(local.button, "Stretch")
        self.assertLess(local.icon_left, local.label_left)
        self.assertGreaterEqual(local.height, 40)
        self.assertEqual(local, remote)

    def test_centering_regression_detected_even_when_left_setter_is_unchanged(self):
        # Isolate the deliberately broken template in memory. Improving a
        # separate global style must not make this negative check fail.
        resources = ET.Element(f"{{{NS['p']}}}ResourceDictionary")
        _, prod_template = resolve_action_template(self.remote, self.picker, self.design)
        isolated_template = ET.fromstring(ET.tostring(prod_template))
        unique(isolated_template.findall(".//p:ContentPresenter", NS)).set("HorizontalAlignment", "Center")
        style = ET.SubElement(resources, f"{{{NS['p']}}}Style", {
            f"{{{XAML}}}Key": "CenteredRegression", "BasedOn": self.remote.attrib["Style"], "TargetType": "Button"
        })
        setter = ET.SubElement(style, f"{{{NS['p']}}}Setter", {"Property": "Template"})
        ET.SubElement(setter, f"{{{NS['p']}}}Setter.Value").append(isolated_template)
        self.remote.set("Style", "{StaticResource CenteredRegression}")
        self.assertEqual(self.axis(self.local).presenter, "Left")
        broken = action_axis(self.remote, resources, self.picker, self.design)
        self.assertEqual(broken.presenter, "Center")
        self.assertNotEqual(broken, self.axis(self.local))

    def test_keyboard_focus_visuals_are_separate_from_placement_and_press_states(self):
        for action in (self.local, self.remote):
            with self.subTest(action=action.get("AutomationProperties.Name")):
                values, root = resolve_action_template(action, self.picker, self.design)
                self.assertEqual(values["UseSystemFocusVisuals"], "False")
                group = named(root, ".//p:VisualStateGroup", "FocusStates")
                focus = named(group, "p:VisualState", "Focused")
                named(group, "p:VisualState", "PointerFocused")
                visible = {anim.get("Storyboard.TargetName") for anim in
                           focus.findall(".//p:ObjectAnimationUsingKeyFrames", NS)
                           if anim.get("Storyboard.TargetProperty") == "Visibility" and
                           anim.find("p:DiscreteObjectKeyFrame", NS).get("Value") == "Visible"}
                self.assertTrue(visible)
                for target in visible:
                    border = named(root, ".//p:Border", target)
                    self.assertEqual(border.get("Visibility"), "Collapsed")
                    self.assertEqual(border.get("IsHitTestVisible"), "False")
                    self.assertGreater(min(horizontal_edges(border.attrib["BorderThickness"])), 0)
                    self.assertTrue(border.attrib["BorderBrush"].startswith("{ThemeResource "))

    def test_emphasis_does_not_remove_remote_action_gating(self):
        self.assertEqual(self.remote.get("Background"), "Transparent")
        self.assertEqual(self.remote.get("BorderBrush"), "Transparent")
        self.assertNotEqual(self.local.get("BorderBrush"), self.remote.get("BorderBrush"))
        self.assertEqual(self.actions.get("Visibility"), "Collapsed")
        self.assertEqual(self.remote.get("Visibility"), "Collapsed")
        self.assertEqual(self.local.get("Click"), "AddSubtitle_Click")


class TrackSelectionAppearanceContract(unittest.TestCase):
    """Scoped source and color checks; these do not execute a WinUI template."""

    def setUp(self):
        self.root = ET.parse(PICKER).getroot()
        self.tracks = named(self.root, ".//p:ListView", "Tracks")
        self.resources = unique(self.tracks.findall("p:ListView.Resources/p:ResourceDictionary", NS))
        self.themes = {
            node.attrib[f"{{{XAML}}}Key"]: {
                item.attrib[f"{{{XAML}}}Key"]: item for item in node
            } for node in self.resources.findall("p:ResourceDictionary.ThemeDictionaries/p:ResourceDictionary", NS)
        }
        self.code = PICKER_CODE.read_text(encoding="utf-8-sig")

    def test_centered_marker_and_fill_are_local_not_a_selector_template(self):
        self.assertEqual(set(self.themes), {"Default", "Light", "HighContrast"})
        for key in ("Default", "Light"):
            self.assertEqual(self.themes[key]["ListViewItemSelectionIndicatorVisualEnabled"].text, "False")
            self.assertEqual(self.themes[key]["TrackSelectionGlyphOpacity"].text, "1")
        self.assertEqual(self.tracks.get("SelectionMode"), "Single")
        self.assertEqual(self.tracks.get("SingleSelectionFollowsFocus"), "False")
        self.assertEqual(self.tracks.get("SelectionChanged"), "Tracks_SelectionChanged")
        self.assertEqual(len(self.root.findall(".//p:ListView.Resources", NS)), 1)
        self.assertIsNone(self.resources.find(".//p:ControlTemplate", NS))
        for theme in self.themes.values():
            self.assertFalse(any("Focus" in key or "Border" in key for key in theme))

    def test_high_contrast_keeps_platform_indicator_highlight_and_focus(self):
        high = self.themes["HighContrast"]
        self.assertEqual(high["ListViewItemSelectionIndicatorVisualEnabled"].text, "True")
        self.assertEqual(high["TrackSelectionGlyphOpacity"].text, "0")
        self.assertEqual(high["TrackSelectionGlyphBrush"].get("ResourceKey"), "SystemColorHighlightTextColorBrush")
        for key in ("Selected", "SelectedPointerOver", "SelectedPressed"):
            self.assertEqual(high["ListViewItemBackground" + key].get("ResourceKey"), "SystemColorHighlightColorBrush")

    def test_trailing_marker_follows_native_selection_and_reserves_one_fixed_slot(self):
        self.assertIn('Width = new GridLength(16)', self.code)
        self.assertIn('ColumnSpacing = 8', self.code)
        self.assertIn('Grid.SetColumn(mark, 1)', self.code)
        self.assertIn('Path = new PropertyPath(nameof(ListViewItem.IsSelected))', self.code)
        self.assertIn('Mode = BindingMode.OneWay', self.code)
        self.assertIn('Converter = new FwBoolToVisibilityConverter()', self.code)
        self.assertIn('AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw)', self.code)
        self.assertRegex(self.code, r"IsHitTestVisible = false,\s+IsTabStop = false")
        self.assertIn('Tracks.SelectedItem = _confirmed', self.code)
        self.assertEqual(self.code.count('TextTrimming = TextTrimming.CharacterEllipsis'), 2)

    def test_track_metadata_style_is_local_and_leaves_platform_foreground_alone(self):
        key = f"{{{XAML}}}Key"
        style = unique(node for node in self.resources.findall("p:Style", NS)
                       if node.get(key) == "TrackMetadataStyle")
        self.assertEqual(style.get("TargetType"), "TextBlock")
        self.assertEqual([setter.attrib for setter in style.findall("p:Setter", NS)],
                         [{"Property": "Opacity", "Value": "{ThemeResource TrackMetadataOpacity}"}])
        self.assertEqual([float(self.themes[theme]["TrackMetadataOpacity"].text)
                          for theme in ("Default", "Light", "HighContrast")], [.7, .7, 1.])
        detail = re.search(r"new TextBlock\s*\{(?P<detail>[^{}]*\bText = detail,[^{}]*)\}", self.code)
        self.assertIsNotNone(detail)
        self.assertIn('Style = (Style)Tracks.Resources["TrackMetadataStyle"]', detail["detail"])
        for property_name in ("Foreground", "Opacity", "HighContrastAdjustment"):
            self.assertNotIn(property_name, detail["detail"])

    @staticmethod
    def _over(front, back):
        opacity, *rgb = front
        return tuple(opacity * a + (1 - opacity) * b for a, b in zip(rgb, back))

    @staticmethod
    def _contrast(a, b):
        def luminance(rgb):
            def linear(ch):
                return ch / 12.92 if ch <= 0.04045 else ((ch + .055) / 1.055) ** 2.4
            return sum(linear(ch) * k for ch, k in zip(rgb, (.2126, .7152, .0722)))

        values = sorted((luminance(a), luminance(b)))
        return (values[1] + .05) / (values[0] + .05)

    def test_contrast_theme_metadata_keeps_the_system_selected_and_window_text_pairs(self):
        # sRGB model of Windows 11's four built-in contrast palettes. Each sample
        # supplies Highlight, HighlightText, Window, ButtonText and WindowText
        # (RGB255). WinUI's selected presenter supplies HighlightText while
        # its unselected ListViewItem style uses ButtonText; also check the
        # system fallback foreground (WindowText). Runtime inheritance and
        # actual rendered glyphs remain outside this model.
        themes = {
            "hc1": ((161, 191, 222), (33, 45, 59), (45, 50, 54), (182, 246, 240), (255, 255, 255)),
            "hc2": ((214, 180, 253), (43, 43, 43), (0, 0, 0), (255, 238, 50), (255, 255, 255)),
            "hcblack": ((142, 227, 240), (38, 59, 80), (32, 32, 32), (255, 255, 255), (255, 255, 255)),
            "hcwhite": ((144, 57, 9), (255, 245, 227), (255, 250, 239), (32, 32, 32), (61, 61, 61)),
        }

        def unit(rgb):
            return tuple(channel / 255 for channel in rgb)

        hc_opacity = float(self.themes["HighContrast"]["TrackMetadataOpacity"].text)
        normal_opacity = float(self.themes["Default"]["TrackMetadataOpacity"].text)
        for theme, (highlight, highlight_ink, window, button_ink, window_ink) in themes.items():
            for state, background, foreground in (("selected", highlight, highlight_ink),
                                                  ("unselected", window, button_ink),
                                                  ("window text fallback", window, window_ink)):
                with self.subTest(theme=theme, state=state):
                    back, ink = unit(background), unit(foreground)
                    self.assertAlmostEqual(self._contrast(self._over((hc_opacity, *ink), back), back),
                                           self._contrast(ink, back))
                    self.assertGreaterEqual(self._contrast(self._over((hc_opacity, *ink), back), back), 4.5)
                    if state == "selected" or (state == "window text fallback" and theme == "hcwhite"):
                        self.assertLess(self._contrast(self._over((normal_opacity, *ink), back), back), 4.5)

    def test_normal_theme_marker_and_dimmed_metadata_have_contrast_on_fill(self):
        def argb(value):
            if not re.fullmatch(r"#[A-Fa-f0-9]{8}", value):
                raise ValueError("Expected an ARGB color")
            return tuple(int(value[i:i+2], 16) / 255 for i in (1, 3, 5, 7))

        # Explicit panel fills make contrast independent of the acrylic underlay.
        # These are the pinned WinUI default foregrounds; runtime theme lookup is
        # deliberately outside this source check. Metadata opacity is part of the row.
        for key, foreground in (("Default", "#FFFFFFFF"), ("Light", "#E4000000")):
            theme = self.themes[key]
            dim = float(theme["TrackMetadataOpacity"].text)
            alpha, *ink = argb(foreground)
            backgrounds = ("Selected", "SelectedPointerOver", "SelectedPressed")
            for state in backgrounds:
                with self.subTest(theme=key, state=state):
                    fill_alpha, *fill = argb(theme["ListViewItemBackground" + state].attrib["Color"])
                    self.assertEqual(fill_alpha, 1)
                    self.assertGreaterEqual(
                        self._contrast(self._over(argb(theme["TrackSelectionGlyphBrush"].attrib["Color"]), fill), fill), 3)
                    self.assertGreaterEqual(self._contrast(self._over((alpha * dim, *ink), fill), fill), 4.5)


if __name__ == "__main__":
    unittest.main()
