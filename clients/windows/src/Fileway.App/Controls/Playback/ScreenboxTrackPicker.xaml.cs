// Screenbox CompositeTrackPicker structure adapted to Fileway (6870eb0, GPL-3.0).
using Fileway.Core.Contracts;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Data;

namespace Fileway.App.Controls.Playback;

public sealed partial class ScreenboxTrackPicker : UserControl
{
    private readonly MediaTrackKind _kind;
    private readonly Action<long?> _select;
    private readonly Action _addSubtitle;
    private bool _updating;
    private bool _populated;
    private bool _revealQueued;
    private ListViewItem? _confirmed;
    private MediaTrack[] _previous = [];

    internal event EventHandler? TrackLayoutChanged;

    public ScreenboxTrackPicker(MediaTrackKind kind, IReadOnlyList<MediaTrack> tracks, Action<long?> select, Action addSubtitle)
        : this(kind, tracks, select, addSubtitle, null) { }

    internal ScreenboxTrackPicker(MediaTrackKind kind, IReadOnlyList<MediaTrack> tracks, Action<long?> select,
        Action addSubtitle, Action? remoteSubtitle)
    {
        _kind = kind; _select = select; _addSubtitle = addSubtitle;
        InitializeComponent();
        Loaded += (_, _) => QueueRevealConfirmedTrack();
        Heading.Text = kind == MediaTrackKind.Audio ? "音轨" : "字幕";
        SubtitleActions.Visibility = kind == MediaTrackKind.Subtitle ? Visibility.Visible : Visibility.Collapsed;
        if (remoteSubtitle is not null && kind == MediaTrackKind.Subtitle)
        {
            RemoteSubtitleButton.Visibility = Visibility.Visible;
            RemoteSubtitleButton.Click += (_, _) => remoteSubtitle();
        }
        ApplyTracks(tracks);
    }

    internal bool TryFocusInitialControl(FocusState focusState)
    {
        if (!IsLoaded || XamlRoot is null) return false;
        if ((_confirmed ?? Tracks.Items.FirstOrDefault() as ListViewItem) is { } item)
        {
            Tracks.ScrollIntoView(item);
            if (!item.IsLoaded) Tracks.UpdateLayout();
            if (item.IsLoaded && item.Focus(focusState)) return true;
        }
        return Tracks.Items.Count > 0 && Tracks.Focus(focusState)
            || SubtitleActions.Visibility == Visibility.Visible && AddSubtitleButton.Focus(focusState);
    }

    public void ApplyTracks(IReadOnlyList<MediaTrack> tracks)
    {
        var filtered = tracks.Where(track => track.Kind == _kind).ToArray();
        if (_populated && _previous.SequenceEqual(filtered)) return;
        var selected = filtered.FirstOrDefault(track => track.Selected);
        var revealExternal = selected is { Kind: MediaTrackKind.Subtitle, External: true } &&
            _previous.FirstOrDefault(track => track.Selected)?.Id != selected.Id;
        if (_populated && _previous.Length == filtered.Length && _previous.Zip(filtered).All(pair =>
            (pair.First with { Selected = false }) == (pair.Second with { Selected = false })))
        {
            _previous = filtered;
            var selectedId = selected?.Id;
            _confirmed = Tracks.Items.OfType<ListViewItem>().FirstOrDefault(item =>
                item.Tag is long id ? id == selectedId : selectedId is null && _kind == MediaTrackKind.Subtitle);
            _updating = true; Tracks.SelectedItem = _confirmed; _updating = false;
            if (revealExternal) QueueRevealConfirmedTrack();
            return;
        }
        bool english = Localization.IsEnglish;
        _populated = true;
        _previous = filtered; _updating = true;
        Tracks.Items.Clear(); _confirmed = null;
        if (_kind == MediaTrackKind.Subtitle)
        {
            var off = MakeItem("关闭字幕", null, null, english);
            Tracks.Items.Add(off);
            if (!filtered.Any(track => track.Selected)) _confirmed = off;
        }
        var labels = PlaybackTrackLabelPolicy.DescribeMenu(filtered, english);
        for (int i = 0; i < filtered.Length; i++)
        {
            var track = filtered[i];
            var (name, metadata) = labels[i];
            var item = MakeItem(name, metadata, track.Id, english);
            Tracks.Items.Add(item);
            if (track.Selected) _confirmed = item;
        }
        Tracks.SelectedItem = _confirmed;
        _updating = false;
        TrackLayoutChanged?.Invoke(this, EventArgs.Empty);
        if (revealExternal) QueueRevealConfirmedTrack();
    }

    private void QueueRevealConfirmedTrack()
    {
        if (!IsLoaded || _revealQueued) return;
        _revealQueued = DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () =>
        {
            _revealQueued = false;
            if (Tracks.IsLoaded && _confirmed is { } row) Tracks.ScrollIntoView(row);
        });
    }

    private ListViewItem MakeItem(string title, string? detail, long? id, bool english)
    {
        var panel = new StackPanel { Spacing = 4, Margin = new Thickness(0, 6, 0, 6) };
        panel.Children.Add(new TextBlock { Text = title, TextTrimming = TextTrimming.CharacterEllipsis, FontSize = 14 });
        if (!string.IsNullOrWhiteSpace(detail))
            panel.Children.Add(new TextBlock
            {
                Text = detail,
                FontSize = 12,
                Style = (Style)Tracks.Resources["TrackMetadataStyle"],
                TextTrimming = TextTrimming.CharacterEllipsis
            });
        var row = new Grid { ColumnSpacing = 8 };
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(16) });
        row.Children.Add(panel);
        var item = new ListViewItem { Content = row, Tag = id, MinHeight = 48, HorizontalContentAlignment = HorizontalAlignment.Stretch };
        var mark = new FontIcon
        {
            Glyph = "\uE73E",
            FontSize = 12,
            Style = (Style)Tracks.Resources["TrackSelectionGlyphStyle"],
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            IsHitTestVisible = false,
            IsTabStop = false
        };
        mark.SetBinding(UIElement.VisibilityProperty, new Binding
        {
            Source = item,
            Path = new PropertyPath(nameof(ListViewItem.IsSelected)),
            Mode = BindingMode.OneWay,
            Converter = new FwBoolToVisibilityConverter()
        });
        AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);
        Grid.SetColumn(mark, 1);
        row.Children.Add(mark);
        ToolTipService.SetToolTip(item, PlaybackTrackLabelPolicy.ToolTip(title, detail));
        AutomationProperties.SetName(item, PlaybackTrackLabelPolicy.AutomationName(title, detail, english));
        return item;
    }

    private void Tracks_SelectionChanged(object sender, SelectionChangedEventArgs args)
    {
        if (_updating || Tracks.SelectedItem is not ListViewItem item) return;
        var id = item.Tag is long value ? value : (long?)null;
        // Do not announce an optimistic selection as engine-confirmed.
        _updating = true; Tracks.SelectedItem = _confirmed; _updating = false;
        _select(id);
    }
    private void AddSubtitle_Click(object sender, RoutedEventArgs args) => _addSubtitle();
}
