"""Cinema original downloads share the single-choice row, not playback admission."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
NS = {"ui": "http://schemas.microsoft.com/winfx/2006/xaml/presentation",
      "x": "http://schemas.microsoft.com/winfx/2006/xaml"}


def downloads():
    source = (VIEWS / "CinemaWindow.Downloads.cs").read_text(encoding="utf-8")
    return source.split("private async Task ChooseDownloadAsync(", 1)[1].split("private const string DownloadsRow", 1)[0]


class CinemaDownloadSingleSelection(unittest.TestCase):
    def test_only_single_title_uses_cinema_selection_resources(self):
        body = downloads()
        self.assertIn('var list = season == null\n                ? (ListView)((DataTemplate)Root.Resources["CinemaDetailSourceList"]).LoadContent()\n                : new ListView { SelectionMode = ListViewSelectionMode.Multiple };', body)
        self.assertIn("list.MaxHeight = 324;\n            list.MinWidth = 340;\n            list.MaxWidth = 510;", body)
        self.assertIn("List<FontIcon>? marks = season == null ? [] : null;", body)
        self.assertIn('if (marks != null)\n                {\n                    item.Style = (Style)Root.Resources["CinemaDetailSourceItemStyle"];', body)
        self.assertIn("var item = new ListViewItem { Content = fields, Tag = option };", body)
        self.assertNotIn("if (season != null) list.SelectAll();", body)
        self.assertIn("if (season == null) list.SelectedIndex = Math.Max(0, available.FindIndex(v => v.IsDefault));", body)
        self.assertIn('AutomationProperties.SetAutomationId(toggleAll, "CinemaDownloadSelectAll");', body)
        self.assertIn("list.SelectedItems.Clear();", body)

    def test_mark_is_decorative_and_high_contrast_keeps_system_selection_fill(self):
        body = downloads()
        self.assertIn("Width = new GridLength(18)", body)
        self.assertIn("Grid.SetColumn(mark, 1);", body)
        self.assertIn("AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);", body)
        self.assertIn('AutomationProperties.SetName(item, facts.Length == 0 ? rowTitle : rowTitle + " · " + facts);', body)
        self.assertIn("marks[i].Opacity = i == list.SelectedIndex ? 1 : 0;", body)
        self.assertIn("list.SelectionChanged += (_, _) => Update();", body)
        xaml = ET.parse(VIEWS / "CinemaWindow.xaml").getroot()
        list_ = xaml.find('.//ui:DataTemplate[@x:Key="CinemaDetailSourceList"]/ui:ListView', NS)
        self.assertEqual(list_.get("SelectionMode"), "Single")
        self.assertIsNone(list_.get("SingleSelectionFollowsFocus"))
        hc = list_.find('.//ui:ResourceDictionary[@x:Key="HighContrast"]', NS)
        self.assertIsNone(hc.find('./ui:SolidColorBrush[@x:Key="ListViewItemBackgroundSelected"]', NS))
        presenter = xaml.find('.//ui:Style[@x:Key="CinemaDetailSourceItemStyle"]//ui:ListViewItemPresenter', NS)
        self.assertEqual(presenter.get("SelectionIndicatorVisualEnabled"), "False")
        self.assertEqual(presenter.get("FocusVisualPrimaryThickness"), "1")

    def test_real_version_tags_and_cancellation_gate_folder_and_download(self):
        body = downloads()
        gates = [
            "available.RemoveAll(version =>",
            "if (service.OriginalChoice(version) == CinemaOriginalChoice.CanSelect) return false;",
            "if (available.Count == 0)",
            "list.SelectedItems.Cast<ListViewItem>().Select(x => (CinemaVersion)x.Tag).ToArray()",
            "dialog.IsPrimaryButtonEnabled = chosen.Length != 0;",
            "if (await dialog.ShowAsync().AsTask(token) != ContentDialogResult.Primary || token.IsCancellationRequested) return;",
            "if (selection.Length == 0) return;",
            "if (!CanDownload || selection.Any(version => service.OriginalChoice(version) != CinemaOriginalChoice.CanSelect))",
            "await picker.PickSingleFolderAsync().AsTask(token)",
            "if (folder == null || token.IsCancellationRequested) return;",
            "if (paths.Any(path => File.Exists(path) || Directory.Exists(path)))",
            "if (await confirm.ShowAsync().AsTask(token) != ContentDialogResult.Primary || token.IsCancellationRequested) return;",
            "_ = DownloadBatchAsync(service, selection, paths, key, card.Title, season?.Label);",
        ]
        indexes = [body.index(gate) for gate in gates]
        self.assertEqual(indexes, sorted(indexes))


if __name__ == "__main__":
    unittest.main()
