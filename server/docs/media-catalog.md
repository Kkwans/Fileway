# Media catalog read API

The catalog API is available under `/api/media-library/v1`. Library membership
does not grant access to the source filesystem. Each published file, directory
context, NFO field, rating and artwork declaration is independently checked
against the source owner's current permissions and binding proof. Opaque IDs
are references, not authority to open a file.

## Capability discovery

Authenticated account and device sessions can call `GET /api/client-capabilities`.
On a successful response, `mediaLibraryVersion: 1` means that the server's media
catalog accepted a bounded read for the current user. The field is omitted when
the catalog is disabled or cannot currently be read; an empty catalog still
advertises version 1. A capability is not a library membership or file access
grant. Clients must continue to handle authorization and availability errors
from individual catalog requests, and must not interpret a failed capability
request as a successful response from an older server.

## Scanning multiple folders

A library can bind multiple Fileway server folders. `POST /libraries/{id}/scan-batches`
takes an `operationId`, `rulesRevision` from `/scan-support`, optional `mode`,
and `sources` containing 1–60 selected `{bindingId, expectedRevision}` entries.
Supported modes are `incremental`, `full_fill`, and `full_cover`; omission keeps
the legacy full-cover behavior. Incremental scans reuse technical evidence for
unchanged videos while still checking NFO and directory evidence. Full-fill
scans traverse and update everything without marking absent entries missing.
Full-cover additionally publishes confirmed absences as missing. All modes are
read-only with respect to source media and NFO files. The batch queues selected
roots together and returns 202 with `items`, one job per binding. An already
running job for the same binding, revision, and mode is reused. Each job has its
own progress, cancellation, and retry. Retrying the batch with the same
operation ID and inputs returns the original receipt, even if the job has
completed.

`GET /libraries/{id}/scans` lists the current library owner's recent scans,
newest first. It accepts `limit` and `cursor`, and returns `items` and
`nextCursor` when another page is available. Each row includes only its
folder's basename as `sourceLabel`. This lets another client reopen a scan
and its TMDB follow-up without the originating device's local state.

## Explicit personal state

### Exact-source viewing checkpoints

New clients can send `watchProgress: true` in a playback resolution. For an
eligible native original the response includes `watchProgress` with the
starting position in milliseconds, nullable duration, completion state,
and a sequence starting at zero. It is scoped to the exact variant and
native file timeline. `fromStart: true` clears that variant's checkpoint
when opening a new session. A completed timeline opens at zero. Weak source
identities continue to play without this session checkpoint.

`POST /playback-sessions/{session}/progress` accepts positive `sequence`,
`positionMs`, optional `durationMs`, and `ended`. The same authenticated
viewer and device session must still be authorized for the exact lease.
Repeat or older sequence numbers return the latest state. A newer session
for the variant, an explicit unwatched operation, or a source revision
change fences the old session. A normal seek to the end does not complete
viewing. Negative or out-of-range positions and invalid end events are
rejected. Old clients can omit the opt-in and use the existing lease.

Legacy file clients can still save and read bookmarks in seconds with
`PUT` and `GET /api/media/playback`. Saving a path bookmark no longer creates
or updates a catalog checkpoint, even when that file belongs to a library.
Existing bookmarks and catalog checkpoints are retained. Clients using only
file bookmarks can resume through the file API, but those saves no longer
advance Continue Watching. Use the exact playback session for catalog
progress. The separate `download-progress` route still verifies the selected
source and download identity before recording offline progress.

Home's `continue` row exposes an independently pageable `continuing` list.
Each entry includes the authorized catalog card, one exact playback variant,
position, nullable duration and an opaque checkpoint revision. Opening that
entry sends `watchProgress: true` and `continueRevision` in the playback
resolution, optionally with `fromStart`. A checkpoint that changed since
the read returns 409 before the new session can replace it.

`POST /libraries/{id}/items/{itemId}/remove-continue` takes `editionId`,
`variantId`, `bindingId` and `expectedRevision`. It retains the last
observation, suppresses the entry, and rejects further events from the
old session. An exact retry is acknowledged while that checkpoint is still
the current hidden observation. A fresh open starts from zero and can
establish a new checkpoint.

### Continuing from item details

`GET /libraries/{id}/items/{itemId}` can include an optional top-level
`continue` for a movie or video, or `seriesContinue` for a series. Only the
library owner receives these fields. Each requires a single verified,
in-progress native timeline. Incomplete checks, conflicting candidates,
hidden or stale progress, and unavailable sources can all cause omission.
Older servers may omit both fields. Absence does not imply an unwatched
item. Clients can still show the usual version or episode chooser.

Both fields contain `positionMs`, `durationMs`, an opaque `revision` and a
`variant` with `itemId`, `editionId`, `variantId`, `bindingId`,
`sourceFileId`, `displayName`, `fileRevision`, `identityEpoch`,
`mappingRevision`, `weakIdentity` and `availability`. Movie or video
duration can be null. Series continuation requires a known duration,
a position before the end and an independently playable single episode.
The eight order fields are direct members of `seriesContinue`.

- `seriesId`, `seasonId`, `episodeId` and `orderId` (1–128 ASCII letters,
  digits, underscores or hyphens)
- `orderRevision` and `seriesStructureRevision` (positive integers)
- `seasonNumber` (0–999) and `episodeNumber` (1–9999)

To continue, call `POST /libraries/{id}/items/{itemId}/playback-resolutions`
with the variant's `itemId` in the path. For a series this is the episode ID.
Send its `editionId`, `variantId`, `bindingId`, `watchProgress: true` and
the returned `revision` as `continueRevision`. For `seriesContinue`, copy
only the eight order fields above into a nested `seriesOrder` object.
Supplying `seriesOrder` requires both progress opt-in and a checkpoint
revision. Null, incomplete or unknown order fields, or an episode ID that
disagrees with the path, result in 400. Requests omitting `seriesOrder`
retain the existing playback behavior.

The server checks the checkpoint and requested order in the same transaction
before changing the progress writer. A changed checkpoint returns 409
`watch_checkpoint_changed`. A stale episode position, order, series
structure or independent mapping can return 409 `series_order_changed`.
Refresh the detail and confirm the target again on either conflict. Keep
the order check when retrying a series continuation.

### Item state

`GET /libraries/{id}/items/{itemId}/user-state` returns the current actor's
`favorite`, nullable `manualWatched`, `revision`, and `watchResetRevision`.
An untouched item is `false`, `null`, `0`, `0`: null means no manual decision,
not a conclusion about playback. State is keyed by account and the exact
library item; no cross-library identity merge, edition propagation, implicit
completion, resume position or legacy file history is inferred.

`PATCH` to the same route takes `operationId`, `expectedRevision`, and at
least one of `favorite` or `manualWatched` as an explicit boolean. The caller
must use the revision from a fresh read. Every explicit `manualWatched: false`
advances the separate reset revision, including another explicit reset when
already false; an exact retry of the same operation returns its original
receipt without advancing it. Reusing an operation ID with different inputs
or a stale expected revision returns 409 `revision_conflict`. A receipt is not
a fresh read; refresh after resolving an unknown outcome.

Account and media-device sessions can change only their own state. Every read,
write and receipt replay rechecks active membership, sharing policy and live
item/source visibility. Archived, hidden or revoked content returns 404 before
the write. If a write commits but post-write authority or identity revalidation
fails, the response is 503 `write_outcome_unknown` without the resource state;
the caller must preserve the operation ID and use the same request only after
the user explicitly resolves or retries it. A transport failure can likewise
leave the outcome unknown. No personal state is emitted to the shared catalog
outbox in this slice.

Authorized cards and complete item details include `userState` and advertise
`canActions.favorite` and `canActions.markWatched`. Home capability
`manualUserState` describes this item-level feature. `watchState` describes
watch sessions and the Continue Watching row. The favorites row and
`favorite=true` browse filter use the current account's own state.

## Home and browse

- `GET /home` returns visible libraries, a hero descriptor and independent
  `continue`, `recently-added` and `recently-updated-series` rows. It advertises
  search and collection availability in `capabilities`. `state` can be
  `no_libraries`, `empty_library`, `scanning`,
  `ready`, `partial`, `source_offline` or `restricted`.
- `GET /home/rows/{rowId}` continues `hero`, `recently-added`,
  `recently-updated-series`, `unmatched`, `continue` or `favorites`. A
  `nextCursor` is only valid for its originating row.
- `GET /catalog/items` supports optional `libraryId`, `structureKind`
  (`movie`, `series`, `video`), `matchState`, `sort` (`id`, `newest`,
  `updated`, `title`, `released`, `rating`), `limit` (1–100, default 20), `cursor`, `q`, `genre`,
  `country`, `yearFrom` and `yearTo`. Unsupported filter parameters are
  rejected instead of silently returning unfiltered results. Genre and
  country use exact normalized matches against authorized metadata; years
  are inclusive and bounded to 1800–2199. `updated` is restricted to series.
  Extended ordering and account/source filters are capability-negotiated;
  see the [catalog query contract](../../docs/media-library-api.md#catalog-query-capabilities)
  for stable snapshots, facets, source validation and capacity limits.

Pages return `items`, `pageState`, `hasMore`, an opaque `revision`, and a
`nextCursor` when there is more work. A `partial` page, including an empty
one, is not an empty library: continue with its cursor. A home row can also be
`preparing` when another row exhausted the home request's candidate budget;
fetch its row endpoint separately. A normal `ready` page may have `hasMore`.
The recently updated series order is computed from the earliest stable
collection time of each **currently visible** episode, taking the latest of
those times. Hidden episodes do not affect the returned time or order. If the
bounded authorized sort cannot complete, that row is `deferred` and does not
present an incomplete ranking.

New cursors are authenticated and encrypted, bind the actor, device session,
query, visible library revisions and live owner policy, and expire after 15
minutes. Invalid, stale and expired cursors return `cursor_invalid` (400),
`cursor_stale` (409) and `cursor_expired` (410). Changes to the query or its
limit require a new cursor. Requests recheck current authority before
publication. The legacy library-item list retains its earlier cursor contract.
Ordinary scan progress and unrelated new entries do not invalidate an
ID/newest continuation. Entries newly inserted before its keyset position are
picked up on refresh. A pending item is fenced by its own revisions, season
pages bind their order ID/revision, and update-sorted pages fence the already
returned authorized ordering prefix rather than the global scan watermark.

Cards use stable `{libraryId,itemId}` references. Missing images, ratings,
duration, year and counts are null, never invented. Movie presentation from an
existing video item requires a current, unambiguous movie NFO whose source is
authorized for this request; otherwise it remains a playable unmatched video.
The underlying item and playback identifiers are unchanged. Hero includes
only currently confirmed and visible movies or series. `canActions` and
`actionReasons` reflect the actual role and credential scope: TV media-only
sessions cannot claim metadata or library-management writes. Available
watch-state and matching actions depend on the negotiated server capabilities.

## Identification evidence

`GET /libraries/{id}/items/{itemId}/identification` returns the current
authorized display title, structure and match state with item and structure
revisions. The first page includes up to 20 visible typed external IDs.
Continue through the existing `external-ids` route using
`externalIdsNextCursor` and `itemRevision`.

For a leaf item, `file` can describe filename evidence from the selected
visible source, including title/year hints, parsed season/episode numbers,
explicit provider ID hints and review reasons. This is local identification
evidence. A series or season never uses a descendant's filename as its own
evidence. A revoked NFO stops contributing IDs and classification even if
the associated video is still visible. The response contains no source
locator, credential or provider request.

### Explicit series mapping

An authorized editor can use `POST /libraries/{id}/items/{itemId}/mapping-previews`
with `action: assign_series`, an operation ID, item and structure revisions,
an explicit season number and ordered episode numbers. Choose an existing
`seriesId` or a new series title; a new TMDB series may instead supply
`kind: series` and its `externalId`, under the library's enabled provider policy.
The preview returns its expiry, affected mapping, retained manual fields and
whether a combined file has independent starts. Confirmation uses
`POST .../mapping-commands` with a new operation ID and the preview ID.
`POST .../mapping-undo` accepts the returned mapping revision and a new operation
ID; subsequent edits can make the undo conflict. Identification exposes a
currently available `undoMappingRevision` to authorized editors.

This slice accepts a single unmatched video with one file and one active
binding and unoccupied episode positions. Other shapes return
`mapping_shape_unsupported` instead of inferring a merge or split. The original
file, variant and playback state remain attached; a combined file does not
acquire invented episode offsets. Expired unconfirmed previews are removed when
a later preview is created; committed previews remain available for authorized
operation-receipt replay. This server interface does not imply that a client
has implemented the corresponding interaction.

## Series and playback

Each catalog card can carry an authorized poster in `artwork` and a separate
landscape image in `backdrop`. Both are optional; their URLs use the existing
authenticated artwork endpoint and its source authorization.

- `GET /libraries/{id}/items/{series}/seasons` returns authorized seasons in
  local order, including season 0 as specials. Authorized season details use
  the matched provider's localized name, overview and first-air date when
  available; missing values retain the local season presentation. A confirmed
  season poster is served through the same authorized artwork endpoint.
- `GET /libraries/{id}/items/{series}/episodes?seasonId=...` returns an
  authorized, numbered episode page. An optional `orderId` must match the
  returned local order. Each episode's nullable `overview` is its authorized
  local or matched-provider plot, subject to the same metadata precedence and
  explicit clears as the detail response, with a UTF-8-safe 4096-byte preview limit;
  the full plot remains in item details. Nullable `progress` is a number
  from 0 to 1 for the current viewer's most recent verifiable checkpoint on
  one independently playable, single-episode file. It is never combined across
  versions or accounts; an unavailable or changed timeline, a combined file,
  missing duration, or an incomplete bounded check leaves it null. A confirmed
  natural completion reports 1. Nullable `progressUpdatedAt` is the same
  checkpoint's positive Unix timestamp in milliseconds; it is returned only
  with `progress`. Both routes accept `limit` and their own opaque
  `cursor`. A parent or season that has no authorized descendant or
  independently authorized local context is not found.
- `GET /libraries/{id}/items/{series}/episode-counts` optionally accepts
  `seasonId`. It counts distinct visible episode IDs, never file variants.
  Offline entries with a valid proof remain collected; revoked entries do
  not. Specials are separate from regular episodes. Unknown provider totals
  remain null. `countState=ready` means the bounded authorized traversal
  completed; `deferred` means no background task is running and no partial
  count is presented. Cards perform a smaller bounded pass and provide this
  endpoint so ordinary long series can obtain a separate exact count. Larger
  traversals can remain deferred; the paged episode list remains usable.

For a combined file, the episode response reports `playMode=combined_file`,
`independentStart=false`, viewer-visible `coveredEpisodeIds`, and a label. It
does not invent a start offset. A `coverageState` of `partial` or `deferred`
means the complete visible set has not yet been established.

The existing playback-resolution response retains `url`, an origin-relative
path including the configured server `BaseURL`, for existing Web/direct HTTP
consumers. Its additional `endpoint` is service-relative and always begins
`/api/...`; Native Broker consumers join it with their configured server base
path once. Do not prepend the base path to `url` or use `endpoint` as a host.
Neither catalog cards nor this document contain playback leases.
