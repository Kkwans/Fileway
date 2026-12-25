using System.Globalization;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Documents;
using Windows.Foundation;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    // Preserve the reading state when playback refreshes the same detail.
    private CinemaItemRef? _expandedSynopsis;

    private sealed class DetailSynopsis : Panel
    {
        private const int PreviewLines = 3;
        private const string Ellipsis = "\u2060…\u00A0";
        private readonly string _overview;
        private readonly bool _english;
        private readonly TextBlock _paragraph = CreateParagraph();
        private readonly Run _body = new();
        private readonly Hyperlink _toggle = new();
        private readonly Run _caption = new();
        private bool _expanded;
        private int[]? _boundaries;
        private string? _preview;
        private (double Width, double Size, string Font, string Language, FlowDirection Direction) _layout;

        internal DetailSynopsis(string overview, bool english, bool expanded, Action<bool> remember)
        {
            _overview = overview;
            _english = english;
            _expanded = expanded;
            AutomationProperties.SetAutomationId(_paragraph, "CinemaDetailSynopsis");
            AutomationProperties.SetAutomationId(_toggle, "CinemaToggleSynopsis");
            _paragraph.Inlines.Add(_body);
            _toggle.Inlines.Add(_caption);
            _toggle.Click += (_, _) =>
            {
                _expanded = !_expanded;
                remember(_expanded);
                ShowText();
            };
            Children.Add(_paragraph);
        }

        private static TextBlock CreateParagraph() => new()
        {
            TextWrapping = TextWrapping.Wrap,
            LineStackingStrategy = LineStackingStrategy.BlockLineHeight,
            IsTextSelectionEnabled = true,
            // The off-tree measurement and on-screen paragraph use the same
            // effective type size even when only the latter has a XamlRoot.
            IsTextScaleFactorEnabled = false,
        };

        internal void UpdateTypography(double scale, bool highContrast)
        {
            _paragraph.FontSize = 15 * scale;
            _paragraph.LineHeight = Math.Ceiling(26 * scale);
            if (highContrast)
            {
                _paragraph.ClearValue(TextBlock.ForegroundProperty);
                _toggle.ClearValue(TextElement.ForegroundProperty);
            }
            else
            {
                _paragraph.Foreground = HeroSynopsisBrush;
                _toggle.Foreground = HeroAccentBrush;
            }
        }

        protected override Size MeasureOverride(Size availableSize)
        {
            var layout = (availableSize.Width, _paragraph.FontSize, _paragraph.FontFamily.Source,
                _paragraph.Language, _paragraph.FlowDirection);
            if (layout != _layout && availableSize.Width > 0)
            {
                _layout = layout;
                _preview = MeasurePreview(availableSize.Width);
                ShowText();
            }
            _paragraph.Measure(availableSize);
            return _paragraph.DesiredSize;
        }

        protected override Size ArrangeOverride(Size finalSize)
        {
            _paragraph.Arrange(new Rect(0, 0, finalSize.Width, finalSize.Height));
            return finalSize;
        }

        // Join the two Han characters as one action. The non-breaking space
        // immediately before the link keeps it with the preceding text.
        private string Expand => _english ? "Expand" : "展\u2060开";
        private string Collapse => _english ? "Collapse" : "收\u2060起";

        private void ShowText()
        {
            bool hasLink = _paragraph.Inlines.Count > 1;
            if (_preview == null)
            {
                if (hasLink)
                {
                    if (_toggle.FocusState == FocusState.Keyboard) _paragraph.Focus(FocusState.Keyboard);
                    _paragraph.Inlines.Remove(_toggle);
                }
                _body.Text = _overview;
                return;
            }

            // Keep the live Hyperlink in place across a toggle, including keyboard focus.
            _body.Text = _expanded ? _overview + "\u00A0" : _preview;
            _caption.Text = _expanded ? Collapse : Expand;
            AutomationProperties.SetName(_toggle, _expanded
                ? _english ? "Collapse synopsis" : "收起剧情简介"
                : _english ? "Expand synopsis" : "展开剧情简介");
            if (!hasLink) _paragraph.Inlines.Add(_toggle);
        }

        private string? MeasurePreview(double width)
        {
            // Resolve overflow before arranging any shelf. Never publish probe
            // text to the live paragraph or infer line count from character count.
            var limit = new Size(width, double.PositiveInfinity);
            var probe = CreateParagraph();
            probe.FontFamily = _paragraph.FontFamily;
            probe.FontSize = _paragraph.FontSize;
            probe.LineHeight = _paragraph.LineHeight;
            probe.Language = _paragraph.Language;
            probe.FlowDirection = _paragraph.FlowDirection;
            var candidate = new Run { Text = _overview };
            probe.Inlines.Add(candidate);
            probe.MaxLines = PreviewLines;
            probe.Measure(limit);
            double height = probe.DesiredSize.Height;
            probe.MaxLines = PreviewLines + 1;
            probe.Measure(limit);
            if (probe.DesiredSize.Height <= height) return null;

            probe.Inlines.Add(new Hyperlink { Inlines = { new Run { Text = Expand } } });
            _boundaries ??= StringInfo.ParseCombiningCharacters(_overview);
            int low = 0, high = _boundaries.Length - 1;
            while (low < high)
            {
                int mid = low + (high - low + 1) / 2;
                candidate.Text = _overview[.._boundaries[mid]].TrimEnd() + Ellipsis;
                probe.Measure(limit);
                if (probe.DesiredSize.Height <= height) low = mid;
                else high = mid - 1;
            }

            // Prefer a complete word unless the word itself exceeds the preview.
            int cut = _boundaries[low];
            int word = cut;
            while (word > 0 && char.IsAsciiLetterOrDigit(_overview[word - 1]) &&
                char.IsAsciiLetterOrDigit(_overview[word])) word--;
            if (word > 0) cut = word;
            return _overview[..cut].TrimEnd().TrimEnd('…', '，', '、', '（', '《', '“', '「', '【', '(', ',') + Ellipsis;
        }
    }
}
