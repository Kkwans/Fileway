"""Playback source selection should have one row presentation across cinema entry points."""
from pathlib import Path
from xml.etree import ElementTree as ET
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
NS = {"ui": "http://schemas.microsoft.com/winfx/2006/xaml/presentation",
      "x": "http://schemas.microsoft.com/winfx/2006/xaml"}
KEY = "{"+NS["x"]+"}Key"


def portal():
    source = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
    return source.split("private async Task PlayCardAsync(", 1)[1].split("private async Task StartAsync(", 1)[0]


class CinemaSourceSelection(unittest.TestCase):
    def test_home_and_details_load_same_row_template_but_keep_original_dialog_shells(self):
        picker = portal()
        self.assertIn('var list = (ListView)((DataTemplate)Root.Resources["CinemaDetailSourceList"]).LoadContent();', picker)
        self.assertNotIn("new ListView {", picker)
        self.assertNotIn("if (cinemaDetail)", picker)
        self.assertIn('item.Style = (Style)Root.Resources["CinemaDetailSourceItemStyle"];', picker)
        self.assertIn('? (ContentDialog)((DataTemplate)Root.Resources["CinemaDetailSourceDialog"]).LoadContent()', picker)
        self.assertIn(': new ContentDialog { RequestedTheme = ElementTheme.Dark };', picker)
        self.assertIn("AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);", picker)
        self.assertIn('option.DisplayName + " · " + facts : option.DisplayName', picker)
        self.assertIn("if (!cinemaDetail && resumeText is not null) AutomationProperties.SetHelpText(item, resumeText);", picker)

    def test_selection_and_keyboard_focus_stay_independent_resources(self):
        root = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
        items = root.find(f'.//ui:Style[@x:Key="CinemaDetailSourceItemStyle"]', NS)
        self.assertEqual(items.get(KEY), "CinemaDetailSourceItemStyle")
        presenter = items.find(".//ui:ListViewItemPresenter", NS)
        self.assertEqual(presenter.get("SelectionIndicatorVisualEnabled"), "False")
        self.assertEqual(presenter.get("SelectionCheckMarkVisualEnabled"), "False")
        self.assertEqual(presenter.get("SelectedBackground"), "{ThemeResource ListViewItemBackgroundSelected}")
        self.assertEqual(presenter.get("FocusVisualPrimaryThickness"), "1")
        source = root.find(f'.//ui:DataTemplate[@x:Key="CinemaDetailSourceList"]/ui:ListView', NS)
        self.assertEqual(source.get("SelectionMode"), "Single")
        # Do not change the platform's existing keyboard follow-selection behavior.
        self.assertIsNone(source.get("SingleSelectionFollowsFocus"))
        self.assertIn("marks[i].Opacity = i == list.SelectedIndex ? 1 : 0;", portal())

    def test_playback_uses_existing_index_order_and_cancellation_not_the_visual_mark(self):
        picker = portal()
        resume = picker.index("v.Id == card.ContinueVersion?.Id")
        default = picker.index("v.IsDefault")
        fallback = picker.index('selected < 0 ? options.FindIndex(v => v.Availability == "available")')
        self.assertLess(resume, default)
        self.assertLess(default, fallback)
        self.assertIn("IsEnabled = option.Availability == \"available\"", picker)
        self.assertIn("await dialog.ShowAsync().AsTask(token)", picker)
        self.assertIn("result != ContentDialogResult.None && list.SelectedIndex >= 0", picker)
        self.assertIn("version = options[list.SelectedIndex];", picker)
        self.assertIn("if (version.Id == card.ContinueVersion?.Id) version = card.ContinueVersion;", picker)
        self.assertIn("if (version is not null && CanPreparePlayback(version.Item.Scope, token))", picker)


if __name__ == "__main__":
    unittest.main()
