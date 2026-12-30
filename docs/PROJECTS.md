# Project access and source permissions

A project shares resources. Participants keep separate conversations. A project administrator can inspect project information without joining the project. Administration does not grant access to a participant's conversations or permission to send project knowledge to a model.

## Linking collections

Use **Collections → Link personal collection** to make a personal collection a candidate in your own project chats. Linking alone leaves it private. **Allow project use** authorizes current and future project members to search the collection and send matching excerpts to models. This includes documents added later. Use a dedicated collection if only some documents should be shared. Members can open authorized excerpts. They do not receive file management rights or permission to publish the source.

Open the personal collection and expand **Project access** to review permissions. **Revoke access** also works while the collection is disabled or the project is archived. Restoring the project or enabling the collection does not reinstate withdrawn permission. Leaving the project also withdraws grants made by that member. Removing a link preserves the original collection. Cross-project links require current access to both workspaces. A citation may become unavailable after a source changes. Revocation cannot retract material already received, copied or quoted.

The collection owner grants or withdraws access with POST or DELETE on
`/api/projects/{projectId}/corpus-bindings/{corpusId}/project-use`. The binding list includes authorized summaries. Publication and Markdown export of answers with recorded document dependencies require current source checks and ownership of the collection and uploaded file. Large or unavailable dependency sets can prevent export.

Before each model request, including tool continuations, the server checks known document dependencies of previous answers and selected Canvas versions. A withdrawn source can make the answer unavailable as context or interrupt a tool exchange. Saved versions remain intact. Earlier content without recorded source information cannot reliably be attributed.

## Personal memory

**Memory → Unavailable project memories** shows one total for your memories from projects you can no longer access. Those memories stay out of recall while access is unavailable. Choose **Forget all**, review the count and confirm to forget that group permanently. Cancelling leaves your memories unchanged. If permissions or records change, review the group again. Forgetting does not restore membership.

Upgrade the client and server together. `GET /api/memory/facts/unavailable` returns a count and an opaque confirmation when the count is positive. It no longer returns a page of records. Within ten minutes, send that confirmation as `{"confirmation":"…"}` to `POST /api/memory/facts/unavailable/forget` after user confirmation. Retry a lost response with the same value. A successful retry returns the original forgotten count. HTTP 409 requires a fresh review and confirmation.

## Archive and deletion

Open the workspace switcher and select **Browse projects → Archived**. Existing participants retain read access to their own chat history. The owner can open the project from this list and select **Settings → Restore project**. Membership and tool settings are retained. Public links need a new publication.

**Request deletion** archives the project and records the owner's request. Administrators can open **Settings → Admin → Project deletion requests** and review a project in its settings. The owner can choose **Restore and cancel deletion** until permanent deletion is confirmed. Only an authorized administrator can confirm permanent deletion in Settings.

The lifecycle API uses POST on `/api/projects/{id}/archive`, `/restore` or `/deletion-request` under the same project path. DELETE on `/api/projects/{id}` requires a pending request and administrator authorization. Removal withdraws project sources and derived indexes and forgets project facts. Private history stays inaccessible under its original scope. Independent personal collections remain with their owners. This operation does not promise physical erasure from backups or immediate removal of retained file bytes.

## Upgrade

Back up the database and file store together. Deploy the client and server together. Migration 104 leaves existing links without wider consent and projects without pending deletion requests. Review personal links before granting access. Avoid mixed application versions. For rollback, isolate traffic and restore a consistent pre-upgrade backup. Reconcile subsequent removals, permissions and public links before allowing access. Do not re-enable public traffic on a stale authorization state.
