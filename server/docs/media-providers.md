# Media provider configuration

These authenticated account routes are under `/api/media-library/v1`. Device
media credentials cannot manage provider configuration. Configuration performs
no provider request and does not grant access to a library's files. The normal
catalog and local NFO paths continue to work when no credential vault exists.

`GET /provider-status` returns `credentialStoreAvailable`,
`candidateSearchAvailable`, `matchConfirmationAvailable` and `networkJobsAvailable`. A connection with
`status: "configured"` has a sealed credential recorded. Its acceptance by the
provider is established by an authorized request. `networkJobsAvailable` is
true when the server has a running catalog coordinator and a configured provider
vault and transport. Without a protected vault
key, credential writes return 503 `credential_store_unavailable`.

`GET /provider-connections?limit=50&cursor=...` lists the caller's personal
connections and instance connections explicitly granted to that user or an
accessible owned/editor library. Instance administrators can see instance
connections, never another user's personal connection. Pages return `items` and
optional `nextCursor`. Values expose only ID, provider, owner kind, optional
owning user ID, status and revision; neither token, ciphertext, fingerprint,
vault key nor provider URL is returned.

`POST /provider-connections` takes `operationId`, `ownerKind` (`user` or
`instance`) and a TMDB API read-access `token`. Personal ownership is always
the authenticated actor; creating an instance connection requires a current
instance administrator. `PUT /provider-connections/{connectionId}` rotates the
token with `operationId`, `expectedRevision` and `token`. `DELETE` on the same
route takes `operationId` and `expectedRevision`, marks the connection missing
and clears its current sealed envelope. Clearing does not promise physical
erasure from SQLite WAL pages or backups. No library silently switches to a
different connection after clear or failure.

`POST /provider-connections/{connectionId}/check` checks an already saved
connection with TMDB's configuration request. Only the credential manager can
run it. No key is returned or changed. Success returns `connectionId`,
`revision`, and `reachable: true`. A rejected key returns 422
`provider_credentials_rejected`.

Only an instance administrator may `GET`, `PUT` or `DELETE`
`/provider-connections/{connectionId}/grants`. PUT grants and DELETE revokes;
the body takes `operationId`, `expectedRevision` and exactly one of `userId`
or `libraryId`. The target must exist. Revocation is retained as a tombstone
and changes the connection revision, fencing jobs using an older grant.
The GET result is paged using `limit`, `afterKind` and `afterId`; returned
`nextKind` and `nextId` are used together. A connection grant never grants
membership in that library or permission to open its files.

`GET /libraries/{id}/metadata-policy` is available to the owner and authorized
editor. A new library returns `mode: "local_only"`, revision 0, empty locale
and `allowEditorJobs: false`. Only the owner may `PUT` the policy, with
`operationId`, `expectedRevision`, `mode`, `connectionId`, `language`, `region`
and explicit `allowEditorJobs`. `local_first_online` and `online_first` both
require an explicitly chosen, currently granted connection. They configure
local-first or TMDB-first precedence for the metadata projection. Both currently
authorize candidate lookup. `local_only` makes no provider calls. Language is an optional BCP-47-style tag and
region is an optional two-letter uppercase code. An editor may use an instance
connection with a valid grant or their own explicitly selected personal
connection only when the owner has enabled editor jobs; they cannot use the
owner's personal credential. Source-owner file access remains a separate check.

`POST /libraries/{id}/items/{itemId}/match-candidates` searches for a movie or
series using the library's approved connection. Use `itemRevision` and
`structureRevision` from `GET .../identification`; send `kind` (`movie` or
`series`), `page` (1–500), and optionally `title`, `year` and `connectionId`.
An omitted title uses the parsed title or displayed title; `year` narrows the
provider results only when supplied (a movie may also use its parsed filename
year). A series search never substitutes a file's season year for the series
premiere year. Rows contain typed TMDB IDs, titles, years
and match evidence. The lookup leaves the saved match and metadata untouched.
Policy, permissions or source changes during lookup invalidate its result.
The server may respond to a busy or rate-limited request with `Retry-After`.

Provider status advertises `candidatePresentationAvailable` when the server
accepts the optional `includePresentation: true` request. Older servers omit
the capability and must receive the original request shape. An optional
`requestedSeason` (0–999) is valid for series presentation; a season already
established by the item's authorized context takes precedence. Presentation
can add up to three cast names, a verified provider season number/title/year,
and a `posterEndpoint` bound to the returned candidate set and typed ID. The
first six candidates receive at most two concurrent detail/season lookups;
missing optional provider data falls back to the basic row. Cancellation,
authority changes, provider credential failure and rate limiting are not
silently converted into successful results. Posters contain no third-party URL:
the service rechecks the ticket, actor, item/structure revisions, policy and
source access, then uses the authorized TMDB artwork cache and transport.
Tickets expire after 15 minutes; search again for a fresh poster and selection.

Identification may return `yearScope` (`work`, `season`, or `unresolved`) with
the existing `year`, and `protectedFields` for currently visible locked or
explicitly cleared fields. A `season` value additionally supplies `requestedSeason`
and `seasonYear`: the year originated from a directory linked to that local
season and at least two currently authorized files with explicit consistent
season numbering. An unresolved filename-derived year is not assumed to be
the premiere or silently discarded: automatic matching holds it for review.
Automatic matching first establishes one series identity, then independently
verifies the requested season and its year against that series. Missing,
conflicting or unauthorized evidence remains reviewable; explicit ID and
locked/manual metadata protections still apply.

`POST /libraries/{id}/items/{itemId}/match-confirmation` confirms the selected
`kind` and string `externalId`. Send `operationId`, `itemRevision`,
`structureRevision`, and optionally `connectionId`. Confirming a movie can add
movie presentation to an unmatched video. Series confirmation targets an
existing series, and does not infer or change episode mappings. Confirmation
fetches and saves the provider document separately from local inputs. The
detail and cards apply the library's field order, keeping locked or cleared
values. `local_only` hides the saved online projection. The detail reports
`onlineMatch` and the provider rating when present. Cards return posters and
backdrops separately using existing authenticated `/artwork/{artworkId}` URLs.
Local-first uses local declarations when present; TMDB-first can use the local
image if the CDN request fails. Image fetches run on demand through the same
TMDB network routing, with no credentials attached to CDN requests. Detail
and `/credits` use the preferred complete credit list when available, with the
other source as a fallback. TMDB continuations are bound to the policy revision.

The existing detail `artwork` list can also declare `role=logo` with an ID of
the form `tmdb_logo_<matchRevision>`. Its normal authenticated artwork endpoint
serves a sanitized PNG with transparency retained, or returns not found when no
logo is available; clients should keep the text title as the fallback. New
provider documents optionally retain the selected logo path and whether the
image inventory was successfully checked. Selection prefers Chinese, then
English, then language-neutral PNGs; it never accepts an arbitrary URL or SVG.
For older documents with no image inventory, the image endpoint can look up the
confirmed work on demand without mutating metadata, only when the current user
already has provider-use permission. Cached bytes remain subject to the current
library, work, source, policy and match-revision checks on every access.

Manual matches use the existing confirmed work-level library visibility rule.
New manual confirmations and explicitly confirmed series mappings retain an
optional `identityConfirmedByUser` flag in the internal provider document.
A refresh carries it only for the same provider, work type and ID if the prior
match was manual or already carried the flag; the storage transaction checks
the prior identity again. Automatic matching cannot set or inherit the flag.
Historical refreshes without proof, and automatic or legacy matches, expose a
logo only when currently authorized local evidence contains the same typed
TMDB ID, with no conflicting or unread IDs. Otherwise the client retains the
text title. This conservative fallback does not alter or reassign the saved
match, and no library-wide scan or metadata rewrite is performed.

When identification includes `undoMatchRevision`, an editor or owner can
submit `POST .../match-confirmation/undo` with `operationId`, `itemRevision`,
`structureRevision` and `matchRevision` (the value of `undoMatchRevision`).
Undo restores the prior TMDB document, or removes the first match and holds
the item for manual confirmation. Undo makes no provider request. Local data,
field locks, personal viewing state and edition mappings remain intact.
The original receipt is replayable. Older pre-undo matches remain readable,
and an explicit rematch makes their previous document recoverable.

`POST /libraries/{id}/items/{itemId}/match-fill` runs explicit-ID verification
for one item. Send `operationId`, `itemRevision`, and `structureRevision`.
The response distinguishes `matched`, `already_matched`, `local_only`,
`no_match`, and `needs_review`. The latter two may include a stable reason.
Fill uses the library's selected connection and preserves an existing match.
Typed identifiers must agree across the available declarations and the
provider response. Title and year can guide manual search; they cannot confirm
identity by themselves. A matched response can be recovered with the same
operation ID and original revisions. Retriable provider failures keep their
normal error response. This endpoint does not launch a background scan.

When an online-enabled library completes a local scan with an authorized
connection, Fileway records a follow-up job for that scan's observed items.
The job fills missing matches using the same explicit-ID rules. It does not
request provider data for items with only a title and year. Already matched
items and original media files are left intact. Work is processed one target at
a time under the catalog coordinator. A committed match and its checkpoint
recover together after server restart. Retryable provider failures pause the
job, respect `Retry-After`, and stop after the retry budget is exhausted.

For the library owner, `GET /libraries/{id}/scans/{scanId}/metadata` returns
status, revision (`generation`), and target counts. A scan without a follow-up
job returns 404. `DELETE .../metadata?generation=N` cancels active work and
`POST .../metadata?generation=N` retries a failed or canceled job with the
current explicitly selected connection. Retry keeps finished targets. The
paginated `GET .../metadata/review` shows visible, still-unmatched targets
and reason codes for manual confirmation.

Mutations use `operationId` and optimistic revisions. An exact retry returns the
original sanitized receipt; a different request with the same operation or a
stale revision returns 409 `revision_conflict`. A 503
`write_outcome_unknown` after a change means authorization may have changed
after commit: preserve the operation ID and explicitly retry or refresh after
access is restored. Other 5xx/transport failures may also have unknown outcome.
Connection ciphertext and its keyed fingerprint are stored separately from the
connection metadata; the independent protected key is not in the catalog or
operation receipts. Responses and logs must never include credentials.
