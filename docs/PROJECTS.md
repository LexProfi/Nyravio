# Project access and source permissions

A project shares resources. Participants keep separate conversations. A project administrator can inspect project information without joining the project. Administration does not grant access to a participant's conversations or permission to send project knowledge to a model.

## Linking collections

Use **Collections → Link personal collection** to make a personal collection a candidate in your own project chats. Linking alone leaves it private. **Allow project use** authorizes current and future project members to search the collection and send matching excerpts to models. This includes documents added later. Use a dedicated collection if only some documents should be shared. Members can open authorized excerpts. They do not receive file management rights or permission to publish the source.

**Revoke access** removes that permission. Leaving the project also withdraws grants made by that member. Removing a link preserves the original collection. Cross-project links require current access to both workspaces. A citation may become unavailable after a source changes. Revocation cannot retract material already received, copied or quoted.

The collection owner grants or withdraws access with POST or DELETE on
`/api/projects/{projectId}/corpus-bindings/{corpusId}/project-use`. The binding list includes authorized summaries. Publication and Markdown export of answers with recorded document dependencies require current source checks and ownership of the collection and uploaded file. Large or unavailable dependency sets can prevent export.

## Archive and deletion

Keep the project URL before archiving. Archived projects leave the active list. Existing participants retain read access to their own chat history. The owner can reopen the project URL and select **Settings → Restore project**. Membership and tool settings are retained. Public links need a new publication.

**Request deletion** archives the project and records the owner's request. Give the project URL to the tenant administrator for review. Restoration cancels the request. Only an authorized administrator can confirm permanent deletion in Settings.

The lifecycle API uses POST on `/api/projects/{id}/archive`, `/restore` or `/deletion-request` under the same project path. DELETE on `/api/projects/{id}` requires a pending request and administrator authorization. Removal withdraws project sources and derived indexes and forgets project facts. Private history stays inaccessible under its original scope. Independent personal collections remain with their owners. This operation does not promise physical erasure from backups or immediate removal of retained file bytes.

## Upgrade

Back up the database and file store together. Deploy the client and server together. Migration 104 leaves existing links without wider consent and projects without pending deletion requests. Review personal links before granting access. Avoid mixed application versions. For rollback, isolate traffic and restore a consistent pre-upgrade backup. Reconcile subsequent removals, permissions and public links before allowing access. Do not re-enable public traffic on a stale authorization state.
