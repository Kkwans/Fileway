using Fileway.Core.Contracts;

namespace Fileway.App.Views;

internal static class CinemaSearchCopy
{
    internal const string Default = "搜索影视作品";

    internal static string Label(CinemaScope scope, CinemaHome home, CinemaDiscoveryCapabilities? capabilities)
    {
        // Fileway exposes People for a searchable local catalog. Collections alone can mean browsable, not searchable.
        if (scope.Source != CinemaSource.Fileway || home.Scope != scope || !home.CanSearch ||
            capabilities is not { People: true })
            return Default;
        return capabilities.Collections ? "搜索作品、人物或合集" : "搜索作品或人物";
    }
}
