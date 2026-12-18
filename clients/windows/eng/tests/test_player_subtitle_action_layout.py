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


def action_axis(button, *resource_roots):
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
    root = unique(values["Template"].find("p:ControlTemplate", NS))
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

    def test_old_template_centering_is_detected_even_with_left_button_setter(self):
        # The old route supplied Left on the control but its presenter ignored it.
        self.remote.attrib.update(Style="{StaticResource FwTextIconButtonStyle}",
                                  HorizontalContentAlignment="Left", Height="40")
        self.assertNotEqual(self.axis(self.remote), self.axis(self.local))
        self.assertEqual(self.axis(self.remote).presenter, "Center")

    def test_emphasis_does_not_remove_remote_action_gating(self):
        self.assertEqual(self.remote.get("Background"), "Transparent")
        self.assertEqual(self.remote.get("BorderBrush"), "Transparent")
        self.assertNotEqual(self.local.get("BorderBrush"), self.remote.get("BorderBrush"))
        self.assertEqual(self.actions.get("Visibility"), "Collapsed")
        self.assertEqual(self.remote.get("Visibility"), "Collapsed")
        self.assertEqual(self.local.get("Click"), "AddSubtitle_Click")


if __name__ == "__main__":
    unittest.main()
