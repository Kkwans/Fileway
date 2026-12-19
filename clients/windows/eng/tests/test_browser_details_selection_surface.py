"""File browser row selection scope; native theme/focus remains untested."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"
N = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
KEY = "ListViewItemSelectionIndicatorVisualEnabled"


class BrowserDetailsSelectionSurfaceTests(unittest.TestCase):
    def setUp(self):
        self.tree = ET.parse(APP / "MainPage.xaml")
        self.rows = next(n for n in self.tree.iter() if n.get(X + "Name") == "FileList")
        dictionary = self.rows.find(N + "ListView.Resources").find(N + "ResourceDictionary")
        self.themes = dict((n.get(X + "Key"), n) for n in dictionary.find(N + "ResourceDictionary.ThemeDictionaries"))

    def test_only_this_list_suppresses_the_system_indicator_in_normal_themes(self):
        for theme in ("Default", "Light"):
            token = next((n for n in self.themes[theme] if n.get(X + "Key") == KEY), None)
            self.assertIsNotNone(token, "Default WinUI side indicator is not disabled here")
            self.assertEqual((token.tag, token.text), (X + "Boolean", "False"))
        self.assertEqual(sum(n.get(X + "Key") == KEY for n in self.tree.iter()), 2)

    def test_selection_surfaces_and_high_contrast_keep_their_semantics(self):
        high = {n.get(X + "Key"): n for n in self.themes["HighContrast"]}
        self.assertNotIn(KEY, high)
        self.assertEqual(high["ListViewItemBackgroundSelected"].get("ResourceKey"), "SystemColorHighlightColorBrush")
        for theme in ("Default", "Light"):
            colors = [n.get("Color") for n in self.themes[theme] if n.get(X + "Key", "").startswith("ListViewItemBackgroundSelected")]
            self.assertEqual(len(set(colors)), 3)
        self.assertEqual(self.rows.get("SelectionMode"), "Extended")
        self.assertIn("BrowserListItemStyle", self.rows.get("ItemContainerStyle"))
        self.assertEqual(self.rows.get("SelectionChanged"), "FileList_SelectionChanged")
        self.assertEqual(self.rows.get("KeyDown"), "FileList_KeyDown")
        self.assertEqual(self.rows.get("CanDragItems"), "True")


if __name__ == "__main__":
    unittest.main()
