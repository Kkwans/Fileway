using Fileway.Core.Contracts;
using Microsoft.Data.Sqlite;

namespace Fileway.Infrastructure.Persistence;

public sealed partial class SqliteProfileStore
{
    public Task<BrowserPreferences?> ReadBrowserPreferencesAsync(AccountKey account, string directoryIdentity, CancellationToken cancellationToken) =>
        RunAsync<BrowserPreferences?>(connection =>
        {
            string identity = BrowserPreferencesValidation.DirectoryIdentity(account, directoryIdentity);
            // Read the optional schema and both values from one SQLite snapshot, including
            // during another store instance's first multi-select save.
            using var transaction = connection.BeginTransaction(deferred: true);
            bool extended = HasTypeFilterSets(connection, transaction);
            using var command = Command(connection, extended ? """
                SELECT p.view_mode, p.compact_grid_size, p.windows_icon_size, p.type_filter, p.sort_by, p.descending, s.filter_mask
                FROM browser_preferences AS p LEFT JOIN browser_type_filter_sets AS s
                USING (profile_id, source_revision, server_user_id, directory_identity)
                WHERE profile_id = $profile AND source_revision = $revision AND server_user_id = $user AND directory_identity = $directory
                """ : """
                SELECT view_mode, compact_grid_size, windows_icon_size, type_filter, sort_by, descending
                FROM browser_preferences
                WHERE profile_id = $profile AND source_revision = $revision AND server_user_id = $user AND directory_identity = $directory
                """, transaction);
            BindAccount(command, account);
            command.Parameters.AddWithValue("$directory", identity);
            using var reader = command.ExecuteReader();
            if (!reader.Read()) return null;
            int descending = reader.GetInt32(5);
            if (descending is not (0 or 1)) throw BrowserPreferencesValidation.Unavailable();
            var preferences = new BrowserPreferences((BrowserViewMode)reader.GetInt32(0), (BrowserIconSize)reader.GetInt32(1),
                (BrowserIconSize)reader.GetInt32(2), (BrowserFileTypeFilter)reader.GetInt32(3), (FileSortField)reader.GetInt32(4), descending == 1);
            BrowserPreferencesValidation.Validate(preferences);
            if (!extended || reader.IsDBNull(6)) return preferences;
            long mask = reader.GetInt64(6);
            if (mask is < 1 or > 127 || (mask & (mask - 1)) == 0) throw BrowserPreferencesValidation.Unavailable();
            var restored = preferences.WithTypeFilters(Enum.GetValues<BrowserFileTypeFilter>()
                .Where(type => type != BrowserFileTypeFilter.All && (mask & (1 << ((int)type - 1))) != 0));
            if (restored.TypeFilter != preferences.TypeFilter) throw BrowserPreferencesValidation.Unavailable();
            return restored;
        }, cancellationToken);

    public Task SaveBrowserPreferencesAsync(AccountKey account, string directoryIdentity, BrowserPreferences preferences, CancellationToken cancellationToken) =>
        RunAsync(connection =>
        {
            string identity = BrowserPreferencesValidation.DirectoryIdentity(account, directoryIdentity);
            BrowserPreferencesValidation.Validate(preferences);
            // Serialize authorization with the write across all store instances.
            // A retired callback cannot recreate rows after Forget or pending logout.
            using var transaction = connection.BeginTransaction(deferred: false);
            using (var saved = Command(connection, "SELECT 1 FROM saved_connections WHERE " + AccountPredicate, transaction))
            {
                BindAccount(saved, account);
                if (saved.ExecuteScalar() is null) throw BrowserPreferencesValidation.Unavailable();
            }
            using (var pending = Command(connection, "SELECT 1 FROM pending_logouts WHERE " + AccountPredicate, transaction))
            {
                BindAccount(pending, account);
                if (pending.ExecuteScalar() is not null) throw BrowserPreferencesValidation.Unavailable();
            }
            using var command = Command(connection, """
                INSERT INTO browser_preferences
                    (profile_id, source_revision, server_user_id, directory_identity, view_mode,
                     compact_grid_size, windows_icon_size, type_filter, sort_by, descending)
                VALUES ($profile, $revision, $user, $directory, $view, $grid, $icons, $filter, $sort, $descending)
                ON CONFLICT(profile_id, source_revision, server_user_id, directory_identity) DO UPDATE SET
                    view_mode = excluded.view_mode, compact_grid_size = excluded.compact_grid_size,
                    windows_icon_size = excluded.windows_icon_size, type_filter = excluded.type_filter,
                    sort_by = excluded.sort_by, descending = excluded.descending
                """, transaction);
            BindAccount(command, account);
            command.Parameters.AddWithValue("$directory", identity);
            command.Parameters.AddWithValue("$view", (int)preferences.ViewMode);
            command.Parameters.AddWithValue("$grid", (int)preferences.CompactGridSize);
            command.Parameters.AddWithValue("$icons", (int)preferences.WindowsIconSize);
            command.Parameters.AddWithValue("$filter", (int)preferences.TypeFilter);
            command.Parameters.AddWithValue("$sort", (int)preferences.SortBy);
            command.Parameters.AddWithValue("$descending", preferences.Descending ? 1 : 0);
            command.ExecuteNonQuery();
            int mask = 0;
            foreach (var type in preferences.TypeFilters) mask |= 1 << ((int)type - 1);
            if ((mask & (mask - 1)) != 0)
            {
                if (!HasTypeFilterSets(connection, transaction)) CreateTypeFilterSets(connection, transaction);
                using var selection = Command(connection, """
                    INSERT INTO browser_type_filter_sets (profile_id, source_revision, server_user_id, directory_identity, filter_mask)
                    VALUES ($profile, $revision, $user, $directory, $mask)
                    """, transaction);
                BindAccount(selection, account);
                selection.Parameters.AddWithValue("$directory", identity);
                selection.Parameters.AddWithValue("$mask", mask);
                selection.ExecuteNonQuery();
            }
            cancellationToken.ThrowIfCancellationRequested();
            transaction.Commit();
            return true;
        }, cancellationToken);

    private static bool HasTypeFilterSets(SqliteConnection connection, SqliteTransaction transaction)
    {
        using var command = Command(connection,
            "SELECT 1 FROM sqlite_schema WHERE type = 'table' AND name = 'browser_type_filter_sets'", transaction);
        return command.ExecuteScalar() is not null;
    }

    private static void CreateTypeFilterSets(SqliteConnection connection, SqliteTransaction transaction)
    {
        // Optional v9 extension. A legacy client only knows the first type. Invalidate
        // the richer selection on any explicit scalar write, even a same-value reset.
        // A new writer re-inserts its complete selection in this same transaction.
        using var command = Command(connection, """
            CREATE TABLE browser_type_filter_sets (
                profile_id TEXT NOT NULL,
                source_revision TEXT NOT NULL,
                server_user_id TEXT NOT NULL,
                directory_identity TEXT NOT NULL,
                filter_mask INTEGER NOT NULL CHECK (
                    typeof(filter_mask) = 'integer' AND filter_mask BETWEEN 1 AND 127
                    AND (filter_mask & (filter_mask - 1)) <> 0),
                PRIMARY KEY (profile_id, source_revision, server_user_id, directory_identity),
                FOREIGN KEY (profile_id, source_revision, server_user_id, directory_identity)
                    REFERENCES browser_preferences (profile_id, source_revision, server_user_id, directory_identity)
                    ON DELETE CASCADE
            ) WITHOUT ROWID;
            CREATE TRIGGER browser_type_filter_reset AFTER UPDATE OF type_filter ON browser_preferences
            BEGIN
                DELETE FROM browser_type_filter_sets
                WHERE profile_id = OLD.profile_id AND source_revision = OLD.source_revision
                  AND server_user_id = OLD.server_user_id AND directory_identity = OLD.directory_identity;
            END;
            """, transaction);
        command.ExecuteNonQuery();
    }
}
