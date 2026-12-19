"""Check identity/ownership when manually reselecting the featured work."""
from pathlib import Path
import unittest


VIEWS = Path(__file__).resolve().parents[2] / "src" / "Fileway.App" / "Views"
PRESENTATION = (VIEWS / "CinemaWindow.Presentation.cs").read_text(encoding="utf-8-sig")
FEATURED = PRESENTATION.split("private void ShowFeatured", 1)[1].split("private bool IsKeyboardInside", 1)[0]
START = FEATURED.split("async Task ShowAsync", 1)[1].split("await DecodeArtworkAsync", 1)[0]
PUBLISH = FEATURED.split("await DecodeArtworkAsync", 1)[1].split("finally", 1)[0]


class HeroCurrentBackdrop(unittest.TestCase):
    def test_only_the_ready_current_same_scope_home_backdrop_is_reused(self):
        skip = START.split("if (!automatic", 1)[1].split("return;", 1)[0]
        for guard in ("current == index", "backdropIndex == index", "card.Ref.Scope == _scope",
                      "_homeScene", "_immersiveBackdrop", "!_access.HighContrast", "HomeBackdrop.Source is not null"):
            self.assertIn(guard, skip)

    def test_superseded_load_stays_cancelled_and_timer_restarts_even_when_reused(self):
        self.assertLess(START.index("_slideRequest?.Cancel();"), START.index("if (!automatic"))
        self.assertLess(START.index("_slideRequest = load;"), START.index("if (!automatic"))
        finish = FEATURED.split("finally", 1)[1].split("box.PointerEntered", 1)[0]
        self.assertIn("if (_slideRequest == load)", finish)
        self.assertIn("if (!_closed && !token.IsCancellationRequested && _advance != null) _carousel.Start();", finish)

    def test_publication_marks_the_new_owner_only_after_applying_valid_artwork(self):
        self.assertIn("int current = -1, backdropIndex = -1;", FEATURED)
        self.assertLess(PUBLISH.index("_slideRequest != load"), PUBLISH.index("ApplyBackdrop(frame);"))
        self.assertLess(PUBLISH.index("card.Ref.Scope != _scope"), PUBLISH.index("ApplyBackdrop(frame);"))
        self.assertLess(PUBLISH.index("backdropIndex = -1;"), PUBLISH.index("ApplyBackdrop(frame);"))
        self.assertLess(PUBLISH.index("ApplyBackdrop(frame);"), PUBLISH.index("backdropIndex = index;"))
        self.assertIn("if (frame is not null && _immersiveBackdrop && HomeBackdrop.Source is not null)", PUBLISH)

    def test_real_product_route_and_contrast_clear_the_home_layer(self):
        self.assertIn("ResetBackdropArtwork();", PRESENTATION.split("void SetSceneRoute", 1)[1].split("private void", 1)[0])
        self.assertIn("PreviousHomeBackdrop.Source = HomeBackdrop.Source = Ambient.Source =", PRESENTATION)
        self.assertIn("if (highContrast) frame = null;", PRESENTATION)


if __name__ == "__main__":
    unittest.main()
