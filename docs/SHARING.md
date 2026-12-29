# Public conversation snapshots

## Owners

Open the conversation menu and choose **Share**. Anyone holding the link can read the snapshot without signing in. Review the title, active branch, partial answers, code, reactions and text for confidential information before publishing. The service does not redact sensitive facts written into answers. Private files, tool records and protected citation targets stay private. Optionally include the latest Canvas source associated with visible answers as plain text. This can expose information in source code as well as visible text.

Leave the lifetime blank for the current tenant default or enter whole hours. Choose **Create share link**, then **Copy**. Reopen Share to copy again or manage the publication.

- Later messages, edits, regenerated replies, branch changes and Canvas versions remain private. **Update snapshot** replaces the published contents with the current branch and selected Canvas option for everyone with the existing link. It preserves the deadline.
- **Extend link** adds time to the deadline. **Replace link** immediately invalidates the old address and starts a fresh lifetime. Both preserve the same snapshot.
- **Revoke link** stops future access. Expired and revoked links require a new publication. Previously delivered copies cannot be recalled.

Only one snapshot is retained per conversation. The limits are 500 active user and assistant messages, 32 Canvas items, 5,500 combined rows including reactions and 2 MiB of serialized public data. Oversized snapshots are rejected as a whole. A failed update preserves the existing snapshot.

## Operators

Use **Public sharing** in administration to set the tenant default (initially 168 hours) and enable or disable access. The permitted range is 1 through 8,760 hours, also the maximum remaining lifetime after extension. A new default affects subsequent operations. Disabling sharing ends existing publications. Re-enabling requires owners to publish again. The server enforces expiry at the deadline and records expiration on observation. Owner disablement, removal of project access and deletion also end access.

Set `nyravio.chat.share-enabled=false` consistently across instances for a deployment-wide shutdown. Protect the signing secret used by the application's configuration encryption service. Protect snapshots and database backups like conversation data. Restrict logs and never log request headers, response bodies, full client locations or clipboard contents. Serve over HTTPS, disable caching of shared responses at proxies and keep the application behind trusted forwarding infrastructure. Apply the [upgrade and rollback procedure](INSTALL.md#upgrading-public-sharing) when upgrading.

## Client migration

Upgrade clients with the server. Previous path-based URLs no longer work. The browser reads a fragment on the fixed shared page and submits the credential in the confidential `X-Share-Key` header to `GET /api/shared/view`. Use the supplied tenant hint in multi-tenant mode. The combined view returns thread information and a page of messages. Restart pagination if the capture timestamp changes.

Authenticated owners use GET, POST and DELETE on `/api/threads/{id}/share`. POST accepts action CREATE (default), UPDATE, RENEW or REISSUE, the current policy revision and the existing publication ID for changes. Use optional `expiresInHours` for lifetime operations and `includeCanvas` for capture. DELETE is idempotent. Refresh state on conflicts before deciding whether to retry. Never place bearer credentials in query parameters. Administrators use GET and revision-checked PUT on `/api/admin/sharing`.
