"""File browser choice paint contracts, not a native focus or screen test."""

from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"
XAML_NS = "{http://schemas.microsoft.com/winfx/2006/xaml}"
UI_NS = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
ROWS = {
    "SortBox": ("BrowserSortOption_Click", 6),
    "TypeFilterBox": ("TypeFilter_Click", 8),
    "ViewOptionsButton": (None, 9),
}


def element(root, typ, key, attribute="Key"):
    found = [n for n in root.iter(UI_NS + typ) if n.attrib.get(XAML_NS + attribute) == key]
    if len(found) != 1:
        raise AssertionError(f"Expected one {typ} {key}, found {len(found)}")
    return found[0]


def brush_map(dictionary):
    return {n.attrib[XAML_NS + "Key"]: n for n in dictionary if XAML_NS + "Key" in n.attrib}


def relative_luminance(color):
    def linear(c):
        v = c / 255
        return v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4

    values = [linear(int(color[i:i+2], 16)) for i in (3, 5, 7)]
    return sum(part * weight for part, weight in zip(values, (0.2126, 0.7152, 0.0722)))


def contrast(a, b):
    low, high = sorted((relative_luminance(a), relative_luminance(b)))
    return (high + 0.05) / (low + 0.05)


class ChoiceInteractionContracts(unittest.TestCase):

    def setUp(self):
        self.design = ET.parse(APP / "Styles" / "Design.xaml").getroot()

    def test_browser_only_changes_style_and_keeps_native_choice(self):
        page = ET.parse(APP / "MainPage.xaml").getroot()
        all_opted_in = []
        for key, (handler, count) in ROWS.items():
            entry = element(page, "DropDownButton", key, "Name")
            flyouts = list(entry.iter(UI_NS + "Flyout"))
            self.assertEqual([f.attrib["Placement"] for f in flyouts], ["BottomEdgeAlignedLeft"])
            items = list(entry.iter(UI_NS + "ToggleButton"))
            self.assertEqual(len(items), count)
            self.assertEqual(len({n.attrib["Tag"] for n in items}), count)
            for item in items:
                self.assertEqual(item.attrib["Style"], "{StaticResource FwBrowserMenuChoiceStyle}")
                self.assertTrue(item.attrib["Content"])
                if handler:
                    self.assertEqual(item.attrib["Click"], handler)
                else:
                    self.assertIn(item.attrib["Click"], ("ViewMode_Click", "IconSize_Click"))
            all_opted_in += items
        all_page_choices = [n for n in page.iter(UI_NS + "ToggleButton")
                            if n.attrib.get("Style") == "{StaticResource FwBrowserMenuChoiceStyle}"]
        self.assertEqual(all_page_choices, all_opted_in)

    def test_sort_keeps_all_eight_combinations_and_marks_both_groups(self):
        page = ET.parse(APP / "MainPage.xaml").getroot()
        sort = element(page, "DropDownButton", "SortBox", "Name")
        self.assertEqual(next(sort.iter(UI_NS + "Flyout")).get("Opening"), "BrowserSort_Opening")
        def tags(group):
            choices = element(sort, "StackPanel", group, "Name").findall(UI_NS + "ToggleButton")
            return [choice.get("Tag") for choice in choices]
        fields = tags("SortFields")
        directions = tags("SortDirections")
        self.assertEqual(fields, ["Name", "Type", "Size", "Modified"])
        self.assertEqual(directions, ["Ascending", "Descending"])
        self.assertEqual(len({(f, d) for f in fields for d in directions}), 8)
        source = (APP / "MainPage.FilePreview.cs").read_text(encoding="utf-8")
        refresh = source.split("private void RefreshBrowserSortChoices()", 1)[1].split("private void BrowserSortOption_Click", 1)[0]
        self.assertIn("SortFields.Children.OfType<ToggleButton>()", refresh)
        self.assertIn("SortDirections.Children.OfType<ToggleButton>()", refresh)
        self.assertIn("_browserPreferences.SortBy.ToString()", refresh)
        self.assertIn('_browserPreferences.Descending', refresh)
        click = source.split("private void BrowserSortOption_Click", 1)[1].split("\n    }", 1)[0]
        self.assertIn("var next = _browserPreferences;", click)
        self.assertIn('next = next with { Descending = key == "Descending" };', click)
        self.assertIn("Enum.TryParse<FileSortField>(key, out var field)", click)
        self.assertIn("next = next with { SortBy = field };", click)
        self.assertIn("ChangeBrowserPreferences(next);", click)
        self.assertIn("SortBox.Flyout?.Hide();", click)
        checked_label = element(page, "DataTemplate", "CheckedBrowserTypeLabel")
        self.assertEqual(list(checked_label.iter(UI_NS + "FontIcon")), [], "Filter check is already painted by the shared menu style")

    def test_selected_and_pressed_share_painter_without_hiding_text_or_touch_target(self):
        style = element(self.design, "Style", "FwBrowserMenuChoiceStyle")
        setters = {n.attrib["Property"]: n.attrib.get("Value") for n in style.findall(UI_NS + "Setter")}
        self.assertEqual(style.attrib["TargetType"], "ToggleButton")
        self.assertEqual(setters["MinHeight"], "34")
        self.assertEqual(setters["Padding"], "12,8")
        template = next(style.iter(UI_NS + "ControlTemplate"))
        self.assertEqual(template.attrib["TargetType"], "ToggleButton")
        group = element(template, "VisualStateGroup", "CommonStates", "Name")
        for state, role in {"PointerOver": "Hover", "Pressed": "Press", "Checked": "Chosen",
                            "CheckedPointerOver": "ChosenHover", "CheckedPressed": "ChosenPress"}.items():
            visual = element(group, "VisualState", state, "Name")
            paints = {n.attrib["Target"]: n.attrib["Value"] for n in visual.iter(UI_NS + "Setter")}
            self.assertEqual(paints["Row.Background"], "{ThemeResource FwMenu" + role + "Brush}")
        self.assertNotIn("SelectionFill", ET.tostring(template, encoding="unicode"))
        mark = element(template, "Path", "Mark", "Name")
        self.assertEqual(mark.attrib["Grid.Column"], "1")
        self.assertIn("Binding IsChecked", mark.attrib["Visibility"])
        self.assertEqual(mark.attrib["AutomationProperties.AccessibilityView"], "Raw")
        self.assertEqual(mark.attrib["IsHitTestVisible"], "False")

    def test_keyboard_has_one_thin_ring_and_high_contrast_remains_distinct(self):
        style = element(self.design, "Style", "FwBrowserMenuChoiceStyle")
        setters = {n.attrib["Property"]: n.attrib.get("Value") for n in style.findall(UI_NS + "Setter")}
        self.assertEqual(setters["UseSystemFocusVisuals"], "True")
        self.assertEqual(setters["FocusVisualSecondaryThickness"], "0")
        self.assertEqual(setters["FocusVisualPrimaryThickness"], "{ThemeResource FwMenuKeyboardFocusThickness}")
        self.assertEqual(element(style, "Grid", "Row", "Name").attrib["Control.IsTemplateFocusTarget"], "True")
        for theme, thickness in {"Default": "1", "Light": "1", "HighContrast": "2"}.items():
            colors = brush_map(element(self.design, "ResourceDictionary", theme))
            self.assertEqual(colors["FwMenuKeyboardFocusThickness"].text, thickness)
            if theme == "HighContrast":
                self.assertEqual(colors["FwMenuFocusBrush"].attrib["ResourceKey"], "SystemColorWindowTextColorBrush")
            else:
                self.assertFalse(colors["FwMenuFocusBrush"].attrib["Color"].endswith("FFFFFF"))

    def test_browser_card_palette_has_readable_states(self):
        for theme in ("Default", "Light"):
            shared = brush_map(element(self.design, "ResourceDictionary", theme))
            self.assertNotEqual(shared["FwMenuHoverBrush"].attrib["Color"], shared["FwMenuChosenBrush"].attrib["Color"])
            self.assertNotEqual(shared["FwMenuChosenHoverBrush"].attrib["Color"], shared["FwMenuChosenPressBrush"].attrib["Color"])
            for role in ("Hover", "Press", "Chosen", "ChosenHover", "ChosenPress"):
                match = shared[f"FwMenu{role}Brush"].attrib["Color"]
                self.assertGreaterEqual(contrast(shared["FwTextPrimaryBrush"].attrib["Color"], match), 4.5)
                self.assertGreaterEqual(contrast(shared["FwMenuFocusBrush"].attrib["Color"], match), 3.0)
            for role in ("Chosen", "ChosenHover", "ChosenPress"):
                self.assertGreaterEqual(contrast(shared["FwMenuMarkBrush"].attrib["Color"],
                                                 shared[f"FwMenu{role}Brush"].attrib["Color"]), 3.0)
        hc = brush_map(element(self.design, "ResourceDictionary", "HighContrast"))
        self.assertEqual(hc["FwMenuChosenBrush"].attrib["ResourceKey"], "SystemColorHighlightColorBrush")
        self.assertEqual(hc["FwMenuChosenTextBrush"].attrib["ResourceKey"], "SystemColorHighlightTextColorBrush")


if __name__ == "__main__":
    unittest.main()
