"""Layout and interaction-source guards; does not exercise native WinUI rendering."""
from pathlib import Path
import re
import unittest
from xml.etree import ElementTree as ET

HERE = Path(__file__).resolve()
APP = HERE.parents[2] / "src" / "Fileway.App"
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"
N = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"


class MainWorkspacePresentationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tree = ET.parse(APP / "MainPage.xaml")
        cls.cs = (APP / "MainPage.BrowserShell.cs").read_text(encoding="utf8")
        cls.main = (APP / "MainPage.xaml.cs").read_text(encoding="utf8")

    def node(self, name):
        return next(n for n in self.tree.iter() if n.get(X + "Name") == name)

    def test_header_and_recycled_rows_share_one_page_instance_and_widths(self):
        holder = next((n for n in self.tree.iter() if n.get(X + "Key") == "BrowserDetailsColumns"), None)
        self.assertIsNotNone(holder, "Header/list rows have no shared page-scoped geometry")
        self.assertEqual(holder.tag.rsplit("}", 1)[-1], "BrowserDetailsLayout")
        header = self.node("ListHeader")
        row = self.node("FileList").find(N + "ListView.ItemTemplate").find(N + "DataTemplate").find(N + "Grid")
        self.assertEqual([n.get("Width") for n in header.find(N + "Grid.ColumnDefinitions")],
                         [n.get("Width") for n in row.find(N + "Grid.ColumnDefinitions")])
        self.assertEqual(header.get("Padding").split(",")[0], row.get("Padding").split(",")[0])
        for idx in ("2", "3", "4"):
            h = next(n for n in header.findall(N + "TextBlock") if n.get("Grid.Column") == idx)
            r = next(n for n in row.findall(N + "TextBlock") if n.get("Grid.Column") == idx)
            for prop in ("Margin", "TextAlignment", "Visibility"):
                self.assertEqual(h.get(prop), r.get(prop))
        self.assertIn("INotifyPropertyChanged", self.cs)
        self.assertIn("PropertyChanged?.Invoke(this", self.cs)

    def test_narrow_and_standard_mode_keep_metadata_visible_without_more_tabbing(self):
        row = self.node("FileList").find(N + "ListView.ItemTemplate").find(N + "DataTemplate").find(N + "Grid")
        identity = next((n for n in row.findall(N + "StackPanel") if n.get("Grid.Column") == "1"), None)
        self.assertIsNotNone(identity, "No visible inline metadata mode for narrow details")
        texts = identity.findall(N + "TextBlock")
        self.assertEqual(texts[0].get("Text"), "{x:Bind Name}")
        self.assertEqual(texts[1].get("Text"), "{x:Bind Kind, Mode=OneWay}")
        self.assertIn("InlineKindVisibility", texts[1].get("Visibility"))
        self.assertEqual(texts[2].get("Text"), "{x:Bind Metadata, Mode=OneWay}")
        self.assertIn("SummaryVisibility", texts[2].get("Visibility"))
        self.assertEqual(texts[2].get("MaxLines"), "2")
        for text in texts:
            self.assertIsNone(text.get("IsTabStop"))
        control = self.node("FileList")
        self.assertEqual(control.get("SelectionMode"), "Extended")
        self.assertEqual(control.get("DoubleTapped"), "FileList_DoubleTapped")
        self.assertEqual(control.get("KeyDown"), "FileList_KeyDown")
        self.assertEqual(self.node("SortBox").get("AutomationProperties.Name"), "文件排序")
        self.assertIn("ChangeBrowserPreferences(_browserPreferences with { SortBy = field, Descending = descending });", self.main)

    def test_name_space_never_traded_away_at_responsive_boundaries(self):
        def pair(name):
            source = re.search(r"double " + name + r"ColumnWidth\(double scale\) => (\d+) \+ (\d+) \* scale", self.cs)
            self.assertIsNotNone(source, f"{name} column still has no adaptive width rule")
            return tuple(map(int, source.groups()))
        kind, size, date = map(pair, ("Kind", "Size", "Modified"))
        model = re.search(r"var nameFloor = (\d+) \+ (\d+) \* \(scale - 1\);", self.cs)
        name, grow = map(int, model.groups())
        for scale in (1, 1.25, 1.5, 2, 2.25):
            cols = [gap + factor * scale for gap, factor in (kind, size, date)]
            name_floor = name + grow * (scale - 1)
            normal_cut = 32 + 44 + name_floor + sum(cols[1:])
            wide_cut = normal_cut + cols[0]
            for viewport in (438, 448, 582, 712, 800, 1120, normal_cut - 1, normal_cut, wide_cut - 1, wide_cut):
                fixed = 0 if viewport < normal_cut else sum(cols[1:]) if viewport < wide_cut else sum(cols)
                name_width = viewport - 32 - 44 - fixed
                self.assertGreaterEqual(name_width, name_floor, (scale, viewport))
        self.assertIn("withDetails + KindColumnWidth(scale)", self.cs)
        self.assertIn("viewportWidth >= withDetails ? 1", self.cs)

    def test_measured_scroll_presenter_controls_header_right_axis(self):
        self.assertIn("_fileListViewport?.ActualWidth", self.cs)
        self.assertIn("presenter.SizeChanged += FileListViewport_SizeChanged;", self.cs)
        self.assertIn("_fileListViewport.SizeChanged -= FileListViewport_SizeChanged;", self.cs)
        self.assertIn("FileList.ActualWidth - width", self.cs)
        self.assertIn("DetachFileListViewport();", self.main)
        self.assertIn("_fileListViewportListening = false;", self.cs)
        self.assertIn("args.PreviousSize.Width != args.NewSize.Width", self.cs)
        self.assertIn("UpdateBrowserDetailsLayout();", self.main.split("private void FilesArea_SizeChanged", 1)[1].split("private void ApplyTheme", 1)[0])
        self.assertIn("UpdateBrowserDetailsLayout();", self.main.split("private void BrowserTextScaleChanged", 1)[1].split("private void UpdateGridMetrics", 1)[0])

    def test_empty_loading_and_grid_modes_do_not_leave_a_floating_table_header(self):
        self.assertIn("if (FileList.Visibility != Visibility.Visible)", self.cs)
        self.assertIn("_rows.Count > 0 && !LoadingRing.IsActive && layout.DetailVisibility", self.cs)
        self.assertIn("UpdateBrowserDetailsLayout();", self.main.split("private void SetLoading(", 1)[1].split("private void Authentication_Changed", 1)[0])
        self.assertIn("UpdateBrowserDetailsLayout();", self.main.split("private void UpdateBrowserEmptyState()", 1)[1].split("private void SetLanguage", 1)[0])
        self.assertEqual(self.node("EmptyState").get("Grid.RowSpan"), "2")
        self.assertEqual(self.node("LoadingRing").get("Grid.RowSpan"), "2")

    def test_path_search_and_wrapped_commands_have_a_consistent_axis(self):
        path = self.node("PathLocationHost")
        search = self.node("BrowserSearchButton")
        self.assertEqual(path.get("Height"), search.get("Height"))
        self.assertEqual(path.get("CornerRadius"), search.get("CornerRadius"))
        self.assertEqual(self.node("EditPathButton").get("HorizontalAlignment"), "Right")
        self.assertIn("EditPathButton.Width - EditPathButton.Margin.Left", self.cs)
        action = self.node("BrowserFileActions")
        self.assertEqual(action.get("HorizontalAlignment"), "Left")
        self.assertIn("BrowserCommands.HorizontalAlignment = wrap ? HorizontalAlignment.Left : HorizontalAlignment.Right;", self.main)
        self.assertEqual(self.node("NavigationHeader").get("Padding").split(",")[0], self.node("Workspace").get("Padding").split(",")[0])


if __name__ == "__main__":
    unittest.main()
