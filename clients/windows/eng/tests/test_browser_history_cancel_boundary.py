"""Source contracts for cancellation after a completed Windows directory listing."""
from pathlib import Path
import unittest

APP = Path(__file__).resolve().parents[2] / "src/Fileway.App"
SOURCE = (APP / "MainPage.xaml.cs").read_text(encoding="utf-8")


class BrowserHistoryCancelBoundary(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.load = SOURCE.split("private async Task<bool> LoadAsync(", 1)[1].split("private DirectoryQuery Query(", 1)[0]
        cls.history, cls.outer = cls.load.split("catch (Exception exception) when (exception is OperationCanceledException", 1)
        cls.local = cls.history.split("await navigation.RememberDirectoryAsync(directory, token);", 1)[1]
        cls.narrow = cls.local.split("catch (Exception error) when (token.IsCancellationRequested", 1)[1]

    def test_narrow_catch_only_sits_after_terminal_page_and_history_call(self):
        self.assertLess(self.history.index("} while (cursor is not null);"), self.history.index("loaded = true;"))
        self.assertLess(self.history.index("loaded = true;"),
                        self.history.index("var historyNavigation = _navigationRevision;"))
        self.assertIn("error is OperationCanceledException or FilewayException { Error.Code: ErrorCode.Canceled }",
                      self.narrow)
        self.assertNotIn("_loadStateTitle =", self.narrow)
        self.assertNotIn("_loadStateDescription =", self.narrow)

    def test_new_warning_requires_current_browser_and_history_navigation(self):
        self.assertIn("CurrentLoad() && _currentPane == MainPane.Browser && _navigationRevision == historyNavigation",
                      self.narrow)
        self.assertIn("generation == _generation && _session?.Id == session.Id && _session.Account == session.Account",
                      self.load)
        self.assertIn('SetNotice("目录已打开", "浏览位置未能保存，下次启动可能回到根目录。", InfoBarSeverity.Warning);',
                      self.narrow)

    def test_existing_listing_cancellation_retry_and_pending_visit_fences_remain(self):
        self.assertIn('_loadStateTitle = "加载已取消";', self.outer)
        self.assertIn("finally { if (CurrentLoad() && !silentMode) { SetLoading(false); ApplyFilter(); } }", self.outer)
        self.assertIn("else if (loaded && !token.IsCancellationRequested)", self.outer)
        self.assertIn("return loaded && CurrentLoad();", self.outer)
        self.assertIn("private void Cancel_Click(object sender, RoutedEventArgs e) => _loadCancellation?.Cancel();",
                      SOURCE)


if __name__ == "__main__":
    unittest.main()
