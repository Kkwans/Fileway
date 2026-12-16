using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices
{
    private void RememberActions(CinemaItemRef item, JsonElement row)
    {
        var allowed = Member(row, "canActions");
        var collection = Member(row, "officialCollection");
        var actions = new DiscoveryActions(CinemaFlag(allowed, "favorite"), CinemaFlag(allowed, "removeFromContinue"),
            collection.ValueKind != JsonValueKind.Object ? null : BindSubject(new CinemaCollectionRef(item.Scope,
                item.LibraryId, IdOf(collection, "id"), TextOf(collection, "name"), [])));
        if (actions.Favorite && Member(row, "userState") is { ValueKind: JsonValueKind.Object } state)
            actions.Current = ReadFavorite(item, state);
        _discoveryActions.Add(item, actions);
    }

    private static CinemaFavoriteState ReadFavorite(CinemaItemRef item, JsonElement state)
    {
        if (Member(state, "favorite").ValueKind is not (JsonValueKind.True or JsonValueKind.False) ||
            Number(state, "revision") is not (>= 0 and long revision)) throw InvalidResponse();
        return new(item, CinemaFlag(state, "favorite"), revision);
    }

    private DiscoveryActions FavoriteActions(CinemaItemRef item)
    {
        if (!RequireDiscovery(item.Scope).Capabilities.Favorites) throw UnsupportedDiscovery();
        if (!_discoveryActions.TryGetValue(item, out var actions) || !actions.Favorite)
            throw Safe(ErrorCode.PermissionDenied, "当前作品不允许修改收藏。");
        return actions;
    }

    public CinemaFavoriteState? GetFavorite(CinemaCard card)
    {
        if (!GetDiscoveryCapabilities(card.Ref.Scope).Favorites ||
            !_discoveryActions.TryGetValue(card.Ref, out var actions) || !actions.Favorite) return null;
        lock (_gate) return actions.Current;
    }

    private CinemaFavoriteState PublishFavorite(DiscoveryActions actions, CinemaFavoriteState state)
    {
        lock (_gate)
        {
            _ = CinemaState(state.Item.Scope);
            if (actions.Current is { } current && current.Revision > state.Revision) return current;
            actions.Current = state;
            return state;
        }
    }

    public async Task<CinemaFavoriteState> GetFavoriteAsync(CinemaItemRef item, CancellationToken cancellationToken)
    {
        var actions = FavoriteActions(item);
        var data = await CinemaReadAsync(item.Scope, ItemPath(item) + "/user-state", cancellationToken).ConfigureAwait(false);
        return PublishFavorite(actions, ReadFavorite(item, data));
    }

    private async Task<JsonElement> DiscoveryWriteAsync(CinemaItemRef item, string method, string action, object body,
        int status, CancellationToken token)
    {
        bool dispatched = false;
        try
        {
            var response = await SessionRequestAsync(CinemaState(item.Scope), new { method, endpoint = ItemPath(item) + action, body },
                false, HostCallSafety.Mutation, token, authorizeSend: () => dispatched = true).ConfigureAwait(false);
            RequireExactStatus(response, status);
            _ = CinemaState(item.Scope);
            if (status == 204) return default;
            using var data = ParseBody(response);
            return data.RootElement.Clone();
        }
        catch (FilewayException ex) when (dispatched && ex.Error.HttpStatus is not (>= 400 and < 500 and not 408))
        {
            throw new FilewayException(UnknownMutationError(ex.Error.HttpStatus));
        }
    }

    public async Task<CinemaFavoriteState> SetFavoriteAsync(CinemaFavoriteState current, bool favorite,
        CancellationToken cancellationToken)
    {
        var item = current.Item;
        var actions = FavoriteActions(item);
        lock (_gate)
        {
            if (!ReferenceEquals(current, actions.Current)) throw CinemaChanged();
        }
        if (current.Favorite == favorite) return current;
        var body = new { operationId = Guid.NewGuid().ToString("N"), expectedRevision = current.Revision, favorite };
        try
        {
            var data = await DiscoveryWriteAsync(item, "PATCH", "/user-state", body, 200, cancellationToken).ConfigureAwait(false);
            var updated = ReadFavorite(item, data);
            if (updated.Favorite != favorite || updated.Revision != current.Revision + 1)
                throw new FilewayException(UnknownMutationError());
            return PublishFavorite(actions, updated);
        }
        catch (FilewayException error) when (error.Error.Code is ErrorCode.OutcomeUnknown or ErrorCode.ProtocolMismatch)
        {
            // A dropped response may have followed commit. Read this exact
            // item's live user state. Never repeat a mutation to find out.
            try
            {
                if (!cancellationToken.IsCancellationRequested)
                {
                    var observed = await GetFavoriteAsync(item, cancellationToken).ConfigureAwait(false);
                    if (observed.Revision > current.Revision && observed.Favorite == favorite) return observed;
                }
            }
            catch (FilewayException) { /* No verified read-back. */ }
            throw new FilewayException(UnknownMutationError(error.Error.HttpStatus));
        }
    }

    public bool CanRemoveContinue(CinemaVersion version)
    {
        var item = version.Item;
        if (item.Scope.Source != CinemaSource.Fileway || !_cinemaVersions.TryGetValue(version, out var binding) ||
            binding is not LocalBinding { Weak: false, Checkpoint: not null } ||
            !_discoveryActions.TryGetValue(item, out var actions) || !actions.Remove) return false;
        var state = CinemaState(item.Scope);
        lock (_gate)
        {
            return _discoveryAccess.TryGetValue(state, out var access) && access.WatchState &&
                _cinemaHistory.TryGetValue(state, out var history) && history.Versions.TryGetValue(item, out var current) &&
                ReferenceEquals(current, version);
        }
    }

    public async Task RemoveContinueAsync(CinemaVersion version, CancellationToken cancellationToken)
    {
        if (!CanRemoveContinue(version) || !_cinemaVersions.TryGetValue(version, out var value) || value is not LocalBinding binding)
            throw CinemaChanged();
        var item = version.Item;
        try
        {
            await DiscoveryWriteAsync(item, "POST", "/remove-continue", new
            {
                editionId = binding.Edition, variantId = version.Id, bindingId = binding.Binding, expectedRevision = binding.Checkpoint,
            }, 204, cancellationToken).ConfigureAwait(false);
        }
        catch (FilewayException error) when (error.Error.Code == ErrorCode.OutcomeUnknown)
        {
            bool verified = false;
            try
            {
                if (!cancellationToken.IsCancellationRequested)
                    verified = await ConfirmContinueAbsentAsync(version, binding, cancellationToken).ConfigureAwait(false);
            }
            catch (FilewayException) { /* Lost authority or partial data cannot confirm removal. */ }
            if (!verified) throw;
        }
        finally
        {
            // Do not let an old completion erase a newer checkpoint.
            lock (_gate)
            {
                if (_sessions.TryGetValue(item.Scope.Account, out var state) && state.Session.Id == item.Scope.SessionId &&
                    _cinemaHistory.TryGetValue(state, out var history) && history.Versions.TryGetValue(item, out var current) &&
                    ReferenceEquals(current, version)) history.Versions.Remove(item);
            }
        }
    }

    private async Task<bool> ConfirmContinueAbsentAsync(CinemaVersion version, LocalBinding binding, CancellationToken token)
    {
        // This API has no individual removal receipt. Only confirm the
        // observable result on a complete list and a still-accessible file.
        var data = await CinemaReadAsync(version.Item.Scope, CinemaRoot + "/home/rows/continue", token).ConfigureAwait(false);
        if (TextOf(data, "id") != "continue" || TextOf(data, "state") != "ready" ||
            Member(data, "hasMore").ValueKind != JsonValueKind.False || OptionalText(data, "nextCursor") is not null) return false;
        var row = LocalRow(version.Item.Scope, data);
        if (row.Page.Items.Any(x => x.Ref == version.Item) ||
            row.Page.Items.Count != RowsOf(data, "continuing").Count()) return false;
        var page = await GetVersionsAsync(version.Item, null, token).ConfigureAwait(false);
        return page.Items.Any(v => v.Id == version.Id && v.Availability == "available" &&
            _cinemaVersions.TryGetValue(v, out var now) && now == (binding with { Checkpoint = null }));
    }
}
