"""Cinema first-screen layout source contracts + inert DIP model, not WinUI images."""
from pathlib import Path
import unittest

VIEWS = Path(__file__).resolve().parents[2] / 'src' / 'Fileway.App' / 'Views'
HERO = (VIEWS / 'CinemaWindow.Hero.cs').read_text(encoding='utf-8-sig')
VISUAL = (VIEWS / 'CinemaWindow.Presentation.cs').read_text(encoding='utf-8-sig')
DETAIL = (VIEWS / 'CinemaWindow.Detail.cs').read_text(encoding='utf-8-sig')
FEATURED = VISUAL.split('private void ShowFeatured(', 1)[1].split('private bool IsKeyboardInside', 1)[0]


def frames(width, desired, keep_primary):
    """Explicit model of wrap decisions; desired sizes are named test inputs."""
    visible = [item for item in desired if item[1] > 0 and item[2] > 0]
    group = keep_primary and len(visible) > 1 and sum(w for _, w, _ in visible) + 8 * (len(visible) - 1) > width + .01
    rows = [[]]
    taken = 0
    for index, item in enumerate(visible):
        if rows[-1] and ((group and index == 1) or taken + 8 + item[1] > width + .01):
            rows.append([])
            taken = 0
        taken += item[1] + (8 if rows[-1] else 0)
        rows[-1].append(item)
    return rows


class HeroViewSourceContract(unittest.TestCase):
    def test_keeps_primary_semantics_and_subactions_in_same_panel(self):
        self.assertIn('new DetailActionFlow { KeepLeadingActionSeparateWhenNeeded = true,', HERO)
        self.assertIn('actions.Children.Add(primary);', HERO)
        self.assertIn('AddRelationships(card, actions, token, hero: true);', HERO)
        self.assertIn('actions.Children.Add(view);', HERO)
        self.assertIn('DeferSynopsisAcrossActions(target.Actions, target.Overview, ownsSlide);', HERO)
        self.assertIn('active?.Actions.Children.OfType<Button>()', FEATURED)
        self.assertIn('internal bool KeepLeadingActionSeparateWhenNeeded { get; init; }', DETAIL)
        self.assertIn('keepPrimaryOnItsOwnRow && index == 1', DETAIL)
        self.assertEqual(DETAIL.count('if (row.Count != 0) FinishRow();'), 1)

    def test_selectors_relief_is_measured_row_not_absolute_shift(self):
        self.assertIn('box.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });', FEATURED)
        self.assertIn('Grid.SetRow(dots, wrapSelectors ? 1 : 0);', FEATURED)
        self.assertIn('bool wrapSelectors = count > 1 && (width < 460 || _ui.TextScaleFactor > 1.35);', FEATURED)
        self.assertIn('HorizontalAlignment = HorizontalAlignment.Right', FEATURED)
        self.assertNotIn('dots.RenderTransform', FEATURED)
        self.assertIn('i == index ? "当前推荐" : ""', FEATURED)
        self.assertIn('dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);', FEATURED)

    def test_intro_action_space_follows_same_visible_synopsis_element(self):
        self.assertIn('overview.RegisterPropertyChangedCallback(UIElement.VisibilityProperty,', HERO)
        self.assertIn('overview.Visibility == Visibility.Visible ? 16 : 12', HERO)
        self.assertIn('primary.IsPressed || primary.FocusState != FocusState.Unfocused', HERO)


class InertViewportDecisions(unittest.TestCase):
    def setUp(self):
        self.secondary = [('收藏', 42, 42), ('更多', 42, 42), ('详情', 42, 42)]

    def test_1280_wide_keeps_action_row(self):
        self.assertEqual(len(frames(560, [('继续播放', 207, 42)] + self.secondary, True)), 1)

    def test_large_type_wide_group_outside_primary_row_when_room_runs_out(self):
        rows = frames(410, [('继续播放 第 N 集', 310, 58)] + self.secondary, True)
        self.assertEqual([[item[0] for item in row] for row in rows], [
            ['继续播放 第 N 集'], ['收藏', '更多', '详情']])
        for row in rows:
            self.assertLessEqual(sum(i[1] for i in row) + (len(row) - 1) * 8, 410)

    def test_equality_keeps_single_row(self):
        self.assertEqual(len(frames(410, [('继续播放', 260, 42)] + self.secondary, True)), 1)

    def test_existing_detail_packing_unchanged_when_option_off(self):
        rows = frames(410, [('播放', 310, 58)] + self.secondary, False)
        self.assertEqual([[item[0] for item in row] for row in rows], [['播放', '收藏', '更多'], ['详情']])

    def test_no_invented_button_for_collapsed_capability(self):
        self.assertEqual(len(frames(410, [('主动作', 380, 50), ('不存在', 0, 0)], True)[0]), 1)


if __name__ == '__main__':
    unittest.main()
