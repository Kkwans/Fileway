"""Workspace source contracts. Native focus and ink placement need separate Windows checks."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

APP = Path(__file__).resolve().parents[2] / "src" / "Fileway.App"
UI = "{http://schemas.microsoft.com/winfx/2006/xaml/presentation}"
X = "{http://schemas.microsoft.com/winfx/2006/xaml}"


def named(root, name):
    return next(node for node in root.iter() if node.get(X + "Name") == name)


class WorkspaceCaptionAndTabs(unittest.TestCase):
    def test_workspace_headers_use_the_icon_edge_and_match_their_rows(self):
        pages = (
            ("Recent/RecentAccessControl", "RecentHeaders", ("RecentRecords",), "访问时间", "AccessedTime"),
            ("Trash/TrashControl", "HeaderRow", ("Records",), "删除时间", "Deleted"),
            ("Search/SearchResultsControl", "SearchHeaders", ("SearchRecords",), "修改时间", "Modified"),
            ("NasTasks/NasTasksControl", "ListHeaders", ("TaskRecords", "OperationRecords"), "创建时间", "When"),
        )
        for page, header_name, list_names, time_title, time_field in pages:
            with self.subTest(page=page):
                source = APP / "Controls" / (page + ".xaml")
                root = ET.parse(source).getroot()
                code = source.with_suffix(".xaml.cs").read_text(encoding="utf-8-sig")
                header = named(root, header_name)
                headings = {n.get("Text"): n for n in header.findall(UI + "TextBlock")}
                name = headings["任务" if time_field == "When" else "名称"]
                self.assertEqual(name.get("Grid.Column", "0"), "0")
                self.assertEqual(name.get("Grid.ColumnSpan"), "2")
                self.assertEqual(headings[time_title].get("TextAlignment"), "Left")
                for list_name in list_names:
                    self.assertIn(f"AlignHeader({list_name}, {header_name},", code)
                    template = named(root, list_name).find(UI + "ListView.ItemTemplate/" + UI + "DataTemplate")
                    row = template[0]
                    self.assertEqual(header.get("Padding").split(",")[::2], row.get("Padding").split(",")[::2])
                    self.assertEqual(header.get("ColumnSpacing"), row.get("ColumnSpacing"))
                    self.assertEqual(header.get("SizeChanged"), row.get("SizeChanged"))
                    columns = UI + "Grid.ColumnDefinitions/" + UI + "ColumnDefinition"
                    self.assertEqual([c.get("Width") for c in header.findall(columns)],
                                     [c.get("Width") for c in row.findall(columns)])
                    for label, field, alignment in ((time_title, time_field, "Left"), ("大小", "Size", "Right")):
                        if label not in headings:
                            continue
                        cell = next(n for n in row.findall(UI + "TextBlock") if n.get("Text", "").startswith("{x:Bind " + field))
                        self.assertEqual(headings[label].get("TextAlignment"), alignment)
                        for key in ("Grid.Column", "Margin", "TextAlignment"):
                            self.assertEqual(cell.get(key), headings[label].get(key))

    def test_workspace_column_layout_follows_scrollbars_and_live_text_scale(self):
        code = (APP / "Controls/Transfers/WorkspaceListLayout.cs").read_text(encoding="utf-8")
        self.assertIn("list.ActualWidth - width", code)
        self.assertIn("viewport?.ActualWidth", code)
        self.assertIn("item.ContentTemplateRoot", code)
        self.assertIn("TextScaleFactorChanged += ScaleChanged", code)
        self.assertIn("TextScaleFactorChanged -= ScaleChanged", code)

    def test_history_uses_server_kind_and_local_search_stays_on_its_page(self):
        recent = APP / "Controls/Recent/RecentAccessControl.xaml"
        root = ET.parse(recent).getroot()
        self.assertIn(named(root, "RecentCount"), list(named(root, "CaptionHost").iter()))
        self.assertIn("Ctrl+F", named(root, "RecentSearch").get("ToolTipService.ToolTip"))
        self.assertEqual(named(root, "RetryRecent").get("Click"), "Refresh_Click")
        code = recent.with_suffix(".xaml.cs").read_text(encoding="utf-8-sig")
        self.assertIn("FileTypePresentation.Artwork(entry.DisplayName, entry.IsDirectory)", code)
        self.assertIn("row.Entry.Resource?.WirePath == resource.WirePath", code)
        route = (APP / "MainPage.RemoteTools.cs").read_text(encoding="utf-8").split("void AddSearchAccelerator", 1)[1]
        local = route.split("MainPane.Recent or MainPane.Trash", 1)[1].split("if (_currentPane == MainPane.Browser)", 1)[0]
        self.assertIn("RecentPane.FocusSearch()", local)
        self.assertIn("TrashPane.FocusSearch()", local)
        self.assertLess(local.index("args.Handled = true"), local.index("!CanShowRemoteTools"))

    def test_page_caption_is_a_single_centered_title(self):
        source = (APP / "Controls/FwSurfaceComponents.cs").read_text(encoding="utf-8")
        header = source.split("class FwPageHeader", 1)[1].split("class FwEmptyState", 1)[0]
        self.assertNotIn("Subtitle", header)
        self.assertIn("_title.VerticalAlignment = VerticalAlignment.Center", header)
        self.assertIn("_title.TextWrapping = TextWrapping.NoWrap", header)
        self.assertIn("root.Children.Add(_title)", header)

    def test_storage_targets_do_not_show_cleanup_instructions_before_a_scan(self):
        storage = APP / "Controls/StorageTools"
        view = (storage / "StorageAnalysisControl.cs").read_text(encoding="utf-8")
        panel = view.split("public StorageAnalysisControl()", 1)[1].split("internal void SetContext", 1)[0]
        self.assertIn('ScanTarget("分析目录", _scopeBox, _start)', panel)
        self.assertIn('ScanTarget("扫描目录", _duplicateScopeBox, _duplicateStart)', panel)
        self.assertNotIn("移入回收站", panel)
        self.assertNotIn("FwFormCardStyle", panel)
        self.assertIn("当前账户缺少下载权限", panel)
        cleanup = (storage / "StorageAnalysisControl.Duplicates.cs").read_text(encoding="utf-8")
        self.assertIn("其余副本将移入回收站", cleanup)
        self.assertIn('PrimaryButtonText = "移入回收站"', cleanup)
        self.assertIn("DialogOrdering.FocusCloseButton(confirm)", cleanup)

    def test_compact_navigation_stays_in_the_leading_column_on_page_changes(self):
        page = ET.parse(APP / "MainPage.xaml").getroot()
        commands = named(page, "ApplicationCommandHost")
        self.assertEqual(commands.get("Grid.Column", "0"), "0")
        self.assertEqual(named(page, "NavigationHeader").get("Grid.Column"), "1")
        self.assertIsNotNone(named(commands, "ApplicationMenuButton"))
        self.assertIsNotNone(named(commands, "PaneButton"))
        layout = (APP / "MainPage.WorkspaceStyle.cs").read_text(encoding="utf-8")
        self.assertNotIn("Grid.SetColumn(ApplicationCommandHost,", layout)
        self.assertIn("Grid.SetColumn(this, 1);", (APP / "Controls/FwSurfaceComponents.cs").read_text(encoding="utf-8"))
        self.assertIn("bar.SetBrowserMenu(_captionLayout, [PaneButton, ApplicationMenuButton])", layout)

    def test_page_back_is_last_and_keeps_original_exit_handler(self):
        for path in ("Recent/RecentAccessControl", "Transfers/TransferCenterControl",
                     "NasTasks/NasTasksControl", "Trash/TrashControl", "Search/SearchResultsControl",
                     "Server/LocalServerControl", "Collections/ResourceCollectionsControl"):
            with self.subTest(page=path):
                page = ET.parse(APP / "Controls" / (path + ".xaml")).getroot()
                actions = page.find(".//{using:Fileway.App.Controls}FwPageHeader.Actions")
                back = actions[0][-1]
                self.assertEqual(back.get("Content"), "返回文件")
                self.assertEqual(back.get("Click"), "Close_Click")
                self.assertEqual(back.get("Style"), "{StaticResource FwCaptionBackButtonStyle}")
                self.assertTrue(back.get("AutomationProperties.Name").endswith("返回文件"))
                self.assertNotIn("Esc", back.get("ToolTipService.ToolTip", ""))
        server = (APP / "Controls/Server/LocalServerControl.xaml.cs").read_text(encoding="utf-8")
        self.assertIn('fileBrowserAvailable ? "返回文件" : "返回连接"', server)

    def test_body_actions_align_to_content_and_keep_tag_creation_available(self):
        layout = (APP / "Controls/Transfers/WorkspaceListLayout.cs").read_text(encoding="utf-8")
        place = layout.split("void PlaceTabAction", 1)[1].split("static Thickness Insets", 1)[0]
        self.assertNotIn("captionInset", place)
        self.assertIn("new Thickness(0, 0, 0, 8)", place)
        page = ET.parse(APP / "Controls/Collections/ResourceCollectionsControl.xaml").getroot()
        for toolbar, menu in (("AddFavoriteButton", "AddFavoriteMenu"),
                              ("ResourceTagsButton", "ResourceTagsMenu"), ("NewTag", "CreateTagButton")):
            self.assertEqual(named(page, toolbar).get("Click"), named(page, menu).get("Click"))
        code = (APP / "Controls/Collections/ResourceCollectionsControl.xaml.cs").read_text(encoding="utf-8")
        self.assertIn("NewTag.Visibility = TagMode && _records.Count > 0", code)
        self.assertIn("EmptyAction.Visibility = connected && _records.Count == 0", code)
        self.assertIn("if (TagMode) await CreateTagAsync();", code)

    def test_brand_menu_does_not_replace_page_content(self):
        page = ET.parse(APP / "MainPage.xaml").getroot()
        anchor = named(page, "ApplicationMenuButton")
        self.assertEqual(anchor.get("AutomationProperties.AutomationId"), "ApplicationMenu")
        self.assertIsNotNone(named(anchor, "WorkspaceIdentity"))
        menu = anchor.find(UI + "Button.Flyout/" + UI + "MenuFlyout")
        self.assertIsNotNone(menu)
        groups = {item.get("AccessKey"): item.get("AutomationProperties.AutomationId")
                  for item in menu.findall(UI + "MenuFlyoutSubItem")}
        self.assertEqual(groups, {key: name + "ApplicationMenu" for key, name in
                                  zip("FEVTH", ("File", "Edit", "View", "Tools", "Help"))})
        self.assertEqual(named(menu, "MenuExitItem").get("Click"), "ApplicationExit_Click")
        self.assertIsNone(page.find(".//" + UI + "MenuBar"))
        layout = (APP / "MainPage.WorkspaceStyle.cs").read_text(encoding="utf-8")
        self.assertNotIn("ApplicationMenus.Visibility", layout)
        self.assertNotIn("ApplicationMenus.IsOpen", layout)

    def test_caption_detaches_from_its_body_before_scrollviewer_load(self):
        controls = APP / "Controls"
        server = ET.parse(controls / "Server/LocalServerControl.xaml").getroot()
        header = named(server, "ServerHeader")
        owner = next(node for node in server.iter() if header in list(node))
        code = (controls / "Server/LocalServerControl.xaml.cs").read_text(encoding="utf-8")
        self.assertIn(f"ServerHeader.BodyHost = {owner.get(X + 'Name')};", code)
        for path in ("StorageTools/StorageAnalysisControl.cs", "Settings/ServerUserManagementControl.cs"):
            with self.subTest(page=path):
                code = (controls / path).read_text(encoding="utf-8")
                self.assertRegex(code, r"BodyHost = (\w+),[^}]+};\s+\1\.Children.Add\(CaptionHeader\)")

    def test_indicator_follows_text_width_with_independent_hit_padding(self):
        app = ET.parse(APP / "App.xaml").getroot()
        styles = {node.get(X + "Key"): node for node in app.iter(UI + "Style")}
        tab = styles["FwWorkspaceTabStyle"]
        values = {s.get("Property"): s.get("Value") for s in tab.findall(UI + "Setter")}
        self.assertEqual(values.get("MinWidth"), "0")
        self.assertGreaterEqual(float(values["MinHeight"]), 40)
        self.assertEqual(values["UseSystemFocusVisuals"], "True")
        indicator = named(tab, "Indicator")
        self.assertTrue(2 <= float(indicator.get("Height")) <= 3)
        bottom = float(values["FocusVisualMargin"].split(",")[-1])
        self.assertGreaterEqual(bottom, float(indicator.get("Height")) + 2)
        self.assertIsNone(indicator.get("Width"))
        holder = next(node for node in tab.iter(UI + "Grid") if indicator in list(node))
        self.assertIn(named(tab, "Label"), list(holder))
        self.assertEqual(holder.get("HorizontalAlignment"), "Left")
        hit = float(holder.get("Margin").split(",")[0])
        group = styles["FwWorkspaceTabsStyle"]
        margin = next(s.get("Value") for s in group.findall(UI + "Setter") if s.get("Property") == "Margin")
        self.assertGreater(hit, 0)
        self.assertEqual(hit + float(margin.split(",")[0]), 0)
