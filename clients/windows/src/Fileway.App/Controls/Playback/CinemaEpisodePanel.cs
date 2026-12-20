using System.Globalization;
using System.Runtime.InteropServices.WindowsRuntime;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Storage.Streams;
using Windows.System;

namespace Fileway.App.Controls.Playback;

/// <summary>One bounded page of the server sequence. Only visible stills are fetched.</summary>
internal sealed class CinemaEpisodePanel : Grid, IDisposable
{
    private readonly CinemaEpisodeSequence _sequence;
    private readonly CinemaVersion _current;
    private readonly Action<CinemaItemRef> _select;
    private readonly string _key;
    private readonly ScrollViewer _scroll = new() { HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled };
    private readonly StackPanel _rows = new() { Spacing = 8 };
    private readonly TextBlock _range = new() { VerticalAlignment = VerticalAlignment.Center, FontSize = 13 };
    private readonly Button _mode = ActionButton("编号选集");
    private readonly Button _previous = ActionButton("上一组");
    private readonly Button _next = ActionButton("下一组");
    private readonly TextBox _jump = new() { PlaceholderText = "输入集数定位", MaxLength = 8 };
    private readonly SemaphoreSlim _images = new(2);
    private readonly List<(Image Image, CinemaArtwork Art)> _pending = [];
    private CancellationTokenSource _page = new();
    private ProgressBar? _progress;
    private TextBlock? _position;
    private int _positionPercent = -1;
    private PlaybackSnapshot _snapshot;
    private int _start;
    private bool _numbers, _disposed;
    private int PageSize => _numbers ? 40 : 20;
    private int _selected;

    internal CinemaEpisodePanel(CinemaEpisodeSequence sequence, CinemaVersion current, PlaybackSnapshot snapshot,
        Action<CinemaItemRef> select, Action close)
    {
        _sequence = sequence;
        _current = current;
        _snapshot = snapshot;
        _select = select;
        _key = UiPreferences.CinemaKey(current.Item.Scope.Account);
        _numbers = UiPreferences.ReadCinema(_key).Numbers;
        _selected = sequence.Episodes.ToList().FindIndex(item => item.Ref == current.Item);
        Width = 400;
        Padding = new Thickness(16);
        RowSpacing = 12;
        RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        RowDefinitions.Add(new RowDefinition());
        RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var heading = new TextBlock { Text = "选集", FontSize = 21, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center };
        var dismiss = ActionButton("关闭选集");
        dismiss.Content = new LucideIcon { IconName = "x", Width = 18, Height = 18 };
        dismiss.Click += (_, _) => close();
        _mode.Click += (_, _) =>
        {
            if (_disposed) return;
            var requested = !_numbers;
            if (UiPreferences.SetCinemaNumbers(_key, requested)) OnModeChanged(_key, requested);
            else _range.Text = "选集样式未保存，请稍后重试";
        };
        _previous.Click += (_, _) => Render(_start - PageSize);
        _next.Click += (_, _) => Render(_start + PageSize);
        _range.TextTrimming = TextTrimming.CharacterEllipsis;
        AutomationProperties.SetLiveSetting(_range, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        AddRow(0, heading, _mode, dismiss);
        AddRow(1, _range, _previous, _next);
        _scroll.Content = _rows;
        _scroll.MinHeight = 145;
        _scroll.Height = 348;
        _scroll.ViewChanged += (_, _) => LoadVisibleImages();
        _scroll.Loaded += (_, _) => LoadVisibleImages();
        SetRow(_scroll, 2);
        Children.Add(_scroll);
        var locate = ActionButton("定位");
        locate.Click += (_, _) => Locate();
        _jump.KeyDown += (_, args) =>
        {
            if (args.Key != VirtualKey.Enter) return;
            args.Handled = true;
            Locate();
        };
        AutomationProperties.SetName(_jump, "定位到指定集数");
        var playing = ActionButton("正在播放");
        playing.Click += (_, _) => { _jump.Text = ""; Render(_selected, true); };
        AddRow(3, _jump, locate, playing);
        Render(_selected);
        UiPreferences.CinemaNumbersChanged += OnModeChanged;
    }

    private void AddRow(int index, FrameworkElement first, FrameworkElement second, FrameworkElement third)
    {
        var row = new Grid { ColumnSpacing = 8 };
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        SetColumn(second, 1);
        SetColumn(third, 2);
        row.Children.Add(first);
        row.Children.Add(second);
        row.Children.Add(third);
        SetRow(row, index);
        Children.Add(row);
    }

    private static Button ActionButton(string label)
    {
        var button = new Button { Content = label, Style = SurfaceGeometry.Style("FwTextIconButtonStyle"), MinWidth = 36, Height = 36 };
        AutomationProperties.SetName(button, label);
        ToolTipService.SetToolTip(button, label);
        return button;
    }

    private void OnModeChanged(string key, bool numbers)
    {
        if (_disposed || key != _key || numbers == _numbers) return;
        _numbers = numbers;
        Render(_selected);
    }

    private void Locate()
    {
        if (int.TryParse(_jump.Text.Trim(), NumberStyles.None, CultureInfo.CurrentCulture, out int number))
        {
            int? season = _sequence.Find(_current.Item)?.SeasonNumber;
            for (int i = 0; i < _sequence.Episodes.Count; i++)
            {
                var card = _sequence.Episodes[i];
                if (card.SeasonNumber != season || (card.EpisodeNumber ?? i + 1) != number) continue;
                Render(i, true);
                return;
            }
        }
        _range.Text = "未找到该集";
        _jump.SelectAll();
        _jump.Focus(FocusState.Keyboard);
    }

    private void Render(int anchor, bool focus = false)
    {
        if (_disposed || anchor < 0 || anchor >= _sequence.Episodes.Count) return;
        _page.Cancel();
        _page.Dispose();
        _page = new CancellationTokenSource();
        var token = _page.Token;
        _progress = null;
        _position = null;
        _positionPercent = -1;
        _pending.Clear();
        _rows.Children.Clear();
        _start = anchor / PageSize * PageSize;
        int end = Math.Min(_start + PageSize, _sequence.Episodes.Count);
        string season = _sequence.Episodes[anchor].SeasonNumber is int s ? $"第 {s} 季  ·  " : "";
        _range.Text = $"{season}{_start + 1}–{end} / {_sequence.Episodes.Count}";
        _previous.IsEnabled = _start > 0;
        _next.IsEnabled = end < _sequence.Episodes.Count;
        _mode.Content = _numbers ? "详细选集" : "编号选集";
        AutomationProperties.SetName(_mode, (string)_mode.Content);
        ToolTipService.SetToolTip(_mode, (string)_mode.Content);
        Button? destination = null;
        Grid? line = null;
        for (int i = _start; i < end; i++)
        {
            var button = MakeEpisode(_sequence.Episodes[i], i);
            if (i == anchor) destination = button;
            if (!_numbers) { _rows.Children.Add(button); continue; }
            var column = (i - _start) % 5;
            if (column == 0)
            {
                line = new Grid { ColumnSpacing = 8 };
                for (int j = 0; j < 5; j++) line.ColumnDefinitions.Add(new ColumnDefinition());
                _rows.Children.Add(line);
            }
            SetColumn(button, column);
            line!.Children.Add(button);
        }
        ApplyPosition(_snapshot);
        DispatcherQueue.TryEnqueue(() =>
        {
            if (_disposed || token.IsCancellationRequested || destination is null || !IsLoaded) return;
            UpdateLayout();
            var y = destination.TransformToVisual(_rows).TransformPoint(new Windows.Foundation.Point()).Y;
            _scroll.ChangeView(null, Math.Max(0, y - (_scroll.ViewportHeight - destination.ActualHeight) / 2), null, true);
            if (focus && !destination.Focus(FocusState.Keyboard)) _range.Text = "此集暂不可用";
            LoadVisibleImages();
        });
    }

    private Button MakeEpisode(CinemaCard item, int index)
    {
        bool current = index == _selected;
        var number = item.EpisodeNumber ?? index + 1;
        var name = $"第 {number} 集";
        if (item.Title != name) name += "  " + item.Title;
        var button = ActionButton(name);
        button.IsEnabled = item.CanPlay && item.Availability == "available";
        button.HorizontalAlignment = HorizontalAlignment.Stretch;
        button.CornerRadius = new CornerRadius(10);
        button.Height = _numbers ? 44 : 88;
        button.Padding = new Thickness(6);
        var state = current ? "正在播放" : !button.IsEnabled ? "暂不可用" :
            item.Progress is > 0 and <= 1 ? $"观看至 {item.Progress:P0}" : "";
        if (current)
        {
            button.Background = ThemePalette.Brush("FwSurfaceRaisedBrush", ElementTheme.Dark);
            button.BorderThickness = new Thickness(1);
            button.BorderBrush = ThemePalette.Brush("FwPrimaryButtonBackgroundBrush", ElementTheme.Dark);
        }
        AutomationProperties.SetItemStatus(button, state);
        if (!current) button.Click += (_, _) => _select(item.Ref);
        if (_numbers)
        {
            button.Content = number.ToString(CultureInfo.CurrentCulture);
            return button;
        }
        button.HorizontalContentAlignment = HorizontalAlignment.Stretch;
        var row = new Grid { ColumnSpacing = 12, VerticalAlignment = VerticalAlignment.Center };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition());
        if ((item.Backdrop ?? item.Poster) is { } art)
        {
            var image = new Image { Width = 120, Height = 68, Stretch = Stretch.UniformToFill };
            var picture = new Grid { CornerRadius = new CornerRadius(6), Background = ThemePalette.Brush("FwSurfaceBrush", ElementTheme.Dark) };
            picture.Children.Add(new LucideIcon { IconName = "film-strip", Width = 20, Height = 20, Opacity = .5 });
            picture.Children.Add(image);
            row.Children.Add(picture);
            _pending.Add((image, art));
        }
        var details = new StackPanel { Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
        var title = new TextBlock { Text = name, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis };
        var note = new TextBlock { FontSize = 12, Opacity = .8, TextTrimming = TextTrimming.CharacterEllipsis };
        var length = item.Duration is { TotalMinutes: >= 1 } duration ? $"{(int)duration.TotalMinutes} 分钟" : "";
        note.Text = string.Join("  ·  ", new[] { length, state }.Where(text => text.Length > 0));
        details.Children.Add(title);
        if (note.Text.Length > 0) details.Children.Add(note);
        if (current || item.Progress is > 0 and <= 1)
        {
            var progress = new ProgressBar { Height = 4, Maximum = 1, Value = Math.Clamp(item.Progress ?? 0, 0, 1) };
            details.Children.Add(progress);
            if (current) { _progress = progress; _position = note; }
        }
        if (row.Children.Count > 0) SetColumn(details, 1);
        else SetColumnSpan(details, 2);
        row.Children.Add(details);
        button.Content = row;
        return button;
    }

    internal void ApplyPosition(PlaybackSnapshot snapshot)
    {
        _snapshot = snapshot;
        if (_disposed || _progress is null || _position is null || snapshot.Duration is not { TotalSeconds: > 0 } duration ||
            snapshot.ConfirmedPosition is not { } position) return;
        double value = Math.Clamp(position.TotalSeconds / duration.TotalSeconds, 0, 1);
        int percent = (int)Math.Round(value * 100);
        if (percent == _positionPercent) return;
        _positionPercent = percent;
        _progress.Value = value;
        _position.Text = $"正在播放  ·  {value:P0}";
    }

    private void LoadVisibleImages()
    {
        if (_disposed || !_scroll.IsLoaded) return;
        foreach (var pair in _pending.ToArray())
        {
            if (!pair.Image.IsLoaded) continue;
            double y = pair.Image.TransformToVisual(_scroll).TransformPoint(new Windows.Foundation.Point()).Y;
            if (y >= _scroll.ViewportHeight || y + pair.Image.Height < 0) continue;
            _pending.Remove(pair);
            _ = LoadImageAsync(pair.Image, pair.Art, _page.Token);
        }
    }

    private async Task LoadImageAsync(Image image, CinemaArtwork art, CancellationToken token)
    {
        try
        {
            await _images.WaitAsync(token);
            try
            {
                using var input = await _sequence.Service.OpenArtworkAsync(art, token);
                using var memory = new InMemoryRandomAccessStream();
                await input.CopyToAsync(memory.AsStreamForWrite(), token);
                memory.Seek(0);
                var bitmap = new BitmapImage { DecodePixelWidth = 300 };
                await bitmap.SetSourceAsync(memory).AsTask(token);
                if (!token.IsCancellationRequested && image.IsLoaded) image.Source = bitmap;
            }
            finally { _images.Release(); }
        }
        catch (Exception) { /* Missing stills never disable the authorized play action. */ }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        UiPreferences.CinemaNumbersChanged -= OnModeChanged;
        _page.Cancel();
        _page.Dispose();
        _pending.Clear();
    }
}
