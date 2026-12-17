# TogetherLink 架构

本文记录 TogetherLink 的模块划分、网络协议通道与 mixin 分布。改动模块边界、新增通道或新增 mixin 时同步更新；BBS 版本变更后先跑 `scripts/audit/` 下的审计脚本再改这份文档。

- 项目是**纯 mixin addon**：`lib/` 里的 BBS FS 源码没有任何面向本项目的钩子（无 `together` / `bbsop` / `coop` 字样），所以所有介入点都是 mixin + 自建通道。
- 通用源码在 `src/main/java`、`src/client/java`，版本差异放 `java-1.20` / `java-1.21.11` 覆盖层，编译时按目标版本替换同名类。
- 同一套代码构建 1.20.1–1.20.4 通用产物与 1.21.11 兼容产物，见 README 的构建表。

## 模块地图

### 服务端（`src/main/java/mchorse/bbs_together`）

| 包 / 文件 | 职责 |
|---|---|
| `BBSTogetherMod` | 模组入口：读配置、注册 `ServerLifecycle` 存储器、注册服务端通道 |
| `ServerLifecycle` | 四个持久化存储器（权限、锁、行为日志、删除 tombstone）的统一注册与收尾 |
| `BBSTogether` | 公共常量与路径解析（`AssetPaths` 的调用方） |
| `network/TogetherServerNetwork` | 处理资产清单、权限、锁、影片写入、提交图、协作、撤销和行为日志 |
| `network/TogetherWire` | 为通道添加 `consent/` 前缀，按连接校验会话标识 |
| `network/FilmTransferServer` / `network/FilmTransferOffer` | 发送影片摘要，收到确认后复核权限并分片传输，取消失效的请求 |
| `network/AssetBundle` / `network/AssetRevision` / `network/AssetHistory` | 校验文件版本，分批写入模型和形态分类，维护共享文件的删除记录及恢复副本 |
| `network/FilmOperations` / `network/FilmSaveMerge` | 处理影片与文件夹操作，按分支合并本次保存和已同步的编辑 |
| `PovData` / `mixin/PovValueGroupMixin` | 在未安装 POV 时保留已识别的扩展字段，供影片读写和录制合并使用 |
| `ReplayStructureRecovery` / `network/FilmSyncMetadata` | 分别处理回放列表与增量编辑路径，校验分支、回放标识和数据边界 |
| `FilmSnapshotServer` | 跟踪编辑器成员，校验离开编辑器和录制前的快照 |
| `network/FilmWriteGuard` / `network/FilmFileLock` | 影片写入策略与文件级串行化，所有保存/改名/删除都经过它们 |
| `locks` | `AssetLockManager` 管理资产锁，`ClipLockGuard` 和 `KeyframeLockGuard` 校验剪辑与关键帧编辑，`AssetTombstones` 记录模型删除标记 |
| `bbsop` | `BbsOpPermission` 等级与域判定、`BbsOpManager` 玩家等级持久化、`BbsOpDomain` 功能域 |
| `commits` | 提交图（`FilmCommitStore`）、分支工作副本（`BranchWorkspace`）、差异（`FilmDiffBuilder`）、原子写入 |
| `behaviors` | 行为日志（`BehaviorLogManager`）与查询 |
| `utils` | `AtomicJson`、`FileHashes`、`AssetPaths` 等小工具 |
| `duck` | 跨 mixin 的访问器接口（如 `ValueGroupForeign`） |
| `compat` | 服务端版本差异适配（命令、NBT、玩家 API、网络入口） |
| `src/main/java-1.20`、`src/main/java-1.21.11` | 版本覆盖层：`compat` 与 `network/TogetherServerNetworking` 的版本实现 |
| `src/main/java-1.20/…/compat/PovReplayCompat` | 在 1.20.x 上协调 BBS-POV 和 BBS-Cubed 对回放动作的处理 |

### 客户端（`src/client/java/mchorse/bbs_together`）

| 包 / 文件 | 职责 |
|---|---|
| `BBSTogetherClient` / `BBSTogetherModClient` | 客户端入口：注册接收器、初始化 HUD 与定时同步 |
| `network/TogetherClientNetwork` | 发送请求、处理快照与广播、管理资产上传队列 |
| `network/TogetherClientConsent` / `ui/TransferConsentUi` | 管理当前连接的启用状态，按通知设置自动接受变更或显示确认窗口 |
| `network/FilmTransferClient` / `network/AssetTransferClient` | 核对请求、来源、大小和摘要，通过校验后应用影片或替换资产 |
| `network/AssetUploadReview` / `network/FilmAssets` | 按目录筛选上传文件，检查影片引用的本地资源及可用下载来源 |
| `sync/ModelWatchBatch` | 合并同一批文件事件触发的模型目录扫描 |
| `compat/PovEditorCompat` | 识别 POV 时间轴和轨道，映射远端光标和关键帧选区 |
| `network/CoopClient` | 协作房间状态机与邀请弹窗 |
| `sync` | 左下角同步状态组件、形态类别共享、超大资产清单 |
| `locks` | 客户端侧的锁缓存与判定（`AssetLockClient`、`KeyframeLockClient`、`ClipLockClient`） |
| `bbsop` | 客户端权限快照（`BbsOpClientState`）与只读遮罩（`ReadOnlyOverlay`） |
| `commits` | 提交图 UI 数据源 |
| `ui` | 提交页、协作面板、行为日志面板等新增界面 |
| `mixin` | 全部客户端注入点（见下） |
| `render` | 协作光标、锁标记等渲染辅助 |
| `compat` | 客户端版本差异适配 |
| `src/client/java-1.20`、`src/client/java-1.21.11` | 版本覆盖层：`compat`、`network/TogetherClientNetworking`、`render/ModelBlockLockRenderer`、`ui/UIPlayerFaceRenderer`、两个 mixin（`MorphRendererMixin`、`UIKeyframeDopeSheetMixin`） |

### 资源

| 文件 | 内容 |
|---|---|
| `src/main/resources/bbs-together.mixins.json` | 通用 mixin 13 个 |
| `src/client/resources/bbs-together.client.mixins.json` | 客户端 mixin 62 个 |
| `src/main/resources-1.21.11/…`、`src/client/resources-1.21.11/…` | 1.21.11 的 mixin 配置副本（通用 13 个、客户端 61 个，少 `ModelBlockEntityRendererBbsOpMixin`） |
| `src/main/resources/assets/bbs_together/` | `checkLangCopy` 校验原版语言文件（`lang/`）与 BBS 语言文件（`assets/strings/`）的键和值是否一致 |

## 协议通道

2.1.3 使用协议 **11**。当前共声明 98 个不同的通道，下表省略统一前缀 `bbs_together:consent/`。例如完整的握手请求为 `bbs_together:consent/s_hello`。

- 玩家启用协作后，客户端发送协议版本和本次连接的 UUID。服务端校验版本后返回相同的 UUID 和资产大小上限。除握手和撤回消息外，两端都先校验会话标识，再读取业务数据。
- 客户端通过 `s_sync_pref` 告知服务端是否启用资产下载。「接收变更通知」统一控制影片和资产的传输确认窗口。关闭后，客户端自动同意当前及后续的上传和下载，包括手动发起的传输。每次联机仍需单独启用 Together。
- `s_*` 通常由客户端发往服务端，`c_*` 通常由服务端发往客户端。`c_replay_structure_fix1615` 还用于客户端上报选中项映射。`_fixNN` 后缀属于通道名。

| 域 | 通道 |
|---|---|
| 握手与同步偏好 | `s_hello`、`c_hello`、`s_consent_revoke`、`s_sync_pref` |
| 权限管理 | `s_bbsop_set`、`s_bbsop_grant`、`c_permissions`、`c_bbsop_sync` |
| 资产同步 | `s_asset_request`、`s_asset_resync`、`s_asset_upload`、`s_asset_applied`、`c_asset_manifest`、`c_asset_file`、`c_assets_changed`、`c_asset_upload_ack`、`c_asset_rejected` |
| 资产锁 | `s_asset_lock`、`c_asset_locks` |
| 影片列表与保存 | `s_film_save_sync`、`s_film_data_sync`、`s_film_list_changed`、`s_film_screen`、`s_film_selection`、`c_film_data_sync`、`c_film_renamed`、`c_film_deleted`、`c_film_list_changed`、`c_film_screens`、`c_film_selections`、`c_film_branch` |
| 影片下载 | `s_film_download_request`、`c_film_download_offer`、`s_film_download_decision`、`c_film_download_chunk`、`c_film_download_cancel` |
| 编辑器与快照（`FilmChannels`） | `s_film_join_request_fix28`、`s_film_leave_snapshot_fix30`、`s_recording_baseline_snapshot_fix64` |
| 回放结构恢复 | `s_replay_structure_fix1615`、`c_replay_structure_fix1615` |
| 回放选择与形态锁 | `s_replay_selection`、`s_replay_form_lock`、`c_replay_selections`、`c_replay_form_locks` |
| 协作光标与配色 | `s_cursor_position`、`s_player_color`、`c_cursor_positions`、`c_player_colors` |
| 合作录制 | `s_coop_invite`、`s_coop_respond`、`s_coop_pick`、`s_coop_ready`、`s_coop_start`、`s_coop_cancel`、`s_coop_leave`、`s_coop_mouse`、`c_coop_request`、`c_coop_request_closed`、`c_coop_room`、`c_coop_begin`、`c_coop_end`、`c_coop_mouse` |
| 提交图与分支 | `s_commits_query`、`s_commit_index`、`s_commit_create`、`s_commit_diff`、`s_commit_head`、`s_commit_selection`、`s_commit_color`、`s_commit_rename`、`s_commit_revert`、`s_commit_squash`、`s_branch_create`、`s_branch_checkout`、`c_commits`、`c_commit_index`、`c_commit_added`、`c_commit_selections`、`c_commit_color`、`c_commit_renamed`、`c_commit_rejected`、`c_player_commit_positions` |
| 撤销 | `s_undo_sync`、`c_undo_rejected` |
| 录制与编辑焦点 | `c_toggle_recording`、`s_recording_finished`、`s_keyframe_edit_focus`、`s_clip_editor_focus`、`c_clip_editors` |
| 行为日志 | `s_behavior_report`、`s_behavior_query`、`c_behavior_list`、`s_remove_player_logs`、`s_set_operator` |
| 模型删除 | `s_model_delete_request`、`s_model_delete_decision`、`c_model_deleted` |

粘贴影片继续使用 BBS 的保存请求。服务端确认创建成功后，客户端通过影片下载通道请求副本。合作录制使用相同的下载流程，客户端完成校验和加载后发送 `s_coop_ready`，服务端再核对认领请求和回放占用情况。

回放列表与分支、原回放标识和索引映射一起分片。接收端先重组数据，再读取映射和列表。位置关键帧等增量更新通过 `FilmSyncMetadata` 统一解析路径，撤销和锁检查使用相同的相对路径。

## Mixin 分布

通用配置的 13 个 mixin 与客户端配置的 62 个 mixin 合计 75 个。1.21.11 的客户端配置少一个渲染类。

### 权限与门禁（服务端）

| Mixin | 目标 | 作用 |
|---|---|---|
| `ServerNetworkBbsOpMixin` | `ServerNetwork` | 等级 0 硬拦截、模型方块追踪、影片加载闸门等全部 ServerNetwork 注入 |
| `BBSCommandsMixin` | `BBSCommands` | 把 `/bbsop` 与权限判定接到 BBS 命令分发 |
| `PermissionUtilsBbsOpMixin` | `PermissionUtils` | 等级 1/2 绕过 `bbsEditing` 游戏规则与 OP 限制 |
| `ActionManagerBbsOpMixin` | `ActionManager` | 录制起点的服务端闸门 |
| `ModelBlockEntityMixin` | `ModelBlockEntity` | 记录模型方块选型行为日志 |
| `ModelBlockEntityPacketMixin` | `ModelBlockEntity` | NBT 超包上限时丢弃原版更新包 |
| `PacketCrusherBoundsMixin` | `PacketCrusher` | 本项目通道的最后一道边界检查 |
| `FormStableIdsEmptyKeyMixin` | `FormStableIds` | 消除空轨道键的日志刷屏 |
| `ValueGroupForeignAccessor` | `ValueGroup` | 暴露外键回调（duck 接口实现） |

### 影片写入与存储（服务端）

| Mixin | 目标 | 作用 |
|---|---|---|
| `FilmStorageLockMixin` | `CompressedDataStorage` | 影片 gzip 读写串行化 |
| `FilmLoadQuietMixin` | `BaseManager` | 加载/保存路径的静默与桥接 |
| `PovValueGroupMixin` | `ValueGroup` | 读取影片时补充缺失的 POV 字段，避免保存时丢失数据 |
| `ActionPlayerCoopCastMixin` | `ActionPlayer` | 合作录制时替换动作实体不残留旧演员 |

### 客户端：权限与只读

| Mixin | 目标 | 作用 |
|---|---|---|
| `UIDashboardPanelsBbsOpMixin` | `UIDashboardPanels` | 底部导航按域灰化 |
| `UIFilmPreviewBbsOpMixin` | `UIFilmPreview` | 预览工具栏两个录制按钮的域判定 |
| `UIFilmPreviewNullGuardMixin` | `UIFilmPreview` | 空影片保护 + 只读遮罩 |
| `UIFormListBbsOpMixin` | `UIFormList` | 形态列表「编辑形态」按钮只读 |
| `UIFormPaletteBbsOpMixin` | `UIFormPalette` | 形态编辑器进入门槛与备份闸门 |
| `UIModelBlockPanelBbsOpMixin` | `UIModelBlockPanel` | 模型方块面板只读 + 点击护盾 |
| `UIModelEditorPanelBbsOpMixin` | `UIModelEditorPanel` | 锁定模型的编辑器门禁 |
| `UIReplayPropertiesPanelBbsOpMixin` | `UIReplayPropertiesPanel` | 回放属性面板只读遮罩 |
| `UIReplaysListPanelBbsOpMixin` | `UIReplaysListPanel` | 回放列表工具栏只读 |
| `FilmsBbsOpMixin` | `Films` | 录制热键与影片入口的域判定 |
| `FilmRecordingControllerBbsOpMixin` | `FilmRecordingController` | 录制机械的域判定 |
| `BBSClientInitMixin` | `BBSModClient` | 客户端初始化：注册接收器与定时任务 |

### 客户端：锁

| Mixin | 目标 | 作用 |
|---|---|---|
| `BaseValueEditLockMixin` | `BaseValue` | 值编辑前的锁判定 |
| `KeyframeLockMixin` | `Keyframe` | 关键帧级锁判定 |
| `KeyframeChannelLockMixin` | `KeyframeChannel` | 轨道级锁判定 |
| `UIElementKeyframeLockMixin` | `UIElement` | 锁定区间的命中拦截 |
| `UIKeyframeClipLockMixin` | `UIKeyframeClip` | 剪辑内关键帧锁 |
| `UIKeyframeFactoryLockMixin` | `UIKeyframeFactory` | 新建关键帧时拒绝落在锁内 |
| `UINumericKeyframeFactoryLockMixin` | `UINumericKeyframeFactory` | 数值关键帧同上 |
| `UIKeyframeLoopsLockMixin` | `UIKeyframeLoops` | 循环块整体锁定 |
| `UIKeyframeDopeSheetMixin` | `UIKeyframeDopeSheet` | 锁定遮罩与虚线外沿绘制 |
| `UIKeyframesLockMixin` | `UIKeyframes` | 关键帧锁菜单按钮与锁定内容过滤 |
| `IUIKeyframeGraphLockMixin` | `IUIKeyframeGraph` | 图接口上的锁判定 |
| `UIReplayPropTransformLockMixin` | `UIReplayPropTransform` | 变换属性锁 |
| `UIClipLockShieldMixin` | `UIClip` | 无权限剪辑面板灰化 |
| `UIClipsLockMenuMixin` | `UIClips` | 相机时间轴多一个右键菜单消费者 |
| `UIClipsPanelPickGuardMixin` | `UIClipsPanel` | 拒绝打开无权限剪辑的属性/关键帧面板 |
| `ValueChangeUndoLockMixin` | `ValueChangeUndo` | 撤销落点触及锁时拒绝 |
| `ValueChangeUndoResolveMixin` | `ValueChangeUndo` | 让撤销解析影片直接子级以下的值 |
| `UIFilmUndoHandlerMixin` | `UIFilmUndoHandler` | 影片撤销的锁判定 |

### 客户端：资产同步与超大资产

| Mixin | 目标 | 作用 |
|---|---|---|
| `FormCellRendererTooLargeMixin` | `FormCellRenderer` | 超大形态的红底与「过大」标签 |
| `TextureCellRendererOversizedMixin` | `TextureCellRenderer` | 超大纹理同上 |
| `UILikeableStringListOversizedMixin` | `UILikeableStringList` | 声音选择列表的超大标灰 |
| `UIListOversizedMixin` | `UIList` | 通用列表行标灰 |
| `UIFormCategoryModelSizeMixin` | `UIItemGrid` | 形态类别网格的超大标记 |
| `UIFormCategoryBbsOpMixin` | `UIFormCategory` | 只存在于本地、未上传的形态显示灰色渐变遮罩 |
| `UserFormSectionCategoriesPathMixin` | `UserFormSection` | 把用户形态类别放到资产同步可见的位置 |
| `ModelManagerMixin` | `ModelManager` | 模型编辑器保存上报 |

### 客户端：协作与同步

| Mixin | 目标 | 作用 |
|---|---|---|
| `UIClipsMixin` | `UIClips` | 相机时间轴协作光标 + 只读 |
| `UIFilmPanelMixin` | `UIFilmPanel` | 影片编辑器全部注入：光标/选区同步、撤销广播、出现/离开 |
| `UIReplayListMixin` | `UIReplayList` | 回放列表结构广播、形态锁、选择头 |
| `UIDashboardMixin` | `UIDashboard` | 仪表盘协作入口 |
| `UIDataOverlayPanelMixin` | `UIDataOverlayPanel` | 数据面板协作状态 |
| `UIDataPathListMixin` | `UIDataPathList` | 路径列表协作状态 |
| `UIReplaysEditorMixin` | `UIReplaysEditor` | 回放编辑器轨道列表过滤与切换回放时的同步收尾 |
| `FilmRepositoryMixin` | `FilmRepository` | 优先使用当前分支缓存，缺少副本时请求下载 |
| `UIUtilityOverlayPanelMixin` | `UIUtilityOverlayPanel` | 工具面板协作状态 |
| `WatchDogProxyMixin` | `WatchDogProxy` | 过滤传输临时文件，标记文件变更批次的起止位置 |
| `ModelFormSectionMixin` | `ModelFormSection` | 合并同一批文件变更触发的模型列表刷新 |
| `UIFilmPanelSaveSyncMixin` | `UIDataDashboardPanel` | 保存后同步 |
| `UIFilmControllerRecordingSyncMixin` | `UIFilmController` | 录制状态同步 |
| `SyncHudOverlayMixin` | `UIContext` | 同步指示器置顶绘制 |
| `UIBaseMenuCoopPopupMixin` | `UIBaseMenu` | 任意 BBS 界面上的协作邀请弹窗 |
| `IUIKeyframeGraphDefaultKeyframeMixin` | `IUIKeyframeGraph` | 默认关键帧样式 |
| `MorphRendererMixin` | `MorphRenderer` | 玩家头像渲染（1.20 / 1.21.11 各一份） |

### 客户端：提交图

| Mixin | 目标 | 作用 |
|---|---|---|
| `UIFilmPanelCommitsMixin` | `UIFilmPanel` | 影片编辑器的提交图停靠面板与按钮 |
| `UIDataDashboardPanelCommitsMixin` | `UIDataDashboardPanel` | 数据面板认识「提交」这个非影片 id |
| `UIPanelTopBarCommitsMixin` | `UIPanelTopBar` | 给提交按钮腾出标签条位置 |
| `UITabListCommitsMixin` | `UITabList` | 提交页固定为第一个标签 |

### 客户端：模型方块

| Mixin | 目标 | 作用 |
|---|---|---|
| `ModelBlockPickGuardMixin` | `MinecraftClient` | 锁定方块禁止选取 |
| `ModelBlockBreakGuardMixin` | `ClientPlayerInteractionManager` | 锁定方块禁止本地破坏预测 |
| `ModelBlockEntityRendererBbsOpMixin` | `ModelBlockEntityRenderer` | 锁定方块的调试边框内画相机朝向挂锁（1.21.11 无此配置项） |

## 为什么这里是 mixin

| 情况 | 做法 | 理由 |
|---|---|---|
| 需要在 BBS 已有方法内部插入判定（保存、上传、点击、渲染） | mixin `@Inject` | BBS 没有为本项目预留钩子，`lib/` 源码里没有任何 `together` / `bbsop` / `coop` 引用 |
| 需要在方法返回后改写结果（拦截、还原、替换） | mixin `@Inject(cancellable)` + `@At("RETURN")` | 同上；且必须在 BBS 自己写盘/发包之前完成 |
| 需要给 BBS 类加字段或方法 | mixin `@Unique` 或 `duck` 接口 | 避免直接改上游源码 |
| 一个类需要多处注入 | 合并进同一个 mixin 类（如 `ServerNetworkBbsOpMixin`、`UIFilmPanelMixin`） | 注入点集中便于审计，mixin 数量只统计类 |
| 只需读写自己的数据、不介入 BBS 内部 | 普通类 + 自建通道 | 不碰上游代码，升级 BBS 时不需要改 |
| 版本间签名不同 | `java-1.20` / `java-1.21.11` 覆盖层各一份 | 编译时只编入目标版本，避免运行期分支 |
| 新增 mixin | 必须同时登记 4 份 `mixins.json` 中对应的两份（通用 + 1.21.11 副本） | 漏登记等于没生效；`scripts/audit/mixin_vs_bbs.py` 会核对目标类是否仍存在 |

## 维护脚本

`scripts/audit/` 下的脚本在**切换 BBS 版本**或**新增/删除 mixin、通道**时各跑一次：

| 脚本 | 检查 |
|---|---|
| `mixin_vs_bbs.py` | 每个 mixin 的目标类在目标 BBS jar 中是否仍存在 |
| `version_matrix.py` | 三份版本（1.20.1 / 1.20.4 / 1.21.11）的源码与 mixin 配置差异 |
| `reg_check.py` | `mixins.json` 登记的类与磁盘文件是否一一对应 |
| `i18n_scan.py` | 语言键集合（`lang/`、`assets/strings/`、代码引用）是否一致 |
