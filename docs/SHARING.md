# Public conversation snapshots

## Owners

Open the conversation menu and choose **Share**. Anyone holding the link can read the snapshot without signing in. Review the title, active branch, partial answers, code, reactions and text for confidential information before publishing. The service does not redact sensitive facts written into answers. Private files, tool records and protected citation targets stay private. Optionally include the latest Canvas source associated with visible answers as plain text. This can expose information in source code as well as visible text.

Leave the lifetime blank for the current tenant default or enter whole hours. Choose **Review publication**. Check the proposed public content, Canvas versions and lifetime. **Cancel** creates no link. **Confirm publication** creates the link only if the selection and permissions still match. Then choose **Copy**. Reopen Share to copy again or manage the publication.

- Later messages, edits, regenerated replies, branch changes and Canvas versions remain private. **Update snapshot** opens a private review. Check the title, added, changed and removed messages, reactions and Canvas versions. Expand unchanged entries to see the complete proposal. **Cancel** leaves the current snapshot intact. **Confirm update** immediately replaces it for everyone with the existing link, keeping the address and deadline. A concurrent change can invalidate the review. Check the latest proposal before confirming again.
- **Extend link** adds time to the deadline. **Replace link** immediately invalidates the old address without changing the deadline. Both preserve the same snapshot.
- **Revoke link** stops future access. Expired and revoked links require a new publication. Previously delivered copies cannot be recalled.

Only one snapshot is retained per conversation. The limits are 500 active user and assistant messages, 32 Canvas items, 5,500 combined rows including reactions and 2 MiB of serialized public data. Oversized snapshots are rejected as a whole. A failed update preserves the existing snapshot.

## Operators

Use **Public sharing** in administration to set the tenant default (initially 168 hours) and enable or disable access. The permitted range is 1 through 8,760 hours, also the maximum remaining lifetime after extension. A new default affects subsequent operations. Disabling sharing ends existing publications. Re-enabling requires owners to publish again. The server enforces expiry at the deadline and records expiration on observation. Owner disablement, removal of project access and deletion also end access.

Set `nyravio.chat.share-enabled=false` consistently across instances for a deployment-wide shutdown. Protect the signing secret used by the application's configuration encryption service. Protect snapshots and database backups like conversation data. Restrict logs and never log request headers, response bodies, full client locations or clipboard contents. Serve over HTTPS, disable caching of shared responses at proxies and keep the application behind trusted forwarding infrastructure. Apply the [upgrade and rollback procedure](INSTALL.md#upgrading-public-sharing) when upgrading.

## Client migration

Upgrade clients with the server. Previous path-based URLs no longer work. The browser reads a fragment on the fixed shared page and submits the credential in the confidential `X-Share-Key` header to `GET /api/shared/view`. Use the supplied tenant hint in multi-tenant mode. The combined view returns thread information and a page of messages. For pages after the first, pass the first page’s `thread.snapshotRevision` in the `X-Snapshot-Revision` header. A missing or stale revision prevents continuation. This identifier grants no access. It changes on every confirmed content update, including updates made at the same timestamp. Extension and link replacement preserve it. Restart from the first page. Missing historical material or withdrawn access can make the entire publication unavailable. The server never substitutes a later Canvas version.

Authenticated owners use GET, POST and DELETE on `/api/threads/{id}/share`. POST accepts action CREATE (default), UPDATE, RENEW or REISSUE, the current policy revision and the existing publication ID for changes. Only CREATE and RENEW accept `expiresInHours`. Only CREATE and UPDATE accept `includeCanvas`. For both CREATE and UPDATE first POST to `/api/threads/{id}/share/review` with the policy revision and chosen Canvas option. For initial publication omit the publication ID and include the optional lifetime. For an update include the publication ID and omit the lifetime. Repeat the same parameters on confirmation. Older clients that create directly must upgrade. Show the returned comparison privately, then submit its confirmation in the `X-Snapshot-Review` header only after the owner approves. A conflict requires fresh review. Never log or persist a preview or its confirmation on the client. DELETE is idempotent. Refresh state on conflicts before deciding whether to retry. Never place bearer credentials in query parameters. Administrators use GET and revision-checked PUT on `/api/admin/sharing`.


## Operations and audit recovery

Publish only after generation and agent tasks have finished. Older preliminary snapshots without verifiable source identities cannot be served. Revoke and explicitly republish them. The server checks the continued availability of the original messages, exact Canvas records and referenced document versions. Review does not write a second snapshot to storage.

If a withdrawal cannot be recorded in the audit table, its event is saved transactionally in `sharing_audit_pending`. Recovery runs once a minute in bounded batches for active tenants. Monitor backlog age and database health. Restoring application availability requires a writable database and durable storage for these events. Keep ingress closed during a database outage or an unverified restore.
