"""The verified missing-name UGreen ordinal should be displayed once."""
from pathlib import Path
import unittest


WINDOWS = Path(__file__).resolve().parents[2]
SRC = WINDOWS / "src"
APP = SRC / "Fileway.App" / "Views"
DETAIL = (APP / "CinemaWindow.Detail.cs").read_text(encoding="utf-8")
PRESENTATION = (APP / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8")


class CinemaEpisodeSingleOrdinal(unittest.TestCase):
    def test_only_ugreen_verified_missing_not_raw_authored_title_enables_display_branch(self):
        source = (SRC / "Fileway.Infrastructure/Services/FilewayClientServices.Cinema.UGreen.cs").read_text(encoding="utf-8")
        core = (SRC / "Fileway.Core/Contracts/Cinema.cs").read_text(encoding="utf-8")
        self.assertIn('var episodeName = OptionalText(file, "episodeName");', source)
        self.assertIn("bool hasEpisodeName = episodeName is { Length: > 0 };", source)
        self.assertIn("UsesEpisodeOrdinalTitle = !hasEpisodeName && number is > 0,", source)
        self.assertIn("[JsonIgnore]\n    public bool UsesEpisodeOrdinalTitle { get; init; }", core)
        local = (SRC / "Fileway.Infrastructure/Services/FilewayClientServices.Cinema.Catalog.cs").read_text(encoding="utf-8")
        self.assertNotIn("UsesEpisodeOrdinalTitle", local)

    def test_artwork_and_number_keep_full_name_status_and_exact_command(self):
        self.assertIn("card.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal(card, Localization.IsEnglish)", PRESENTATION)
        self.assertIn('queue == null ? "查看详情 · " : card.CanPlay ? "播放 · " : "暂无可用片源 · "', PRESENTATION)
        self.assertIn("episode.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal(episode, english)", DETAIL)
        self.assertIn("() => _ = PlayCardAsync(episode, activeToken, queue: activeQueue)", DETAIL)
        self.assertIn("AutomationProperties.SetItemStatus(number, status);", DETAIL)
        self.assertIn("if (resume) ToolTipService.SetToolTip(number, name +", DETAIL)

    def test_compact_ordinal_heading_visible_with_original_marker_footprint(self):
        row = DETAIL.split("private Grid BuildTextEpisode(", 1)[1].split("private void BuildDetailCredits", 1)[0]
        self.assertIn("if (episode.UsesEpisodeOrdinalTitle) marker.Opacity = 0;", row)
        self.assertIn("marker.MinWidth = 25;", row)
        self.assertIn("AutomationProperties.SetAccessibilityView(marker, AccessibilityView.Raw);", row)
        self.assertIn("row.Children.Add(marker);", row)
        self.assertIn("Grid.SetColumn(text, 1);", row)
        self.assertIn("var heading = Label(episode.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal", row)
        self.assertIn("var details = EpisodeMetadata(episode, resume);", row)


if __name__ == "__main__":
    unittest.main()
