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

    private void InspectSelection()
    {
        StopPreview(InspectorImage);
        if (SearchRecords.SelectedItem is not SearchResultRow row)
        {
            Inspector.Visibility = Visibility.Collapsed;
            InspectorColumn.Width = new GridLength(0);
            return;
        }
        InspectorName.Text = row.Name;
        InspectorProperties.Text = row.Summary;
        InspectorPath.Text = row.Hit.Resource?.DisplayPath ?? row.DisplayPath;
        InspectorIdentity.Text = row.IdentityHint;
        Inspector.Visibility = Visibility.Visible;
        LayoutInspector();
        StartPreview(InspectorImage, row);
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
        bool docked = ResultArea.ActualWidth >= 920;
        double width = Math.Min(360, Math.Max(280, ResultArea.ActualWidth * 0.34));
        InspectorColumn.Width = new GridLength(docked ? width : 0);
        Grid.SetColumn(Inspector, docked ? 1 : 0);
        Inspector.Width = docked ? double.NaN : Math.Min(ResultArea.ActualWidth, 320);
        Inspector.HorizontalAlignment = docked ? HorizontalAlignment.Stretch : HorizontalAlignment.Right;
    }

    private void Columns_Changed(object sender, SizeChangedEventArgs args)
    {
        var grid = (Grid)sender;
        bool compact = args.NewSize.Width < 640;
        grid.ColumnDefinitions[2].Width = compact ? new GridLength(0) : new GridLength(0.9, GridUnitType.Star);
        grid.ColumnDefinitions[4].Width = new GridLength(args.NewSize.Width < 450 ? 0 : 144);
        foreach (var element in grid.Children.OfType<FrameworkElement>())
        {
            if (Grid.GetColumn(element) == 2) element.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
            if (Grid.GetColumn(element) == 4) element.Visibility = args.NewSize.Width < 450 ? Visibility.Collapsed : Visibility.Visible;
            if (element is StackPanel labels)
                foreach (var child in labels.Children.OfType<FrameworkElement>())
                    if (child.Tag is "CompactPath") child.Visibility = compact ? Visibility.Visible : Visibility.Collapsed;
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
            image.Stretch = Stretch.UniformToFill;
            image.Height = ReferenceEquals(image, InspectorImage) ? 176 : 40;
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
