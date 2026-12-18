using Fileway.Core.Contracts;

namespace Fileway.App.Views;

internal static class CinemaSearchCopy
{
    internal const string Default = "搜索影视作品";

    internal static bool StateIsCurrent(CinemaScope requested, CinemaScope current, bool closed, bool canceled) =>
        !closed && !canceled && requested == current;

    internal static bool CanSearch(CinemaScope current, CinemaScope? authorized) => current == authorized;

    internal static void RemoveVisits<T>(Stack<T> history, Func<T, bool> remove)
    {
        if (!history.Any(remove)) return;
        var retained = history.Where(visit => !remove(visit)).ToArray();
        history.Clear();
        for (int i = retained.Length - 1; i >= 0; i--) history.Push(retained[i]);
    }

    internal static bool WithdrawsSearch(Exception error) => error is FilewayException
    {
        Error: { Code: ErrorCode.AuthenticationExpired or ErrorCode.PermissionDenied or ErrorCode.SourceChanged or
            ErrorCode.CredentialsUnavailable or ErrorCode.CapabilityMissing } or { HttpStatus: 401 or 403 }
    };

    internal static string Label(CinemaScope scope, CinemaHome home, CinemaDiscoveryCapabilities? capabilities)
    {
        // Fileway exposes People for a searchable local catalog. Collections alone can mean browsable, not searchable.
        if (scope.Source != CinemaSource.Fileway || home.Scope != scope || !home.CanSearch ||
            capabilities is not { People: true })
            return Default;
        return capabilities.Collections ? "搜索作品、人物或合集" : "搜索作品或人物";
    }
}
