"""Pin the narrow Cinema source selector row and focus treatment."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


APP = Path(__file__).resolve().parents[2] / "src/Fileway.App"
VIEW = ET.parse(APP / "Views/CinemaWindow.xaml").getroot()
CODE = (APP / "Views/CinemaWindow.xaml.cs").read_text(encoding="utf-8-sig")
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"
UI = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"


def by_attr(element, tag, name, value):
    return next(node for node in element.iter(UI + tag) if node.get(name) == value)


class CinemaRailSourceSelection(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = by_attr(VIEW, "ComboBox", X + "Name", "Sources")
        cls.rows = by_attr(VIEW, "Style", X + "Key", "CinemaDetailSeasonItemStyle")

    def test_only_container_style_customizes_the_original_source_control(self):
        self.assertEqual(self.source.attrib, {
            X + "Name": "Sources", "HorizontalAlignment": "Left", "SelectionChanged": "SourceChanged",
            "AutomationProperties.Name": "影视来源", "Background": "Transparent", "BorderThickness": "0",
            "FontSize": "14", "Padding": "14,4", "MinHeight": "36",
            "ItemContainerStyle": "{StaticResource CinemaDetailSeasonItemStyle}",
        })
        self.assertIn('if (session.Permissions.Admin) Sources.Items.Add("绿联影视库");', CODE)
        self.assertIn("Sources.IsEnabled = Sources.Items.Count > 1;", CODE)
        handler = CODE.split("void SourceChanged(", 1)[1].split("private void Go(", 1)[0]
        self.assertIn("_session.Permissions.Admin && Sources.SelectedIndex == 1", handler)
        self.assertIn("_page = new();", handler)
        self.assertIn("_ = RenderAsync();", handler)

    def test_ordinary_closed_pill_hidden_with_native_hc_role_preserved(self):
        resources = self.source.find(f"./{UI}ComboBox.Resources/{UI}ResourceDictionary/{UI}ResourceDictionary.ThemeDictionaries")
        self.assertIsNotNone(resources)
        normal, contrast = resources
        self.assertEqual(normal.get(X + "Key"), "Default")
        self.assertEqual(contrast.get(X + "Key"), "HighContrast")
        self.assertEqual(normal[0].get("Color"), "Transparent")
        self.assertEqual(contrast[0].get("ResourceKey"), "SystemControlHighlightListAccentLowBrush")
        for dictionary in normal, contrast:
            self.assertEqual(len(dictionary), 1)
            self.assertEqual(dictionary[0].get(X + "Key"), "ComboBoxItemPillFillBrush")

    def test_popup_selection_check_and_keyboard_focus_are_independent(self):
        for name in "Selected", "SelectedUnfocused", "SelectedPointerOver", "SelectedPressed":
            state = by_attr(self.rows, "VisualState", X + "Name", name)
            self.assertEqual(by_attr(state, "Setter", "Target", "CheckMark.Opacity").get("Value"), "1")
            self.assertIsNotNone(by_attr(state, "Setter", "Target", "Face.Background"))
        self.assertEqual(by_attr(self.rows, "FontIcon", X + "Name", "CheckMark").get("Grid.Column"), "1")
        self.assertEqual(by_attr(self.rows, "Grid", X + "Name", "Face").get("Control.IsTemplateFocusTarget"), "True")
        self.assertEqual(by_attr(self.rows, "Setter", "Property", "UseSystemFocusVisuals").get("Value"), "True")
        self.assertEqual(by_attr(self.rows, "Setter", "Property", "FocusVisualPrimaryThickness").get("Value"), "1")
        self.assertEqual(by_attr(self.rows, "Setter", "Property", "FocusVisualPrimaryBrush").get("Value"),
                         "{ThemeResource CinemaNavFocusBrush}")
        self.assertFalse(any(node.get(X + "Name") == "Pill" for node in self.rows.iter()))

    def test_shared_season_picker_still_uses_same_item_style(self):
        template = by_attr(VIEW, "DataTemplate", X + "Key", "CinemaDetailSeasonChooser")
        self.assertEqual(template.find(UI + "ComboBox").get("ItemContainerStyle"),
                         self.source.get("ItemContainerStyle"))
        self.assertEqual(template.find(UI + "ComboBox").get("MaxWidth"), "168")


if __name__ == "__main__":
    unittest.main()
