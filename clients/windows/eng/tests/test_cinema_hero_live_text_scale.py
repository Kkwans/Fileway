"""Text-scale event integration and inert equal-window layout lifecycle; not a WinUI run."""
from dataclasses import dataclass, field
from pathlib import Path
import unittest

VIEWS = Path(__file__).resolve().parents[2] / 'src' / 'Fileway.App' / 'Views'
SHELL = (VIEWS / 'CinemaWindow.xaml.cs').read_text(encoding='utf-8-sig')
VISUAL = (VIEWS / 'CinemaWindow.Presentation.cs').read_text(encoding='utf-8-sig')


@dataclass
class InertCinemaLayout:
    content_width: int = 588
    title: object = field(default_factory=object)
    selected: object = field(default_factory=object)
    focus: object = field(default_factory=object)
    ready: bool = True
    closed: bool = False
    subscribed: bool = True
    scale: float = 1.0
    dot_row: int = 0
    queue: int = 0
    measures: int = 0
    fetches: int = 0

    def emit(self, scale):
        self.scale = scale
        if self.subscribed:
            self.queue += 1

    def drain(self):
        while self.queue:
            self.queue -= 1
            if self.closed or not self.ready:
                continue
            self.dot_row = 1 if self.content_width < 460 or self.scale > 1.35 else 0
            self.measures += 1

    def dispose(self):
        self.closed = True
        self.subscribed = False


class SourceTextScaleContract(unittest.TestCase):
    def test_pairs_one_window_owned_listener_after_start_with_dispose_unhook(self):
        subscribe = '_ui.TextScaleFactorChanged += OnCinemaTextScaleChanged;'
        unsubscribe = '_ui.TextScaleFactorChanged -= OnCinemaTextScaleChanged;'
        self.assertEqual(SHELL.count(subscribe), 1)
        self.assertEqual(SHELL.count(unsubscribe), 1)
        constructor = SHELL.split('InitializeComponent();', 1)[1].split('private bool _closePrompt;', 1)[0]
        self.assertLess(constructor.index('_cinemaDispatcher = DispatcherQueue;'), constructor.index(subscribe))
        self.assertLess(constructor.index(subscribe), constructor.index('Root.Loaded +='))
        dispose = SHELL.split('public void Dispose()', 1)[1].split('private void WindowLayoutChanged', 1)[0]
        self.assertLess(dispose.index('_closed = true;'), dispose.index(unsubscribe))
        self.assertLess(dispose.index(unsubscribe), dispose.index('_measure.Clear();'))

    def test_scale_queues_latest_geometry_not_network_or_focus(self):
        region = SHELL.split('private void OnCinemaTextScaleChanged(', 1)[1].split('private void SearchTextChanged(', 1)[0]
        handler, helper = region.split('private void MeasureCinemaContent()', 1)
        self.assertIn('_cinemaDispatcher.TryEnqueue(() =>', handler)
        self.assertNotIn('Window.Current', region)
        self.assertNotIn('DispatcherQueue.GetForCurrentThread()', region)
        self.assertLess(handler.index('if (_closed || !_ready) return;'), handler.index('MeasureCinemaContent();'))
        self.assertIn('var width = ContentWidth;', helper)
        self.assertIn('foreach (var measure in _measure) measure(width);', helper)
        for forbidden in ('RenderAsync', '_service', 'Focus(', 'Sections.Children', 'ShowFeatured', 'ChangeView'):
            self.assertNotIn(forbidden, region)
        resize = SHELL.split('private void WindowLayoutChanged(', 1)[1].split('private void OnCinemaTextScaleChanged(', 1)[0]
        self.assertIn('MeasureCinemaContent();', resize)
        self.assertIn('Grid.SetRow(dots, wrapSelectors ? 1 : 0);', VISUAL)
        resizing = VISUAL.split('void Resize(double width)', 1)[1].split('box.SizeChanged', 1)[0]
        self.assertIn('_ui.TextScaleFactor > 1.35', resizing)
        self.assertIn('content.Panel.MaxWidth = Math.Min(width - reserved, contentMax);', resizing)
        self.assertIn('WrapHeroTitle(content, _ui.TextScaleFactor);', resizing)


class EqualWindowModel(unittest.TestCase):
    def test_fixed_800_root_100_to_200_to_100_without_new_page(self):
        ui = InertCinemaLayout()
        same = (ui.title, ui.selected, ui.focus)
        for scale, row in ((1.0, 0), (2.0, 1), (1.0, 0)):
            ui.emit(scale)
            ui.drain()
            self.assertEqual(ui.dot_row, row)
            self.assertEqual(ui.content_width, 588)
            self.assertEqual((ui.title, ui.selected, ui.focus), same)
        self.assertEqual((ui.measures, ui.fetches), (3, 0))

    def test_dispose_retires_old_callback_and_future_events(self):
        ui = InertCinemaLayout()
        ui.emit(2.0)
        self.assertEqual(ui.queue, 1)
        ui.dispose()
        ui.emit(1.5)
        self.assertEqual(ui.queue, 1)
        ui.drain()
        self.assertEqual((ui.measures, ui.dot_row), (0, 0))

    def test_queued_callbacks_observe_latest_not_stale_scale(self):
        ui = InertCinemaLayout()
        ui.emit(2.0)
        ui.emit(1.0)
        ui.drain()
        self.assertEqual((ui.dot_row, ui.fetches), (0, 0))

    def test_second_window_has_its_own_geometry_and_queue(self):
        first = InertCinemaLayout()
        second = InertCinemaLayout(content_width=450, dot_row=1)
        first.emit(2.0)
        first.drain()
        self.assertEqual((first.measures, second.measures), (1, 0))
        second.emit(2.0)
        first.dispose()
        second.drain()
        self.assertEqual((first.measures, second.measures), (1, 1))
        self.assertEqual(second.dot_row, 1)

    def test_before_mount_does_not_lay_out_or_route(self):
        ui = InertCinemaLayout(ready=False)
        ui.emit(2.0)
        ui.drain()
        self.assertEqual((ui.measures, ui.fetches), (0, 0))


if __name__ == '__main__':
    unittest.main()
