using Fileway.App.Controls.Browser;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Documents;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App.Controls.Search;

public sealed partial class SearchResultsControl
{
    private int _processed;
    private SearchHit? _lastProcessed;
    private readonly Dictionary<Image, CancellationTokenSource> _previews = [];
    private readonly SemaphoreSlim _previewSlots = new(3);

    private void ResultType_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_disposed || Inspector is null || _rendering) return;
        ResetRows();
        QueueRender();
    }

    private void Name_Loaded(object sender, RoutedEventArgs args) => Highlight((TextBlock)sender);
    private void Name_DataContextChanged(FrameworkElement sender, DataContextChangedEventArgs args) => Highlight((TextBlock)sender);
    private void Highlight(TextBlock text)
    {
        text.TextHighlighters.Clear();
        if (text.DataContext is not SearchResultRow row || _submittedSearch is not { } submitted ||
            string.IsNullOrWhiteSpace(submitted.Query)) return;
        var highlight = new TextHighlighter
        {
            Background = ThemePalette.Brush("FwChoiceSelectionBrush", ActualTheme),
            Foreground = ThemePalette.Brush("FwTextPrimaryBrush", ActualTheme),
        };
        int start = 0;
        while ((start = row.Name.IndexOf(submitted.Query, start, StringComparison.OrdinalIgnoreCase)) >= 0)
        {
            highlight.Ranges.Add(new TextRange { StartIndex = start, Length = submitted.Query.Length });
            start += submitted.Query.Length;
        }
        if (highlight.Ranges.Count != 0) text.TextHighlighters.Add(highlight);
    }

    private void ClearInspector()
    {
        StopPreview(InspectorImage);
        Inspector.Visibility = Visibility.Collapsed;
        InspectorColumn.Width = new GridLength(0);
        InspectorName.Text = InspectorProperties.Text = InspectorPath.Text = InspectorIdentity.Text = "";
        InspectorIdentity.Visibility = Visibility.Collapsed;
    }

    private void InspectSelection()
    {
        if (SearchRecords.SelectedItem is not SearchResultRow row)
        {
            ClearInspector();
            return;
        }
        InspectorName.Text = row.Name;
        InspectorProperties.Text = row.Summary;
        InspectorPath.Text = row.Hit.Resource?.DisplayPath ?? row.DisplayPath;
        InspectorIdentity.Text = row.IdentityHint;
        InspectorIdentity.Visibility = row.IdentityVisibility;
        Inspector.Visibility = Visibility.Visible;
        InspectorScroll.ChangeView(null, 0, null, disableAnimation: true);
        LayoutInspector();
        StartPreview(InspectorImage, row);
        // Wait for the split and compact path labels to settle before revealing
        // a row near the bottom. A stale selection must never move the list.
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
        {
            if (!_disposed && !_suspended && _viewActive && SearchRecords.IsLoaded &&
                ReferenceEquals(SearchRecords.SelectedItem, row))
                SearchRecords.ScrollIntoView(row);
        });
    }

    private void DismissInspector_Click(object sender, RoutedEventArgs args)
    {
        SearchRecords.SelectedItem = null;
        SearchRecords.Focus(FocusState.Keyboard);
    }

    private void ResultArea_SizeChanged(object sender, SizeChangedEventArgs args) => LayoutInspector();
    private void LayoutInspector()
    {
        if (Inspector is null || Inspector.Visibility != Visibility.Visible) return;
        // Leave the visible results and their keyboard focus ring in the layout.
        // The host keeps at least 480 DIPs for the page, including its insets.
        var area = ResultArea.ActualWidth;
        if (area <= 0) return;
        var width = Math.Min(area * .45, Math.Clamp(area * .34, 242, 360));
        InspectorColumn.Width = new GridLength(width);
        PreviewFrame.Height = Math.Clamp(Math.Min((width - 25) * 9 / 16, ResultArea.ActualHeight - 246), 72, 184);
    }

    private void Columns_Changed(object sender, SizeChangedEventArgs args) => ArrangeColumns((Grid)sender);

    private static void ArrangeColumns(Grid grid)
    {
        var width = grid.ActualWidth;
        var scale = WorkspaceListLayout.TextScale;
        bool directory = width >= 640 * scale, modified = width >= 464 * scale, size = width >= 348 * scale;
        grid.ColumnSpacing = size ? 10 : 6;
        grid.ColumnDefinitions[0].Width = new GridLength(size ? 52 : 36);
        grid.ColumnDefinitions[2].Width = directory ? new GridLength(0.9, GridUnitType.Star) : new GridLength(0);
        grid.ColumnDefinitions[3].Width = new GridLength(size ? 80 * scale : 0);
        grid.ColumnDefinitions[4].Width = new GridLength(modified ? 144 * scale : 0);
        foreach (var element in grid.Children.OfType<FrameworkElement>())
        {
            switch (Grid.GetColumn(element))
            {
                case 1 when element is StackPanel labels:
                    foreach (var child in labels.Children.OfType<FrameworkElement>())
                        if (child.Tag is "CompactPath") child.Visibility = directory ? Visibility.Collapsed : Visibility.Visible;
                    break;
                case 2: element.Visibility = directory ? Visibility.Visible : Visibility.Collapsed; break;
                case 3: element.Visibility = size ? Visibility.Visible : Visibility.Collapsed; break;
                case 4: element.Visibility = modified ? Visibility.Visible : Visibility.Collapsed; break;
            }
        }
    }

    private void Preview_Loaded(object sender, RoutedEventArgs args)
    {
        if (sender is Image { DataContext: SearchResultRow row } image) StartPreview(image, row);
    }
    private void Preview_DataContextChanged(FrameworkElement sender, DataContextChangedEventArgs args)
    {
        var image = (Image)sender;
        StopPreview(image);
        if (image.IsLoaded && args.NewValue is SearchResultRow row) StartPreview(image, row);
    }
    private void Preview_Unloaded(object sender, RoutedEventArgs args) => StopPreview((Image)sender);
    private void StopPreview(Image image)
    {
        if (_previews.Remove(image, out var pending)) pending.Cancel();
        image.Source = null;
    }
    private void CancelPreviews()
    {
        foreach (var image in _previews.Keys.ToArray()) StopPreview(image);
    }

    private void StartPreview(Image image, SearchResultRow row)
    {
        StopPreview(image);
        image.Stretch = Stretch.Uniform;
        image.HorizontalAlignment = ReferenceEquals(image, InspectorImage) ? HorizontalAlignment.Stretch : HorizontalAlignment.Left;
        image.Height = ReferenceEquals(image, InspectorImage) ? 64 : 36;
        image.Source = FileTypePresentation.Artwork(row.Name, row.Hit.IsDirectory);
        if (_disposed || !_viewActive || _suspended || !row.HasIdentity || _files is not IThumbnailContentService service ||
            _session is not { Permissions.Download: true } session || row.Hit.Resource is not { } resource ||
            session.Account != resource.Account || SearchResultRow.TypeOf(row.Hit) is not (2 or 3)) return;
        var request = new CancellationTokenSource();
        _previews.Add(image, request);
        _ = LoadPreviewAsync(image, resource, service, request);
    }

    private async Task LoadPreviewAsync(Image image, RemoteResourceRef resource, IThumbnailContentService service, CancellationTokenSource request)
    {
        bool Current() => !_disposed && !_suspended && _viewActive && !request.IsCancellationRequested &&
            _previews.GetValueOrDefault(image) == request && _session?.Account == resource.Account &&
            _session.Permissions.Download && ReferenceEquals(_files, service);
        var token = request.Token;
        bool entered = false;
        try
        {
            await _previewSlots.WaitAsync(token);
            entered = true;
            if (!Current()) return;
            using var bitmap = await Task.Run(() => BrowserThumbnailController.DecodeAsync(service, resource, token), token);
            if (!Current()) return;
            image.Source = BrowserThumbnailController.CopyPreview(bitmap);
            var isInspector = ReferenceEquals(image, InspectorImage);
            image.HorizontalAlignment = HorizontalAlignment.Stretch;
            image.Stretch = isInspector ? Stretch.Uniform : Stretch.UniformToFill;
            image.Height = isInspector ? double.NaN : 40;
        }
        catch (Exception) { /* Keep the packaged icon. Never fall back to downloading the original file. */ }
        finally
        {
            if (entered) _previewSlots.Release();
            if (_previews.GetValueOrDefault(image) == request) _previews.Remove(image);
            request.Dispose();
        }
    }
}
