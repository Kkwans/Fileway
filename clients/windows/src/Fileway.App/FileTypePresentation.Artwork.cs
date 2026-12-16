using Microsoft.UI.Xaml.Media.Imaging;

namespace Fileway.App;

internal static partial class FileTypePresentation
{
    // Icons stay packaged. Never let a display name become a local path or URI.
    internal static SvgImageSource Artwork(string name, bool isDirectory, string? mediaType = null)
    {
        string extension = Path.GetExtension(name);
        string asset = isDirectory ? "folder" : IsImage(extension, mediaType) ? "image" : IsVideo(extension, mediaType) ? "video" :
            extension.ToLowerInvariant() switch
            {
                ".xlsx" or ".xls" or ".csv" or ".tsv" => "table",
                ".md" or ".markdown" => "notebook",
                ".epub" or ".pdf" => "book",
                ".go" or ".cs" or ".js" or ".py" or ".json" or ".kt" => "code_block",
                ".txt" or ".html" or ".doc" or ".docx" or ".srt" or ".ass" => "document_text",
                _ => "document",
            };
        return new(new Uri($"ms-appx:///Assets/FileTypes/{asset}.svg"));
    }
}
