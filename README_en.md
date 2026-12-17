# Together Link

**English** | [简体中文](README.md)

Together Link (mod ID: `bbs_together`) is a multiplayer collaboration extension for [BBS FS](https://modrinth.com/mod/bbs-mod). The primary release supports Minecraft 1.20.1–1.20.4 on Fabric, with an experimental Minecraft 1.21.11 compatibility build. While retaining BBS's original editing experience, it adds real-time multiplayer collaboration, film version history, server-side permissions and asset locks, asset synchronization, and server auditing.

> Minecraft 1.20.1–1.20.4 share one universal build; Minecraft 1.21.11 uses a separate build. Do not mix them.

## Version and requirements

| Build | Minecraft | Java | Fabric Loader | BBS FS | Status |
|---|---|---|---|---|---|
| Universal | 1.20.1 – 1.20.4 | 17+ | >= 0.15.6 | >= 2.7-1.20.1 | Primary |
| 1.21.11 compatibility | 1.21.11 | 21+ | >= 0.19.3 | 2.7-1.21.11 | Experimental |

The current version is **2.1.3**. Fabric API is required. The mod is licensed under MIT. Multiplayer collaboration uses protocol **10**. Update both the server and the clients.

## Enabling Together and managing transfers

**Together consent** appears once when you join a compatible server or open your world to LAN. Together uploads and downloads are off in private single-player worlds. Your saved preferences apply again in multiplayer.

Select the first and third options, **Share BBS collaboration data** and **Allow uploads**, then choose **Enable Together**. You can leave **Acknowledge download review** unchecked. Each film or batch of assets still requires separate download approval.

You can change all three options under **Settings → BBS Together → Consent**. Your device saves each choice. You decide whether to enable Together each time you connect. Turning off either required option ends collaboration for the current connection.

### Change notifications and pending transfers

Open **Utility panel → BBS Together Sync** to access these controls.

- **Together consent** lets you reopen the prompt after declining or closing it. You can also revoke consent here after enabling Together.
- **Pending transfer reviews** lists requests you have received. If you close a review, you can reopen it here to approve or decline the transfer.
- **Receive change notifications** is off by default. Turn it on to see pop-ups for film, branch and asset changes, commit comparisons and snapshots. To mute these notifications, select the crossed-out speech bubble below the close button. The switch stays in sync with **Settings → BBS Together → Asset Sync**.

When you mute notifications, existing requests stay in **Pending transfer reviews**. Turning notifications back on only prompts you about new changes. Opening a film, switching branches or manually checking for downloads still prompts you for approval.

### Reviewing transfers

- **Editing and saving** sync your edits, selections, and film changes with the server once you enable Together.
- **Asset uploads** send changed local assets automatically according to your sync settings and server permissions when uploads are enabled.
- **Asset downloads** require approval by batch. Review the sources, sizes, and local files to create, replace, delete, or add as placeholders.
- **Film downloads** require separate approval for each film, branch copy, cooperative recording film, commit snapshot, or comparison. Review the name, source, size, and SHA-256 checksum. When you paste a film, the server saves the copy first. You then decide whether to download and open it.

Each approval covers only the listed sources and content for the current connection. Revoking consent or disconnecting cancels pending transfers and clears temporary files. Single-player and LAN hosts read local data directly. To update the mod, select and confirm the version in Modrinth or your launcher.

## Feature overview

### Real-time collaboration

| Feature | Description |
|---|---|
| Player colors | Each player gets a distinct color that highlights their selection and cursor |
| Shared cursors | Other players' cursor positions are shown in real time |
| Clip editor avatars | Opening a clip's keyframe editor shows the editor's player face at the tail of the clip bar; multiple editors appear side by side, pinned to the right edge when the tail is out of view |
| Selection sync | Form, keyframe, and replay clip selections are broadcast to online players |
| Form lock | When the same replay form is in use, it is displayed as locked to prevent concurrent edits |
| Replay swap | Players can swap replay order with each other |

### Cooperative recording

| Feature | Description |
|---|---|
| Invite and claim | Right-click Record Replay to invite players. The first claim prompts each remote player to download the room's film. Once all players have verified the film and claimed a replay, the host can start recording |
| Room list | The replay list scrolls, and every row shows a model preview (following BBS' list model preview setting), its length and its keyframe count; participants and progress sit on the right |
| Read-only progress board | After recording starts the room turns read-only: replays handed in, elapsed time and the members still recording, so those who handed in can wait on the board |
| Hidden re-recorded actors | While recording, the old bodies of the claimed replays are hidden, so the previous cast does not stand next to the real players |
| Automatic merge | After everyone submits a take, the server merges the replays and offers the resulting film to all participants for download |

### Films, commits, and branches

| Feature | Description |
|---|---|
| Film sync | Film selection, screen state, and keyframe/track edits are pushed in real time; adding, removing, and undoing camera timeline clips is also synced to the current branch |
| Edit order | Pending edits are sent before a manual save. The server applies edits, undos, and saves in the order it receives them, using the branch and permissions at save time |
| List sync | Every client refreshes after a film is added, renamed, or deleted |
| Film copy and paste | Paste a copy from the multiplayer film list to keep its camera keyframes, actors, actor track animations, and description |
| Film list | The left column shows each film's commit count, current branch, and latest commit time, with search, All/Shown/Current filters, and sorting by name, latest commit, or commit count |
| Commits | Each film keeps a commit graph, snapshots, and diffs, up to 300 entries by default |
| Save as commit | Saving appends the current edits as a commit on the player's current branch; periodic saves only refresh the working copy |
| Save merge | Saves merge the submitted film with edits already synced by other players on the branch, keeping both sides' camera clip, replay, keyframe, and actor track changes; collaborators keep their unsent local edits after the broadcast |
| Branch isolation | Each player can work on a separate branch without overwriting others |
| Reset / squash | Reset that either keeps or deletes later commits, plus squashing consecutive commits |
| Commit details | The bottom pane shows the full message, author and time, clip/keyframe stats, and a change summary; drag its top edge to resize |
| Commit graph | One column per film, ordered by time, with aligned Commit, Message, Changes, Author, and Time captions; rows are grouped by date, secondary columns collapse in narrow layouts, and connections outside the viewport are clipped |
| Node actions | Right-click a commit to copy its short or full hash or message, rename, reset, squash, check out its branch, locate HEAD, hide the film, or set its color; use ↑/↓ to move, Enter to open, and Ctrl+C to copy the short hash (Shift for the full hash) |
| Commit colors | Stored and broadcast by the server, so every player sees the same colors |

### Permissions and asset locks

| Feature | Description |
|---|---|
| Three permission levels | 0 read-only / 1 edit / 2 manage, broken down by feature domain |
| Feature domains | Morphing, films, recording, model blocks, particles, model editor, textures, audio, upload |
| Asset locks | Models, films, and model blocks can be restricted with a whitelist/blacklist |
| Lock display | Players without permission see a closed lock; the creator/admin sees a management badge |
| Lock enforcement | The server re-checks uploads, saves, right-clicks, and breaking; locked blocks cannot be broken or opened by unauthorized players |
| Lock entry | Model and film locks are icons in the top bar of their context menu; the model lock sits next to the add-category plus, while the clip lock follows the ≡ (presets) icon of the camera timeline |
| Film write guard | Film saves, renames, deletions, undos, and folder operations all go through `FilmWriteGuard` |
| Clip locks | Individual camera timeline clips can be locked to a whitelist or blacklist; the lock lives in the clip's own data and travels with the film |
| Clip lock display | A locked clip draws a lock mark on its bar; the panel of a player without permission turns grey and the Edit button becomes a lock button |
| Clip lock enforcement | The server re-checks whole-film snapshots, whole camera clip lists, and undos; a list replacement cannot add, replace, or delete a lock, and locks stay with their clips across reordering. Level 2 can bypass clip locks, but cannot change a lock or drop keyframe locks through a list replacement. Unauthorized changes are restored from the branch copy |
| Clip lock permissions | Adding or removing a lock requires BBS level 1 or above; level 2 can bypass clip locks and keep editing |
| Lock clips when editing | A switch in the keyframes tab of the project settings (off by default). With it on, opening a clip's keyframe editor locks that clip to you, and closing the editor releases it, removing only this automatic lock while manual locks stay. While locked, you and the players editing the same clip at the same time keep editing, including those who join later; everyone else can neither open its keyframe editor nor change it on the timeline |
| Keyframe locks | The lock icon in the keyframe editor's context menu freezes a selected keyframe range at once, across several tracks, in replay tracks and camera clips alike; players of level 1 and above see an open lock used to add or remove locks, while everyone else sees a closed, inactive one |
| Keyframe lock range | The selection must contain every keyframe between its first and last; if the range contains a loop keyframe, the whole loop block is locked with it and can no longer be selected, dragged, resized, or deleted |
| Keyframe lock display | A locked range is drawn as one block on the timeline with a dashed border and a lock mark, stroked only on its outer edge; locked keyframes never enter the selection and cannot be dragged or deleted. Level 1 and above see the open marker used to add or remove locks, everyone else sees a closed, click-proof lock |
| Keyframe lock sync | Locks live in the namespaced key of the replay or camera clip they belong to, are broadcast as soon as one is added or removed, and are written to the server copy; the server merges them per range, so an older snapshot cannot wipe a lock someone just added |
| Keyframe lock enforcement | Locked content is read-only for everyone; creating a lock needs level 1 and releasing one record needs its creator or level 2, so two editors' locks stay independent. The server re-checks incremental syncs, whole-film saves, and undos per range, and refuses an undo that touches locked content |
| Keyframe lock ownership | Each lock record stores its creator with the film. The creator releases it with "Release my keyframe lock" and level 2 may release any record; a record made by someone else gets its own menu row that explains the refusal and does nothing. Releasing the last record follows the same rule as releasing any other record, and the removal is broadcast to the server and the other players right away. Records saved before this release carry no creator and count as somebody else's |

### Asset synchronization

| Feature | Description |
|---|---|
| Manifest sync | The server publishes asset paths, SHA-1, SHA-256, size, and mtime |
| Asset downloads and uploads | Clients present manifest changes for approval before downloading. Enabled uploads follow the client settings and server permissions |
| Conflict arbitration | Uploads carry the server mtime as a CAS token to avoid overwriting someone else's changes |
| Verification and writes | The client checks the approved size and SHA-256 before replacing local files. The server verifies the uploads it receives |
| Chunk isolation | Multi-chunk temp files are isolated per player, with their cumulative size verified |
| Hot reload isolation | Download and upload staging files do not trigger model hot reloads. After a full directory scan in a file-watch tick, remaining file events in that tick do not scan the directory again, reducing stalls on slow disks |
| Upload receipt | The server answers "ok" only after verifying and writing the file; a refusal carries a reason code, and the client retries transient codes or gives up on permanent ones |
| Inventory receipt | Asset reports and film inventories carry an id and the server acknowledges them once applied; the client advances its snapshot only after the receipt, so a dropped report is sent again |
| Send-rejection receipt | When the send queue is full or a transfer did not finish, the server answers with a reason instead of counting the file as delivered; the client retries a bounded number of times |
| Size ceiling | Server and client share `asset_sync_max_mb` |
| CDN (optional) | Approved files eligible for CDN delivery use the listed CDN first. The game server listed in the same review can supply the same content if CDN delivery fails |
| Form categories | BBS user categories live in `assets/form_categories/` and are shared through the asset sync; an existing `settings/forms` folder is migrated on first launch |
| Anti-resurrection | Model deletion tombstones are persisted, so offline clients cannot re-upload deleted models |
| Restore | `/bbstogether restore <model>` clears the tombstone and allows re-uploading |

### Server audit

| Feature | Description |
|---|---|
| Behavior panel | Records edits, downloads, uploads, delete requests, and similar actions |
| Deduplication | Consecutive identical actions are merged; no record is written when nothing actually changed |
| Source tagging | Client-reported entries are marked "reported by client (not verified by server)" |
| Permission protection | Non-OP players are shown anonymously; deleting logs requires OP or BBS level 2 |
| Persistence | `<world>/bbs/behaviors/`, UTF-8 + atomic writes |
| Rate limiting | Behavior reports and manifest queries are rate-limited per player |

## Permission levels

| Level | Name | Capabilities |
|---|---|---|
| 0 | Read-only | Browse and download; cannot edit, upload, or manage |
| 1 | Editor | Can edit all domains by default; admins can restrict domains individually |
| 2 | Admin | Edit everything; manage player levels, feature domains, and asset locks |

- The integrated server in single-player/LAN worlds automatically grants the host level 2.
- Dedicated servers no longer automatically make the first player to join an admin; on the first start, run `/bbsop <player> 2` from the console. A server OP can also grant BBS admin (level 2) to other players from the player list.
- Level 1 and above can create, change, and remove asset and clip locks; creating a keyframe lock needs level 1, and releasing one needs its creator or level 2. Only level 2 can always bypass a lock and keep editing. A lock's creator is subject to the lock as well after being demoted.

### What each level can do

| Capability | Level 0 · read-only | Level 1 · editor | Level 2 · manager |
|---|---|---|---|
| Role | View only, cannot change anything | Can edit content | Can edit content and manage people |
| Default level for new players | ✅ | — | — |
| View films, replays, morphs | ✅ | ✅ | ✅ |
| Play / scrub the timeline | ✅ | ✅ | ✅ |
| Morph yourself into a form | ✅ | ✅ | ✅ |
| Download assets from the server | ✅ | ✅ | ✅ |
| Edit the morph list (create, rename, delete, group, change icon) | ❌ | ✅ | ✅ |
| Edit films (save, rename, delete, create folders, replay properties, clip timeline) | ❌ | ✅ | ✅ |
| Paste a film copy | ❌ | ✅ Requires film editing permission | ✅ |
| Record takes (also needs the film domain) | ❌ | ✅ | ✅ |
| Edit model blocks | ❌ | ✅ | ✅ |
| Use the model editor, upload models | ❌ | ✅ | ✅ |
| Manage textures, upload textures | ❌ | ✅ | ✅ |
| Manage audio, upload audio | ❌ | ✅ | ✅ |
| Edit particle schemes, upload particles | ❌ | ✅ | ✅ |
| Upload any asset (prerequisite for the items above) | ❌ | ✅ | ✅ |
| Can an admin allow only a few of them (restricted editing) | ❌ | ✅ | ❌ no restrictions |
| Lock and unlock assets | ❌ | ✅ | ✅ |
| Use an asset someone else locked | ❌ | ❌ locked out | ✅ locks never apply to you |
| Change other players' levels or domain scope | ❌ | ❌ | ✅ |
| `/bbsop` command (query/set player levels) | ❌ | ❌ | ✅ |
| `/bbstogether restore` | ❌ | ❌ | ✅ |
| `/bbstogether record`, `diag` | ❌ | ❌ | ❌ server operators only |
| Own actions written to the behavior log | ❌ | ✅ | ✅ |
| View the behavior log | ❌ | ❌ anonymous entries only | ✅ real names and the online list |
| Submit a model deletion request | ✅ | ✅ | ✅ |
| Approve model deletion requests | ❌ | ❌ | ✅ |
| Invite others to co-record | ❌ | ✅ invitees also need the film and recording domains | ✅ |
| When the server turns the "editable" master switch off | ❌ | ✅ | ✅ |
| After a permission change | ✅ takes effect immediately, no rejoin needed | ✅ | ✅ |
| In single-player | ✅ this table does not apply | ✅ | ✅ |

✅ allowed · ❌ not allowed · — not applicable

Two more things: level 0 can still submit model deletion requests, but the model is only deleted after level 2 or a server operator approves it; uploading a single model, texture, audio file, or particle still fails when the upload domain is denied, even if the matching edit domain is allowed.

## Server commands

| Command | Description | Permission |
|---|---|---|
| `/bbstogether record <player>` | Toggle the target player's recording state | OP |
| `/bbstogether restore <model>` | Clear the model deletion tombstone, allowing re-upload | OP or BBS 2 |
| `/bbstogether diag` | Print asset sync/queue diagnostics | OP |
| `/bbsop <player> [0-2]` | Query or set a BBS permission level | OP/console/BBS 2 |
| `/bbsop <player> grant <domain> <allow\|deny>` | Allow/deny a domain for level 1 | OP/console/BBS 2 |
| `/bbsop <player> grant reset` | Restore level 1 to unrestricted | OP/console/BBS 2 |

Feature domains: `morph`, `film`, `record`, `model_blocks`, `particles`, `model_editor`, `textures`, `audio`, `upload`.

## Installation and deployment

| Step | Action |
|---|---|
| 1 | Install Minecraft 1.20.1 or 1.20.4, Fabric Loader, Fabric API, and the matching BBS FS version |
| 2 | Put `together-link-2.1.3-1.20.1-1.20.4.jar` into the `mods/` folder on both client and server |
| 3 | Start the server, then run `/bbsop <player> 2` from the console or as OP to set up an admin |
| 4 | Connect all clients to the same server; client and server must run the same version |
| 5 | Review the consent window that appears after joining, select both required options, and choose **Enable Together** |

> For Minecraft 1.21.11, follow the same steps with `together-link-2.1.3-1.21.11.jar` and BBS `2.7-1.21.11`.

## Configuration

Config file: `config/bbs/settings/bbs_together.json`.

| Setting | Default | Description |
|---|---|---|
| `consent.accept_edits` | off | Share BBS collaboration data. Required to enable Together |
| `consent.accept_downloads` | off | Acknowledge the review process for downloads and local file changes. Optional |
| `consent.accept_uploads` | off | Allow uploads when using the relevant features. Required to enable Together |
| `cdn.url` / `cdn.token` | empty | Optional read-only CDN address and token. If a download fails, the listed game server can provide the same file |
| `cdn.download` | on in multiplayer, off in single-player | Show missing or updated assets for approval before downloading |
| `cdn.upload` | on in multiplayer, off in single-player | Automatically upload local changes as permitted by the server |
| `cdn.receive` | off | Show pop-ups for film, branch and asset changes, commit comparisons and snapshots |
| `cdn.progress_bar` | on | Show the sync status widget in the bottom-left corner |
| `cdn.progress_bar_always` | off | Show a small status dot while idle |
| `server.auto_sync` | off | Watch for asset changes automatically |
| `server.asset_sync_max_mb` | 256 | Per-file size ceiling; 0 = unlimited |
| `server.asset_upload_kbps` | 0 | Client upload rate limit; 0 = unlimited |
| `server.asset_egress_kbps` | 0 | Server total egress limit; 0 = unlimited |
| `server.asset_ingress_kbps` | 0 | Server total ingress limit; 0 = unlimited |
| `behaviors.behavior_log_limit` | 1000 | Maximum number of behavior log entries |
| `edit_lock_clips` (keyframes tab) | off | Lock a clip while its keyframe editor is open and release it when the editor closes. Only you and the players editing the same clip at that time keep editing; only the automatic lock is released, manual locks stay |
| `coop.coop_invite_seconds` | 60 | Co-op recording invite lifetime (seconds) |

## Compatibility

| Scenario | Behavior |
|---|---|
| BBS-only/vanilla server | Together permissions and sync stay disabled; BBS editing keeps working |
| Together 2.1.2 and earlier | Collaboration with 2.1.3 requires an update on both ends |
| BBS-Cubed | The context menu is filtered while categories are built, keeping addon additions |
| Film branches | Saves on non-default branches go to branch storage instead of overwriting the main film |
| CDN | Read-only download fallback; no CDN upload or CDN manifest |
| Conflict token | A CAS based on server mtime, not a strictly monotonic revision |
| Behavior log | Source tags, type/length validation, and rate limiting; no server signature/audit chain |

## Building

| Command | Description |
|---|---|
| `.\gradlew.bat build` | Build the universal artifact (1.20.1 / 1.20.4) |
| `build/libs/together-link-2.1.3-1.20.1-1.20.4.jar` | Primary release artifact |
| `.\gradlew.bat -I scripts/audit/film_sync.gradle verifyFilmSync` | Test packet size limits, replay chunks, position keyframes, and malformed sync data without starting a world |
| `.\gradlew.bat build1204` | Compile-only verification for 1.20.4; the artifact has a `-verify` suffix and is not released |
| `.\gradlew.bat runClient1204` | Start the 1.20.4 dev client (`run-1.20.4-client/`) |
| `.\gradlew.bat runServer1204` | Start the 1.20.4 dev server (`run-1.20.4-server/`) |
| `.\gradlew.bat build12111` | Build the experimental 1.21.11 compatibility artifact (separate release) |
| `.\gradlew.bat runClient12111` | Start the 1.21.11 dev client (`run-1.21.11-client/`) |
| `.\gradlew.bat runClient12111B` | Start a second 1.21.11 dev client (`run-1.21.11-client-b/`) |
| `.\gradlew.bat runServer12111` | Start the 1.21.11 dev server (`run-1.21.11-server/`) |
| `dist/` | Release copies |

> Run `build`, `build1204`, and `build12111` as three separate commands: Gradle rejects two invocations of the same included build path in one command.

Build tooling pins Loom to `1.15.5` to avoid build differences caused by snapshot versions.

`runClient12111` and `runClient12111B` can join a server on launch with `-PjoinServer=127.0.0.1:25565`:

```powershell
.\gradlew.bat runServer12111 --console=plain
.\gradlew.bat runClient12111  '-PjoinServer=127.0.0.1:25565'
.\gradlew.bat runClient12111B '-PjoinServer=127.0.0.1:25565'
```

> **1.21.11 compatibility build (experimental):** This is a separate artifact from the 1.20.x primary release. It reuses the common 1.20 sources and adapts networking, rendering, and Mixin APIs through the thin `src/main/java-1.21.11` and `src/client/java-1.21.11` overlays. Compilation, dedicated-server join, two-client join, a 9 MB asset transfer, and ingress/egress limiting have been verified; 30-minute sessions, sustained synchronization, and lock contention have not been stress-tested, and world saves are not guaranteed to interoperate with 1.20.x. Before building, publish BBS `2.7-1.21.11` from `lib/bbs-fs-1.21.11` to mavenLocal. Validation matrix and test record: [2.3 cleanup plan](docs/计划表-TogetherLink-2.3-全项目整理.md).

## Project structure

| Directory | Contents |
|---|---|
| `src/main/java/.../locks` | Asset locks, clip locks, keyframe locks, deletion tombstones, persistence |
| `src/main/java/.../network` | Server networking, asset sync, film write policy, crusher |
| `src/main/java/.../commits` | Commit graph, branch working copies, diffs, atomic writes |
| `src/main/java/.../bbsop` | Permission levels and feature domains; `BbsOpPermission` holds the level checks |
| `src/main/java/.../behaviors` | Behavior log |
| `src/main/java/.../utils` | Atomic JSON IO (`AtomicJson`) and file hashing (`FileHashes`) |
| `src/main/java/.../duck` | Interfaces shared across mixins (e.g. `ValueGroupForeign`) |
| `src/main/java/.../ServerLifecycle.java` | Server lifecycle hooks; `BBSTogetherMod` registers every store through it |
| `src/client/java/.../sync` | Bottom-left sync status widget, shared form categories |
| `src/client/java/.../mixin` | Client UI and sync hooks |
| `src/main/java/.../compat` | Server-side version adapters (commands, NBT, player API, network entry points) |
| `src/client/java/.../compat` | Client-side version adapters (rendering and UI entry points) |
| `src/*/java-1.20`, `src/*/java-1.21.11` | Version overlays: the same class set replaced per target version |
| `src/main/resources-1.21.11`, `src/client/resources-1.21.11` | 1.21.11-specific mixin configs |
| `src/main/resources/bbs-together.mixins.json` | Common mixin config |
| `src/client/resources/bbs-together.client.mixins.json` | Client mixin config |

Terms are defined in [docs/术语表.md](docs/术语表.md) (Chinese); module layout, protocol channels, and the mixin inventory are in [docs/架构-TogetherLink.md](docs/架构-TogetherLink.md).

## Release checklist

Before a release, confirm each item:

- [ ] `.\gradlew.bat build`, `.\gradlew.bat build1204`, and `.\gradlew.bat build12111` each print `BUILD SUCCESSFUL`, run as three separate commands
- [ ] Run `checkLangCopy` after touching language keys; `lang/` and `assets/strings/` must share the same key set
- [ ] `README.md` and `README_en.md` agree section by section on version, jar names, permission tables, and the changelog, and are committed together
- [ ] `docs/术语表.md` and `docs/架构-TogetherLink.md` reflect this release's structure
- [ ] The release jars are copied into `dist/`; when the BBS version changes, run the audit scripts under `scripts/audit/` first

## Changelog

### v2.1.3

#### Consent and change notifications

- Together now asks for consent once when you join a compatible server or open your world to LAN. Uploads and downloads are off in private single-player worlds.
- Added **Consent** above **Asset Sync** in settings. Together saves each of the three choices. Only the first and third options are required to enable Together.
- Moved **Together consent** and **Pending transfer reviews** under **BBS Together Sync** in the Utility panel and removed the extra message below the CDN buttons.
- Fixed pop-ups for film, branch and asset changes, commit comparisons and snapshots appearing while **Receive change notifications** was off. You can now mute notifications directly from a pop-up. The switch updates in both settings and the Utility panel.

#### Film editing and cooperative recording

- Fixed a disconnect that could occur when adding a new disguise, duplicating a replay, or reordering a large replay list in multiplayer. Other editors keep their selection when the list changes.
- Fixed missing position keyframes on the server after right-clicking the preview to move a model to the cursor. Moves and undo operations use the replay ID on the current branch.
- Cooperative recording waits for every member to load and verify the room's film. If you decline a download or the request expires, claim the replay again to retry.
- Adding or removing a camera timeline clip now syncs the change to the current branch, and undo follows the same path; undoing the only clip leaves a valid empty timeline. Manual saves and undos first send pending edits, and the server applies edits, undos, and saves in the order received.
- Whole-list replacements and undos now respect clip and keyframe locks: locked content cannot be deleted or changed, locks stay with their clips when reordered, and unauthorized changes are restored from the branch copy.
- Fixed full-film saves overwriting collaborators' edits. Before saving, the server merges the submitted film with the branch working copy using the saver's last received film as the base. Edits that other players have synced to camera clips, replays, keyframes, and actor tracks are preserved, while content protected by clip and keyframe locks keeps the server version. After the merged result is broadcast, collaborators' unsent local edits are reapplied and keep syncing.
- The file watcher ignores download and upload staging files. After a full model directory scan in one watch tick, the remaining file events in that tick skip further scans, avoiding repeated reloads and stalls on slow disks.
- Opening a clip's keyframe editor shows the editor's player face at the tail of the clip bar. Faces of several editors on the same clip appear side by side and disappear when the editors close it; when the clip's tail is out of view, the faces stay pinned to the timeline's right edge. Only viewers of the same film on the same branch see the faces, and this indicator is independent of the "Lock clips when editing" setting.

#### Transfers and compatibility

- Review sources, sizes, and local file changes before downloading films or updating a batch of assets. The client verifies the downloaded content before applying it.
- Packet size checks now include the session identifier to prevent disconnects when a packet exceeds the game's size limit.
- Collaboration now uses protocol **10** (adds clip editor avatar sync). Update the server and all participating clients to **2.1.3** together.

### v2.1.2

#### Fixed

- Fixed missing camera keyframes when pasting a film in multiplayer. The client opens the copy after the server saves the full film. The copy retains camera clips and keyframes, actors, actor track animations, and the film description.
- BBSOP level 1 players with film editing permission can paste a film as a new copy. The server checks the destination name and write permission to protect existing films.

#### Compatibility

- Update both the client and server to 2.1.2 to enable the new multiplayer film paste flow.

### v2.1.1

#### Fixed

- A keyframe lock could only be released by the server owner. Lock records did not store a creator, so the server treated removing a lock as a level-2 operation and a level-1 editor's release was reverted, which looked like the lock flashing back. Records now store their creator with the film: the creator can release their own, level 2 can release any, and other players' locks stay untouched because the server no longer lets one release clear a whole payload. Records saved before this release carry no creator and remain level-2 only. The menu now separates "Release my keyframe lock" from a lock made by somebody else.
- In the replay editor, another player's cursor sometimes appeared twice and on the wrong track. The same cursor-sync path was attached twice to the film panel's render hook: the older copy sent the position using the UIClips and keyframe-editor coordinates and rounded the row to whole layers, while the newer copy converted the row to a whole-track index and sent it again. Positions are merged per player UUID, so the two differently rounded targets overwrote each other every frame; the interpolated head jittered, jumped to the wrong row, and the old path also drew its own arrow. Cursor sending and drawing now go through a single path that always uses the whole-track index, and remote-cursor rendering skips the local player so your own arrow is not painted a second time as someone else's pointer.
- The keyframe lock mask was drawn on neighbouring tracks with the wrong width, especially after collapsing or expanding a section. There were two causes:
  - The mask's row position used a sheet's visible index where an index-based lookup was expected. A collapsed section and its header each take a row, so indices and rows drift apart and the mask lands on the neighbouring tracks. The mask now reads the same row cache the keyframes themselves are drawn with, and visibility is decided from that cache, so collapsed rows are no longer treated as visible and boxed.
  - The mask matched locks by sheet id, but a replay sheet's id is generated with the replay and a duplicated or pasted replay gets a new one, while a lock stores the channel id it was created on. After a dupe the two never matched, so the mask's width and covered tracks broke. Matching now uses the channel id for both drawing and click hit-testing.
- Releasing the last keyframe lock was refused by the server: once the last record was gone the client sent a payload without any lock data, the server read that as an unauthorized deletion and pushed the locked data back, so the lock flashed away and returned for creators and level-2 admins alike. The server now checks each record on its own: a record missing from the payload may only be removed by its creator or by level 2, and the other records are left untouched.

#### Improved

- Permissions, lifecycle, and lock checks now go through single entry points: level checks live in `BbsOpPermission`, the four persistent stores implement one `ServerLifecycle` that `BBSTogetherMod` registers, asset and clip locks share `AssetLockMode.allows()`, lock records are read and written by one `LockCodec`, JSON is written by `AtomicJson` (temp file plus atomic replace), and file SHA-1 comes from `FileHashes`. Behaviour and save formats are unchanged.
- A server OP can grant BBS admin (level 2) to other players from the player list, so a dedicated server no longer needs a manual `/bbsop`.
- Source comments keep only what explains *why*; issue numbers and phase markers are gone.

#### Verified

- Builds pass for all three targets: 1.20.1, 1.20.4, 1.21.11.

#### Compatibility

- Update client and server together: a keyframe lock record now carries its creator, and an older server does not read that field, so level-1 editors still cannot release their own locks on it. Records saved before this release have no creator and stay level-2 only. The network protocol version is unchanged.

### v2.1

#### Added

- Coop recording room redesigned: a resizable panel with film, branch, stage, replays and participants; the stage is read-only.
- Model lock moved to a top icon in the context menu, next to the add-category plus.
- Form category folders now sync as server assets under `form_categories/`.
- Clips can be locked one by one: an icon in the clip menu sets nobody / whitelist / blacklist, or removes the lock. The lock lives in the clip data, so it saves and undoes with the film.
- Locks are drawn on the timeline: a badge on the bar, greyed panels and blocked drag, cut, remove and double-click. The server re-checks snapshots and syncs, and reverts unauthorized changes.
- Keyframe ranges can be locked: the menu icon freezes the selected keys, including whole loop blocks; replay and camera editors both work.
- Locked ranges show as a dashed, locked overlay. Their keys are read-only and unlock restores editing; undos touching a range are refused.
- Film nodes tab reworked: top bar, film list, commit graph and details on separate levels, with search, filters and sorting.
- The commit graph gained aligned captions and date separators; narrow columns collapse, arrows select, Enter opens, Ctrl+C copies the short hash.
- The details pane is now a resizable two-column view; right-click can copy the hash or message, rename, reset, squash and check out a branch.
- The clip menu validates the clipboard first, so non-BBS data cannot be pasted (it used to crash the client).
- Asset sync completes only after the server confirms it, so nothing shows as done while the server lacks it.
- New "Lock clips when editing" switch (keyframes tab, off by default): opening a clip's keyframe editor locks it to you and closing releases it. Players editing it at the same time keep working; others cannot enter. Only the automatic lock is released. Needs protocol 6.

#### Fixed

- Restarting a coop recording now hides the old bodies of claimed replays.
- Changing the replay count then committing no longer desyncs or wipes replays.
- The coop recording end notice no longer shows raw keys.
- Closing chat or inventory while recording no longer makes the room panel cover the world.
- The Film nodes tab no longer stacks nodes at the top or refuses to scroll on first open.
- Undo could rewrite locked keyframes; the client now refuses with a notice and the server judges strictly.
- Asset and film sync failed wholesale: the size check measured the whole payload although it is chunked, so large content was dropped; only the chunk is checked now.
- Empty-payload channels were rejected; zero bytes travel as the sentinel again.
- Undo sync was lost with large deltas; the data now rides in the chunked payload.
- Long commit messages overflowed the last chunk; they are capped to the read length.
- Saving a film stalled the server and viewers missed it; parsing and writing moved off-thread and the save is persisted before it is broadcast.
- The server lost ticks during large transfers; disk reads and payload parses moved off the main and network threads.
- Joining with many films stuttered; the inventory is collected in the background and broadcast once.
- Memory grew over long sessions; the snapshot and hash caches are bounded LRUs now.
- Keyframe locks are read-only for everyone; level 1 and above only add and remove them.
- Remaining lock-edit paths are closed: properties, motion handles, loop menus, Ctrl-click, paste, gizmos and direct channel replacement.
- Undo outside a lock works, undos touching one are refused and the owning channel is re-pushed.
- The keyframe lock menu showed a white block; it uses a plain item now.
- The 1.21.11 client disconnected after joining; chunked channels are reassembled before parsing.
- Locking needed a second click; the server now decides per range.
- Locking rolled the film back to the previous edit; namespaced keys are merged key by key.
- Two players saw the lock box on different rows; it follows the plot height now.
- Lock outlines flickered, drifted or appeared on hidden tracks; fixed-pixel geometry and exact channel ids.
- The local keyframe lock guard crashed on start-up; it now injects `IUIKeyframeGraph`.
- Lock menus read "Whitelisted players" and "Blacklisted players" now.
- Locking a clip created a spurious commit; the lock uses its own sync channel without a full save.
- Level 1 could not create locks; level 1 and above can now, and level 2 keeps editing through locks.
- A level-1 player could still edit a clip a level 2 was editing; both lock kinds admit by whitelist and fall back to the clip index.
- "Lock clips when editing" never engaged for level 1; the protocol version is recorded whichever packet arrives first.
- A locked clip could still be opened by double-clicking; that path is guarded now.
- Server messages showed raw keys; both language tables are provided and verified by the build.
- A level-1 player could not lock a clip and the icon only flashed; the keyframe guard now validates payloads only for clips that hold a keyframe lock.
- Films opened with stale content and branches refreshed nothing; a branch counts as delivered only when its content is sent, and the record is cleared on disconnect.
- A crashed or disconnected player kept a clip occupied; disconnecting, leaving and switching branches release automatic locks, and a dead lock is taken over.
- A level-1 player could not create a keyframe lock; adding and removing now need level 1.
- The dashboard created an empty film called open; the sentinel no longer triggers a branch sync.

#### Verified

- Builds pass for all three targets: 1.20.1, 1.20.4, 1.21.11.

#### Compatibility

- The network protocol is now version 5 (4: upload and inventory receipts; 5: asset report and send-rejection receipts). Older clients still connect and degrade to "sent means done".
- Clip locks live in the clip's namespaced key; old data is treated as unlocked, no migration needed.
- Keyframe locks live in the owner's namespaced key (`bbs_together:keyframe_lock`); no migration needed.
- The packet size check inspects a single chunk, so the protocol no longer depends on payload size.
- "Lock clips when editing" needs protocol 6; the switch stays inactive on older servers.
- Players of level 1 and above create, change and remove locks; only level 2 edits through a lock.

### v2.0.4

#### Fixed

- Fixed a client crash when picking "request deletion" or "delete local copy" from a model category's context menu. If BBS reloaded its assets and rebuilt the model list while the menu was open, the category that built the menu left the UI tree and its `getContext()` returned `null`, which the menu action dereferenced on click (`crash-2026-11-17_11.38.31-client.txt`). The UI context is now resolved once, while the menu is built, instead of being requested from the element on click.
- Fixed the same pattern in the player behavior list menus (level, feature domain, and clear logs), the model and film lock menus, and the keyframe shape and interpolation pickers: each one now keeps the context resolved at build time and skips the action when it is missing.

#### Notes

- Client-side only; no server update is required. Both the 1.20.1–1.20.4 universal build and the 1.21.11 compatibility build carry the fix, and the network protocol remains version 3.
- All three targets build successfully.

### v2.0.3

#### Added

- Added an experimental Minecraft 1.21.11 compatibility build: separate artifact, Java 21, Fabric Loader >= 0.19.3, and BBS 2.7-1.21.11. The 1.20.x universal build is unchanged.
- Added a dedicated server and a second 1.21.11 dev client entry (`runClient12111B` / `run-1.21.11-client-b/`); both clients support auto-join with `-PjoinServer`.
- Adapted 1.21.11 CustomPayload networking, `Identifier.of`, render states, and Mixin overlays; restored the model-block lock badge, player hiding, keyframe highlighting, and player face rendering.
- Added startup payload pre-registration and a 64 MB total chunked-transfer cap to reduce first-packet loss and excessive chunk accumulation.
- Added structured transfer logs and metrics (egress/ingress bytes, completed/failed counts, average throughput, rate-limit waits) and a `server.asset_ingress_kbps` server-wide ingress limit.

#### Fixed

- Fixed the missing `mixins` declaration in the 1.21.11 `fabric.mod.json`, which prevented every 1.21.11 Mixin from loading and left UI features such as the lock panel unavailable.
- Fixed the model-block lock section not refreshing when permissions or asset locks changed while the panel was already open.
- Fixed 1.21.11 compatibility issues in networking, rendering, player hiding, keyframe highlighting, and skin faces.
- Corrected version numbers, build commands, and the 1.21.11 support scope in the README.

#### Verification

- All three targets build successfully: 1.20.1, 1.20.4, and 1.21.11.
- 1.21.11 was verified with a dedicated-server join, two simultaneous clients, a 9 MB asset transfer, a 1024 KiB/s ingress limit, and the 1.20.4 join/reconnect regression.

#### Compatibility

- Minecraft 1.20.1–1.20.4 continue to use one universal build; 1.21.11 uses a separate build, and client/server must run the same Minecraft version and Together build.
- The network protocol remains version 3; 1.20.x and 1.21.11 world saves are not guaranteed to interoperate.

#### Known limitations

- The 1.21.11 build still needs 30-minute sessions, sustained asset synchronization, and lock-contention stress tests; some visual items need re-validation.
- The 1.21.11 build requires BBS 2.7-1.21.11, which must be published from `lib/bbs-fs-1.21.11` to mavenLocal before building.

### v2.0.2

#### Added

- The save button appends the current edits as a commit on the player's current branch, so saved content is no longer reported as uncommitted. Periodic saves, film duplication, and post-recording saves still refresh the working copy only.
- Saving identical content does not create an empty commit (`time_spent_active` is ignored in the comparison).

#### Fixed

- Shutdown no longer stalls when players have joined: branch working copies are dirtiness-tracked, only changed copies are written on shutdown, and a `Flushed film saves` timing line is logged.
- Undo now reaches other players: the server dropped every undo packet because its empty crusher payload arrives as null, and the packet carried the wrong value for nested paths. Local undo of nested values is fixed as well.
- Camera clip keyframe edits are no longer silently dropped for other players (the first path segment was skipped).
- Rolling back a keyframe no longer reverts another player's newer edit: every replay path is validated, and unresolvable paths are still relayed to the other editors.
- Saving no longer pulls the editor's orbit camera back to the previous shot; rebinding a replay after a remote update keeps the pivot in place.
- Fixed a buffer mix-up in the BBS delta sync entry point that made native syncs fail to parse.

#### Compatibility

- Protocol version is now 3; clients and servers must both update to 2.0.2.

### v2.0.1

#### Added

- Added Minecraft 1.20.4 support. Releases are consolidated into a single build compatible with 1.20.1–1.20.4.
- Verified 1.20.4 dedicated server and client startup and join paths.

#### Fixed

- Fixed the model block panel rendering blank on first open in 1.20.4 while its buttons remained clickable.
- Fixed the 1.20.4 binary incompatibility in the model block NBT size check (`PacketByteBuf.writeNbt`).
- Fixed locked model block pick-block handling in 1.20.4 by intercepting `MinecraftClient.doItemPick`.
- Fixed player skins and the F3 debug HUD state being unreadable on a released client: lookups now accept both development and production method names.
- Fixed a client crash while the film and replay lists drew collaborator faces (a missing skin is no longer requested from the texture manager as a null texture).
- Fixed invited players being told the film was missing locally, which stopped them from recording replays; the session's branch film is now sent before recording starts.
- Removed the legacy refmap file; Loom now remaps Mixin annotations directly during `remapJar`.

### v2.0

#### Security

- The Fix28 snapshot channel now uniformly validates the FILM/RECORD domains, asset locks, deletion tombstones, co-op recording locks, and sender identity.
- Asset uploads, downloads, manifests, client writes, and local deletions are all confined to the assets root; absolute paths, drive letters, UNC paths, `..`, and symlinks are rejected.
- Crusher adds chunk-header validation, capacity limits, expiry cleanup, and a gzip decompression ceiling; each player gets a separate crusher on the Together channel.
- Model, texture, audio, and particle uploads map to their feature domain by path and are re-checked by the server.
- Added the `s_hello/c_hello` handshake; BBS-only servers stay editable, and older Together servers are recognized via the permission sync packet as a fallback.
- Model lock keys are normalized case-insensitively on Windows/macOS.
- The first admin on a dedicated server is now granted explicitly with `/bbsop <player> 2` from the console.

#### Sync and data

- Uploads now use server-side local SHA-1 and atomic temp-file replacement; per-player chunk temp files are isolated and their cumulative size verified.
- Uploads carry the server mtime as a CAS token; if someone else has already modified the file, the overwrite is refused and a resync is triggered.
- Model deletion tombstones are persisted; added `/bbstogether restore <model>`.
- The CDN URL/token now backs read-only downloads, falling back to the server whenever SHA-1/size verification fails.
- The server publishes `asset_sync_max_mb` / `coop_invite_seconds`; the client uses the server value as its download ceiling.
- The asset HUD is now a minimal bottom-left widget: an icon + 2px progress line + percentage while active, a checkmark pulse on completion, and a status dot while idle; it draws above all hotbars and menus without intercepting clicks.
- Fixed upload progress occasionally never finishing: a new scan cleans up old jobs, an empty job list finishes automatically, active/queued jobs time out and are reclaimed, and state transitions can wake it up again.
- Model block NBT larger than 4 MB now skips `BlockEntityUpdateS2CPacket` to stay under vanilla's 8 MB limit and avoid a disconnect; oversized forms require a chunk reload.

#### Films and UI

- Film save, rename, delete, undo, and folder operations all go through `FilmWriteGuard`.
- Folder rename/delete now migrates or cleans up branches, commits, player selections, editing state, cursors, form locks, and pending save jobs.
- Saves from the BBS manager on non-default branches go to branch storage and no longer overwrite the main film.
- Film rename/delete now notify only after success, so the server no longer changes state ahead of a BBS rejection.
- The replay structure keeps only the dedicated identity protocol.
- BBS-Cubed context menu compatibility; a single permission owner for the record button; `MorphRenderer` is hidden only in the film UI.
- The lock menu always shows whitelist/blacklist entries.

#### Runtime and engineering

- Server manifest/request/inventory handling moved to a bounded I/O thread pool; upload chunks are written in order on a single thread.
- Hard caps on the client SHA-1 cache and tombstone count.
- The commit graph now clips edges outside the viewport.
- File persistence moved to UTF-8 + atomic writes.
- The behavior log adds source tags, type/length validation, and per-player rate limiting.
- Removed duplicate l10n registration; Loom pinned to 1.15.5.

#### Verification

- The 2.0 build passes (`BUILD SUCCESSFUL`).
- The 1.7.9 baseline completed client startup, a single-client server, and a two-client connection smoke test; 2.0 gameplay and two-client interaction are pending re-testing against the acceptance checklist.
- The full two-player UI acceptance checklist is in the [acceptance checklist](docs/验收清单-TogetherLink-2.0.md).

#### Known limitations

- CDN supports only read-only download fallback.
- mtime CAS is not a strictly monotonic revision.
- The behavior log has no server signature/audit chain.
- `client-bbs-together-refmap.json` is a legacy file; the production jar has been verified to start, but the file was not regenerated.
- The commit graph clips off-screen edges; full rebuild/layout could still be optimized.
- Model block NBT larger than 4 MB skips its BlockEntityUpdate packet to stay under vanilla's 8 MB limit and avoid a disconnect; clients may need to reload the chunk to see the block's latest form.

### v1.7.9

- Added BBS level-2 asset locks: morph models, films, and model blocks can each be set to forbid all editing, allow only a whitelist, or forbid only a blacklist
- The model block panel gains "Lock editing" plus whitelist and blacklist columns; the lock menu always shows both list entries and supports selecting multiple players
- Lock display: a grey overlay on morph models, a padlock in the film list, and a per-player lock icon in the model block F3 outline
- Lock badges differ per player: those who cannot edit see a closed-lock badge; the lock's creator sees a small padlock in the bottom-right of the model cell when they can edit, plus an open padlock in the film list; other editors see no lock badge, and level-2 admins keep their management badge
- Locked models and locked films are read-only; locked model blocks cannot be broken or have their properties copied; model uploads, film writes, and model block writes are re-checked by the server
- Fixed locked model blocks vanishing or flickering after a denied break: the client no longer predicts the break, and the server resends the block and block entity data when cancelling; players who cannot edit a locked model block no longer open its panel with a right-click
- Locks are stored in `<world>/bbs/asset_locks.json` and migrated or cleaned up when a film or model is renamed or deleted
- Security hardening: the Fix28 snapshot channel uniformly validates the film domain/record domain/asset locks/deletion tombstones/co-op recording locks; asset upload paths are confined to the assets root; Crusher chunk headers and gzip decompression are capped, with a separate crusher per player
- Asset uploads now compute SHA-1 locally on the server and replace files atomically via temp files; multi-chunk temp files are isolated per player and their cumulative size verified; model deletion tombstones persist to `<world>/bbs/asset_tombstones.json`
- Added the `s_hello/c_hello` handshake: collaboration permissions and sync are enabled only on servers that actually run Together; BBS-only/vanilla servers stay editable instead of being misdetected as level-0 read-only
- The first admin on a dedicated server is now granted explicitly with `/bbsop <player> 2` from the console; model lock keys are normalized case-insensitively on Windows/macOS
- Film manager save/rename/delete, folder rename/delete, and undo sync all go through the unified `FilmWriteGuard`; during co-op recording, films can no longer be overwritten through legacy snapshot or undo channels
- The behavior log now writes temp files atomically; deleting logs requires OP or BBS level 2; downloads are recorded only for paths that actually pass verification

### v1.7.8.1

- Only one tab is kept per film; reopening a film from the film list switches to the existing tab, and duplicate tabs are cleaned up
- Switching back to a film from a blank "new tab" closes the temporary tab automatically
- The "Film nodes" tab stays pinned to the far left; opening a film no longer replaces it
- Fixed closed tabs reusing a closed document id: closing "Film nodes" no longer closes a film tab, and closing a film tab neither reopens it nor swallows the neighbouring tab
- The "Commits" dock page still merges into the properties stack by default on first load; after unlocking the layout it can be dragged, resized, or moved to another slot, and layout refreshes no longer force it back
- The commit details bar can be dragged by its entire top edge, the handle is a centered short line, and double-clicking restores the default height
- Every node in the commit graph gains a "Rename commit" right-click entry
- The commit graph can list legacy `_commits` history that has not been migrated yet, and migrates it on read

### v1.7.8

- When a film is opened, the server manager's LOAD returns the player's current branch directly, avoiding a duplicate transfer of the default branch and branch state
- Film selection and join requests only refresh the branch name and commit graph during the short window right after a whole film arrives
- The client caches the most recently opened films; in multiplayer they appear immediately on reopening and are reconciled with server data
- Branch and commit data moved into the film's own `_<film name>/_together/` directory, so it follows the film directory and stays out of the vanilla film list
- Legacy `<world>/bbs/films/_commits/<film>/` data migrates automatically on first access
- The server manager's SAVE writes to the player's branch, so non-default branches no longer overwrite the main film file
- Commits reuse the branch head snapshot cache; when the working copy is unchanged, repeated disk writes and BBS backups are skipped

### v1.7.7

- Commit reset is now a same-branch operation: "Revert to this commit" appears only when the commit's branch matches the player's current branch; cross-branch commits no longer offer a reset entry, and the server adds matching validation
- The reset dialog is reduced to two options: "Delete and reset" removes the commits after it, and "Keep and reset" keeps them in history; both use the selected commit as the reset point
- Added "Squash into this commit": right-click a commit that is on the same branch, is not the branch head, and is an ancestor of the current branch to squash the history between that commit and the current branch head into a single node, keeping the branch head's film content; the operation is refused with a message when the range is referenced by another branch
- Commit graph layout: the default branch is pinned to the center line and other branches alternate left/right, reducing crossing lines when several branches pile up on one side; commit text starts to the right of the lane band
- The co-op recording invite panel now uses vanilla's online player list, fixing missing rows and heads for some players (especially those who just joined and have no behavior records yet)
- Auto-commit before co-op recording invites: when "Send invite" is clicked and the current film has uncommitted changes (including structural changes such as newly added replays), the client commits to the current branch first, so the server no longer validates the replay count against a stale working copy
- Both BBS level 1 (editor) and level 2 (admin) can send co-op recording invites; domain whitelists now only restrict editable content and no longer affect the invite entry
- Fixed commit details rebuilding the whole film diff every second while the editor page is idle, which made large films stutter: it now rebuilds per edit version, at most once per second, and the per-second activity tick no longer triggers sync or diff computation
- Added the `s_commit_squash` packet; client and server must run the same version

### v1.7.6

- Multiplayer branch isolation: each player can switch between and edit different branches of the same film; branch working copies and each player's branch choice are persisted by the server; players on the same branch keep collaborating in real time, and commits land on the initiator's current branch
- Each player's commit graph computes `current` / `head` independently, so headers, current-commit highlighting, uncommitted changes, and commit targets no longer mix in other players' branches
- Branch switching uses the authoritative `c_film_branch_state` packet and is no longer subject to the 5-second pending timeout; the commit graph right-click menu gains "Check out this commit's branch", with a clear message on failure
- The selected commit in the graph survives data refreshes, keyed by film + commit id, instead of jumping back to the latest commit; other players' selected heads and each player's branch-head avatars are always shown
- Avatars match the replay list style: a 10px face, a 1px opaque player-color outline, and a 1px gap; your own avatar comes first
- Commits without an explicit color (including new branches) default to the UI theme color; manual colors and explicit grey still follow the color stored by the server
- Fixed all players sharing a global current branch, which made edits/commits be dropped by the server after switching branches
- Fixed asset manifest requests getting no response when the server's `config/bbs/assets` directory did not exist, which made the F6 "Upload all models" button appear dead (the server now recreates the directory and replies with an empty manifest)
- Added network transfer compression: large payloads such as film workspaces are GZIP-compressed before chunked sending, while small packets stay as they are
- Co-op recording supports cross-branch invites: after accepting, the invited player automatically commits their branch and switches to the initiator's branch; if the switch fails they do not join the session and get a message
- Fixed a network flood from resending player color packets every tick after joining a world
- Server film file reads/writes are locked to avoid conflicts with BBS saves; opening a film that has not been uploaded to the server yet no longer spams errors into the log

### v1.7.5

- Added film commits (version history): the "Film nodes" tab shows a commit graph per film, supporting commit, revert, reset, branch creation, and branch switching; commits can be colored individually and the color is synced by the server to every player
- The film editor's "Properties" group gains a "Commits" sub-tab, so the commit graph and commit info can be viewed in place without leaving the editor
- The server owner gets BBS level 2 by default on their first join

### v1.7.4

- Added co-op recording: right-click the "Record replay" button to invite players; after accepting through the top-right pinned popup (the hotkey can be changed in the "Film controller" category of BBS settings), they enter the replay selection room; once everyone has claimed a replay the initiator starts recording, members can stop midway, and the server merges and broadcasts automatically after everyone submits
- Added model deletion requests: right-click a model → "Request server deletion", and admins approve it in the behavior list; after deletion a persistent tombstone stops auto-sync from bringing the model back; a "Delete locally only" option is also available
- Added recording sub-permissions: a "Record" subdomain under the film domain controls replay recording and the "Record video/screenshot" buttons
- Added undo protection: undos are validated by the server, and content already modified by others can no longer be rolled back with one click
- Improved asset sync: the manifest carries modification times and conflicts are arbitrated automatically; uploads use the server mtime as a CAS token, so the two sides no longer exchange the same file back and forth
- CDN settings feed the read-only download path: assets are fetched from the configured CDN address first, verified by SHA-1/size, then written to disk, falling back to the server on failure; uploads and permission checks remain the server's responsibility
- The server sends `asset_sync_max_mb` / `coop_invite_seconds` to clients in the hello packet, so the download ceiling no longer depends on each side's own configuration
- Server manifest/request/inventory handling moved to a bounded shared I/O thread pool, and upload chunks are written in order on a single thread (no longer occupying the server tick thread); the client SHA-1 cache and deletion tombstones are capped to prevent unbounded growth over long sessions or from malicious packet floods
- l10n keeps only the addon event registration, removing the duplicate registerOne and the repeated language-file loading at startup
- Folder rename/delete now migrates or cleans up branch/commit data, plus players' commit selections, editing/screen state, cursors, form locks, and pending save jobs
- Added `/bbstogether restore <model>`: clears a persistent deletion tombstone and allows a deleted model to be uploaded again
- Added per-player rate limiting for manifest resync and behavior reports, so a level-1 client cannot flood the behavior log
- Fixed a crash when clicking a level group header to filter the behavior list
- Note: client and server must run the same version; in whitelist mode, level-1 players are denied recording by default after upgrading, and an admin must run `grant record allow`

### v1.7.3

- Added the BBS permission level system: level 0 read-only, level 1 editor, level 2 admin, with eight feature domains that can be toggled individually
- Added the `/bbsop` command: query or set permission levels and allow/deny per domain
- The behavior panel's player list is grouped by level, with drag-and-drop level changes, right-click management, and group filtering

### v1.7.2

- Added the server behavior panel: records edit/download/upload audit logs, entries can be clicked to jump, with OP management and anonymity protection
- Adapted to BBS FS 2.7
- Fixed crashes when a film file was locked during writing, and an out-of-bounds crash in sync

### v1.7.1

- The F6 panel gains "Download all models" and "Upload all models" buttons that sync only differing files
- Added a per-file size ceiling (16 MB–2 GB); oversized files are skipped and flagged
- Uploads are sent with an interval per file to avoid dropping the connection on large files

### v1.7

- Uploaded assets are stored on the server as the authoritative copy for all players
- Asset manifest and transfer improvements; large files are skipped automatically, and sync runs in the background without stutter

### v1.6.16 (legacy)

- Initial version based on BBS FS 2.4, already adapted to the 2.6 addon API; multiplayer cursors, selection, film sync, and recording coordination

## License

MIT
