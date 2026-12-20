"""Source contracts for the WinUI share manager's local snapshot."""

from pathlib import Path
import unittest


SOURCE = (Path(__file__).resolve().parents[2] / "src" / "Fileway.App" /
          "MainPage.Shares.cs").read_text(encoding="utf-8-sig")
MANAGER = SOURCE.split("private async void ShareManager_Click", 1)[1].split(
    "private sealed class ShareDialogFeedback", 1)[0]
FILTERS, READ = MANAGER.split("void ApplyFilters()", 1)[1].split("async Task RefreshLinks()", 1)


class ShareManagerFilters(unittest.TestCase):
    def test_local_filters_preserve_rows_and_write_guards(self):
        self.assertIn("link.DisplayPath.Contains(term, StringComparison.OrdinalIgnoreCase)", FILTERS)
        self.assertIn("row.Visibility = matches", FILTERS)
        for token in ("service.", "_shareDeletions", "BuildShareRow(", "Children.Clear(",
                      "link.ShareUrl", "link.DirectDownloadUrl", "link.Hash", "RefreshLinks("):
            self.assertNotIn(token, FILTERS)

    def test_full_readback_precedes_filtering(self):
        self.assertIn("current.Permissions.Admin == session.Permissions.Admin", MANAGER)
        self.assertIn("current.Permissions.Share && current.Permissions.Download", MANAGER)
        guard = READ.index("if (!DialogCurrent() || requestRevision != revision) return;")
        prune = READ.index("PruneConfirmedShareDeletions(session.Account, links)")
        self.assertLess(guard, prune)
        self.assertLess(prune, READ.index("foreach (var link in links)"))
        self.assertIn("state == ShareDeletionState.Confirmed && !listed.Contains(identity.Hash)", SOURCE)
        self.assertIn("fresh && count == 0", FILTERS)
        self.assertLess(READ.index("fresh = false"), READ.index("service.ListAsync"))
        self.assertLess(prune, READ.index("fresh = true"))

    def test_expiry_boundaries_and_reset(self):
        self.assertIn("link.ExpiresAt <= now", FILTERS)
        self.assertIn("!expired && link.ExpiresAt <= soon", FILTERS)
        self.assertIn("now.AddDays(7)", FILTERS)
        self.assertIn("expiryTimer.Tick += (_, _) => ApplyFilters()", FILTERS)
        self.assertIn("expiryTimer.Stop()", READ.split("dialog.Closed +=", 1)[1])
        reset = FILTERS.split("clear.Click +=", 1)[1]
        self.assertIn('search.Text = ""', reset)
        self.assertIn("validity.SelectedIndex = protection.SelectedIndex = 0", reset)
