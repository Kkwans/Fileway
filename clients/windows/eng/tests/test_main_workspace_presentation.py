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
        def columns(grid):
            return [dict(n.attrib) for n in grid.find(N + "Grid.ColumnDefinitions")]
        self.assertEqual(columns(header), columns(row))
        self.assertEqual(len(columns(row)), 6)
        for grid in (header, row):
            self.assertEqual(grid.get("Padding").split(",")[::2], ["10", "16"])
            self.assertEqual([c["Width"] for c in columns(grid)[:2]], ["48", "2*"])
            self.assertEqual(columns(grid)[1]["MinWidth"], "{Binding NameMinimum, Source={StaticResource BrowserDetailsColumns}}")
            for idx, key in enumerate(("KindWidth", "TypeGutter", "SizeWidth", "ModifiedWidth"), 2):
                self.assertEqual(columns(grid)[idx]["Width"], "{Binding " + key + ", Source={StaticResource BrowserDetailsColumns}}")
        self.assertEqual(self.node("ListNameHeader").get("Grid.Column"), "0")
        self.assertEqual(self.node("ListNameHeader").get("Grid.ColumnSpan"), "2")
        for name, column, text in (("ListTypeHeader", "2", "{x:Bind TypeLabel, Mode=OneWay}"),
                                   ("ListSizeHeader", "4", "{x:Bind Size}"),
                                   ("ListModifiedHeader", "5", "{x:Bind Modified}")):
            h = self.node(name)
            r = next(n for n in row.findall(N + "TextBlock") if n.get("Text") == text)
            self.assertEqual(h.get("Grid.Column"), column)
            for prop in ("Grid.Column", "Grid.ColumnSpan", "Margin", "TextAlignment", "Visibility"):
                self.assertEqual(h.get(prop), r.get(prop))
            self.assertEqual(h.get("Grid.ColumnSpan", "1"), "2" if column == "2" else "1")
        self.assertIn("INotifyPropertyChanged", self.cs)
        self.assertIn("PropertyChanged?.Invoke(this", self.cs)

    def test_narrow_and_standard_mode_keep_metadata_visible_without_more_tabbing(self):
        row = self.node("FileList").find(N + "ListView.ItemTemplate").find(N + "DataTemplate").find(N + "Grid")
        check = next(n for n in row.findall(N + "Border") if "ListMarkVisibility" in n.get("Visibility", ""))
        self.assertEqual(check.get("Grid.Column", "0"), "0")
        artwork = next(n for n in row.findall(N + "Grid") if n.find(N + "Image") is not None)
        self.assertEqual(artwork.get("Grid.Column", "0"), check.get("Grid.Column", "0"))
        self.assertLess(list(row).index(artwork), list(row).index(check))
        self.assertEqual(check.get("IsHitTestVisible"), "False")
        self.assertEqual(check.get("AutomationProperties.AccessibilityView"), "Raw")
        self.assertIn("e.AddedItems", self.main)
        self.assertIn("current.SetListMark(true)", self.main)
        self.assertIn("previous.SetListMark(false)", self.main)
        identity = next((n for n in row.findall(N + "StackPanel") if n.get("Grid.Column") == "1"), None)
        self.assertIsNotNone(identity, "No visible inline metadata mode for narrow details")
        texts = identity.findall(N + "TextBlock")
        self.assertEqual(texts[0].get("Text"), "{x:Bind Name}")
        self.assertEqual(texts[1].get("Text"), "{x:Bind TypeLabel, Mode=OneWay}")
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
        self.assertIsNone(row.find(".//" + N + "Button"))
        self.assertIsNone(row.find(".//" + N + "CheckBox"))
        self.assertIn("private void ChangeBrowserPreferences(BrowserPreferences preferences)", self.main)

    def test_name_space_never_traded_away_at_responsive_boundaries(self):
        def pair(name):
            source = re.search(r"double " + name + r"ColumnWidth\(double scale\) => (\d+) \+ (\d+) \* scale", self.cs)
            self.assertIsNotNone(source, f"{name} column still has no adaptive width rule")
            return tuple(map(int, source.groups()))
        kind, size, date = map(pair, ("Kind", "Size", "Modified"))
        model = re.search(r"double NameColumnMinimum\(double scale\) => (\d+) \+ (\d+) \* \(scale - 1\);", self.cs)
        self.assertIsNotNone(model)
        name, grow = map(int, model.groups())
        self.assertEqual((name, grow), (152, 42))
        self.assertIn("var nameFloor = NameColumnMinimum(scale);", self.cs)
        self.assertIn("NameMinimum => _mode == 0 ? 0 : NameColumnMinimum(_textScale)", self.cs)
        self.assertIn("TypeGutter => _mode == 2 ? new GridLength(0.8, GridUnitType.Star) : new GridLength(0)", self.cs)
        self.assertIn("26 + 48 + nameFloor + SizeColumnWidth(scale) + ModifiedColumnWidth(scale)", self.cs)
        header = self.node("ListHeader")
        columns = header.find(N + "Grid.ColumnDefinitions")
        insets = sum(map(int, header.get("Padding").split(",")[::2]))
        leading = insets + int(columns[0].get("Width"))
        gutter_cap = float(columns[3].get("MaxWidth"))
        self.assertEqual(leading, 74)
        for scale in (1, 1.25, 1.5, 2, 2.25):
            cols = [gap + factor * scale for gap, factor in (kind, size, date)]
            name_floor = name + grow * (scale - 1)
            normal_cut = leading + name_floor + sum(cols[1:])
            wide_cut = normal_cut + cols[0]
            for viewport in (438, 448, 582, 712, 800, 1120, 1920, normal_cut - 1, normal_cut, wide_cut - 1, wide_cut, wide_cut + 1):
                fixed = 0 if viewport < normal_cut else sum(cols[1:]) if viewport < wide_cut else sum(cols)
                flexible = viewport - leading - fixed
                gutter = 0 if viewport < wide_cut else min(gutter_cap, flexible * .8 / 2.8, flexible - name_floor)
                self.assertGreaterEqual(gutter, 0, (scale, viewport))
                self.assertGreaterEqual(flexible - gutter, name_floor, (scale, viewport))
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
        self.assertNotIn("BrowserCommands.Margin =", self.main)
        self.assertEqual(self.node("NavigationHeader").get("Padding").split(",")[0], self.node("Workspace").get("Padding").split(",")[0])

    def test_title_bar_exposes_path_edit_and_reserves_forward_for_history_menu(self):
        commands = self.node("NavigationCommands")
        self.assertEqual([n.get(X + "Name") for n in commands.iter(N + "Button")], ["BackButton", "UpButton"])
        host = self.node("PathLocationHost")
        entry = self.node("PathEntryArea")
        refresh = self.node("RefreshFolderButton")
        self.assertIn(refresh, list(host.iter(N + "Button")))
        self.assertNotIn(refresh, list(entry.iter(N + "Button")))
        self.assertIsNone(host.get("Tapped"))
        self.assertEqual(entry.get("Tapped"), "PathEntryArea_Tapped")
        self.assertEqual(refresh.get("Click"), "Refresh_Click")
        self.assertIn("F5", refresh.get("ToolTipService.ToolTip"))
        self.assertEqual(self.node("SearchCaptionSlot").get("Grid.Column"), "2")
        self.assertIn(self.node("ForwardButton"), list(self.node("ViewApplicationMenu")))
        self.assertEqual(self.node("ForwardButton").get("KeyboardAcceleratorTextOverride"), "Alt+Right")
        self.assertIn("VirtualKey.Right, VirtualKeyModifiers.Menu", self.cs)
        self.assertIn("NavigateHistoryAsync(forward: true", self.cs)
        self.assertIn("BrowserReady && _history.CanGoForward",
                      (APP / "MainPage.Workspace.cs").read_text(encoding="utf8"))
        for name in ("PathEditSurface", "EditPathButton"):
            self.assertEqual(self.node(name).get("Click"), "EditPath_Click")
        self.assertEqual(self.node("PathEditSurface").get("IsTabStop"), "False")
        self.assertEqual(self.node("PathBreadcrumb").get("ItemClicked"), "Breadcrumb_Click")
        self.assertIn("PathBox.SelectAll()", self.cs)

    def test_caption_search_is_a_shortcut_to_one_live_input(self):
        search = self.node("BrowserSearchButton")
        self.assertIn("Ctrl+F", search.get("ToolTipService.ToolTip"))
        self.assertEqual([n.get("Text") for n in search.iter(N + "TextBlock")], ["Ctrl+F"])
        self.assertIsNone(search.find(".//" + N + "TextBox"))
        self.assertIsNone(search.find(".//" + N + "AutoSuggestBox"))
        popup = self.node("BrowserSearchPopup")
        self.assertEqual(list(popup.iter(N + "AutoSuggestBox")), [self.node("SearchBox")])
        self.assertEqual(self.node("SearchBox").get("TextChanged"), "Search_Changed")
        self.assertEqual(self.node("SearchBox").get("QuerySubmitted"), "Search_QuerySubmitted")
        self.assertEqual(self.node("SearchSubfoldersButton").get("Click"), "SearchSubfolders_Click")
        layout = (APP / "MainPage.WorkspaceStyle.cs").read_text(encoding="utf8")
        self.assertIn("BrowserSearchShortcut.Visibility = showShortcut", layout)
        self.assertIn("WorkspaceDetailsWidth(content) - captionButtons", layout)
        self.assertIn("dragWidth - NavigationHeader.ColumnSpacing", layout)
        self.assertIsNotNone(self.node("BrowserActiveNameFilter"))

    def test_layout_shortcuts_and_menu_share_a_group_but_keep_independent_targets(self):
        group = self.node("BrowserLayoutGroup")
        for name in ("QuickList", "QuickGrid"):
            toggle = self.node(name)
            self.assertIn(toggle, list(group.iter(N + "ToggleButton")))
            self.assertEqual(toggle.get("Click"), "ViewMode_Click")
        self.assertEqual(list(group.iter(N + "DropDownButton")), [self.node("ViewOptionsButton")])
        self.assertIsNone(group.get("Tapped"))

    def test_drawer_has_an_independent_button_for_the_same_application_menu(self):
        brand = self.node("WorkspaceIdentity")
        self.assertEqual([n.get("Text") for n in brand.iter(N + "TextBlock")], ["栖卷"])
        self.assertEqual(self.node("PaneButton").get("Click"), "Pane_Click")
        self.assertIsNone(self.node("PaneButton").find(N + "Button.Flyout"))
        self.assertEqual(self.node("SidebarApplicationMenuButton").get("Click"), "SidebarApplicationMenu_Click")
        layout = (APP / "MainPage.WorkspaceStyle.cs").read_text(encoding="utf8")
        self.assertIn("ApplicationMenuButton.Visibility = compact || IsStartupFailure ? Visibility.Collapsed", layout)
        self.assertIn("SidebarApplicationMenuButton.Visibility = rail || _sidebarOverlay", self.cs)
        menus = (APP / "MainPage.AppMenus.cs").read_text(encoding="utf8")
        self.assertIn("AddMenuShortcut(VirtualKey.F10", menus)
        self.assertIn("SidebarApplicationMenuButton : PaneButton", menus)
        self.assertIn("ApplicationMenus.ShowAt(_menuAnchor)", menus)


if __name__ == "__main__":
    unittest.main()
