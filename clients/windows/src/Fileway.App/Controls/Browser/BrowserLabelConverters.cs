using Microsoft.UI.Xaml.Data;

namespace Fileway.App.Controls.Browser;

// The underlying commands keep their current selection for accessibility,
// localization, and the narrow layout. Only shorten the visible wide labels.
public sealed partial class BrowserCommandLabelConverter : IValueConverter
{
    public object Convert(object value, Type targetType, object parameter, string language)
    {
        var english = Localization.IsEnglish;
        if (parameter is "Sort") return english ? "Sort" : "排序";
        return value is "全部类型" or "All types" ? (english ? "Filter" : "筛选") : value;
    }

    public object ConvertBack(object value, Type targetType, object parameter, string language) =>
        throw new NotSupportedException();
}
