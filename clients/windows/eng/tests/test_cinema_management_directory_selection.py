"""Local directory-list selection source contract, not a WinUI screenshot or input test."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
PRESENTATION = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
XAML_KEY = "{http://schemas.microsoft.com/winfx/2006/xaml}Key"


class CinemaManagementDirectorySelectionTests(unittest.TestCase):
    def test_directory_picker_is_the_only_consumer_and_keeps_actions(self):
        all_management = (VIEWS / "CinemaWindow.Management.cs").read_text(encoding="utf-8")
        entry = '((DataTemplate)Root.Resources["CinemaManagementDirectoryList"]).LoadContent()'
        self.assertEqual(all_management.count(entry), 1)
        start = all_management.index("    private async Task<RemoteResourceRef?> ChooseCinemaDirectoryAsync")
        end = all_management.index("    private async Task<string> AssignSeriesAsync", start)
        picker = all_management[start:end]
        self.assertIn(entry, picker)
        self.assertIn('AutomationProperties.SetName(list, "当前账号的子目录");', picker)
        self.assertIn("list.Items.Add(row.Resource.DisplayName)", picker)
        self.assertIn("dialog.IsSecondaryButtonEnabled = list.SelectedIndex >= 0;", picker)
        self.assertIn("dialog.IsPrimaryButtonEnabled = list.SelectedIndex < 0;", picker)
        self.assertIn("trail.Push(page.Items[list.SelectedIndex].Resource);", picker)
        self.assertIn("if (choice == ContentDialogResult.Primary) return page.Directory;", picker)

    def test_only_native_selection_indicator_is_suppressed_and_system_hc_remains_inherited(self):
        xml = ET.parse(VIEWS / "CinemaWindow.xaml")
        entries = {e.get(XAML_KEY): e for e in xml.findall(f".//{PRESENTATION}DataTemplate")}
        self.assertIn("CinemaManagementDirectoryList", entries)
        template = entries["CinemaManagementDirectoryList"]
        listview, = template
        self.assertEqual(listview.tag, f"{PRESENTATION}ListView")
        self.assertEqual(listview.attrib, {"MaxHeight": "256", "SelectionMode": "Single"})
        themes, = template.findall(f".//{PRESENTATION}ResourceDictionary.ThemeDictionaries")
        dictionaries = {d.get(XAML_KEY): {r.get(XAML_KEY): r for r in d} for d in themes}
        self.assertEqual(dictionaries.keys(), {"Default", "HighContrast"})
        selection = "ListViewItemSelectionIndicatorVisualEnabled"
        for values in dictionaries.values():
            self.assertEqual(values[selection].text, "False")
        self.assertEqual(set(dictionaries["HighContrast"]), {selection})
        ordinary = dictionaries["Default"]
        self.assertEqual(ordinary["ListViewItemCornerRadius"].text, "7")
        source_list, = entries["CinemaDetailSourceList"]
        old_theme, = source_list.findall(f".//{PRESENTATION}ResourceDictionary.ThemeDictionaries")
        old_default = {r.get(XAML_KEY): r for d in old_theme if d.get(XAML_KEY) == "Default" for r in d}
        for state in ("", "PointerOver", "Pressed"):
            key = "ListViewItemBackgroundSelected" + state
            self.assertEqual(ordinary[key].attrib["Color"], old_default[key].attrib["Color"])
        self.assertFalse(any("Focus" in key or "Border" in key for key in ordinary))


if __name__ == "__main__":
    unittest.main()
