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
        resume = picker.index("v.Id == resume?.Id")
        default = picker.index("v.IsDefault")
        fallback = picker.index('selected < 0 ? options.FindIndex(v => v.Availability == "available")')
        self.assertLess(resume, default)
        self.assertLess(default, fallback)
        self.assertIn("IsEnabled = option.Availability == \"available\"", picker)
        self.assertIn("await dialog.ShowAsync().AsTask(token)", picker)
        self.assertIn("result != ContentDialogResult.None && list.SelectedIndex >= 0", picker)
        self.assertIn("version = options[list.SelectedIndex];", picker)
        self.assertIn("if (version.Item.Scope.Source == CinemaSource.Fileway && version.Id == resume?.Id) version = resume;", picker)
        self.assertIn("if (version is not null && CanPreparePlayback(version.Item.Scope, token))", picker)

    def test_green_picker_uses_current_verified_version_and_local_keeps_checkpoint(self):
        picker = portal()
        self.assertLess(picker.index("option.Item != card.Ref"), picker.index("options.Add(option);"))
        self.assertIn("!versionIds.Add(option.Id)", picker)
        self.assertIn("!cursors.Add(cursor)", picker)
        self.assertIn("card.Ref.Scope.Source == CinemaSource.UGreen", picker)
        self.assertIn('options.SingleOrDefault(v => v.Availability == "available" && v.Position > TimeSpan.Zero)', picker)
        self.assertIn("checkpoint.Item == card.Ref ? checkpoint : null", picker)
        self.assertIn("option.Id == resume?.Id && resume.Position is { } at", picker)
        self.assertIn("options[list.SelectedIndex].Id == resume?.Id", picker)
        self.assertNotIn("version = card.ContinueVersion", picker)

    def test_season_read_and_completion_follow_current_queue_instead_of_original_poster(self):
        detail = (VIEWS / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
        season = detail.split("async Task ReadSeasonAsync(", 1)[1].split("bool CanPublish()", 1)[0]
        self.assertIn("if (card.Ref.Scope.Source == CinemaSource.Fileway) resume ??= card.ContinueVersion;", season)
        self.assertNotIn("?.ContinueVersion ?? card.ContinueVersion", season)
        opening = detail.split("private async Task OpenPlaybackCoreAsync(", 1)[1].split("private bool CanPreparePlayback(", 1)[0]
        self.assertLess(opening.index("!ReferenceEquals(lease.Version, version)"), opening.index("_player.OpenAsync("))
        self.assertIn("RefreshAfterPlaybackAsync(session, version.Item, queue, visit, generation", opening)
        refresh = detail.split("private async Task RefreshAfterPlaybackAsync(", 1)[1].split("await RenderAsync();", 1)[0]
        for gate in ("queue?.Find(played)", "visit.Season != null", "ReferenceEquals(visit, _page)",
                     "played.Scope == _scope", "generation == _playbackRefreshGeneration",
                     "card.Ref.LibraryId == played.LibraryId", "card.Ref.ConnectionRevision == played.ConnectionRevision",
                     "card.Ref.ItemId == played.ItemId", "!preparationToken.IsCancellationRequested",
                     "_current?.Token == renderToken"):
            self.assertIn(gate, refresh)
        self.assertNotIn("card.ContinueVersion?.Item == played", refresh)
        self.assertGreaterEqual(refresh.count("if (!CanRefresh()) return;"), 2)

    def test_green_search_is_scoped_to_visible_libraries_with_pagination_intact(self):
        green = (VIEWS.parents[1] / "Fileway.Infrastructure/Services/FilewayClientServices.Cinema.UGreen.cs").read_text(encoding="utf-8")
        self.assertIn('Where(x => CinemaFlag(x, "could_view"))', green)
        self.assertIn("visible, [], visible.Count != 0, false", green)
        shell = (VIEWS / "CinemaWindow.xaml.cs").read_text(encoding="utf-8")
        self.assertIn('if (session.Permissions.Admin) Sources.Items.Add("绿联影视库");', shell)
        self.assertIn("home is { CanSearch: true } && home.Scope == _scope ? home : null", shell)
        change = shell.split("private void SourceChanged(", 1)[1].split("private void Go(", 1)[0]
        for step in ("SetSearchAuthorization(null);", "_back.Clear();", "_next.Clear();", 'Search.Text = "";'):
            self.assertIn(step, change)
        discovery = (VIEWS / "CinemaWindow.Discovery.cs").read_text(encoding="utf-8")
        search = discovery.split("private async Task<CinemaPage<CinemaCard>> SearchWorksAsync(", 1)[1].split("private Button SubjectResult(", 1)[0]
        for gate in ("token.ThrowIfCancellationRequested();", "ReferenceEquals(home, _searchHome)",
                     "card.Ref.Scope != home.Scope", "library.Id == card.Ref.LibraryId",
                     "library.ConnectionRevision == card.Ref.ConnectionRevision", "new(visible, page.NextCursor)"):
            self.assertIn(gate, search)
        self.assertNotIn("page.Items.Count == 0", search)


if __name__ == "__main__":
    unittest.main()
