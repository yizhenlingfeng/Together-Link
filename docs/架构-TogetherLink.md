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
| `network/TogetherServerNetwork` | 服务端全部通道的注册与处理：资产同步、权限、锁、影片写入、提交图、协作、撤销、行为日志、模型删除 |
| `network/FilmWriteGuard` / `network/FilmFileLock` | 影片写入策略与文件级串行化，所有保存/改名/删除都经过它们 |
| `locks` | `AssetLockManager`（资产锁）、`ClipLockManager`（剪辑锁）、`KeyframeLockManager`（关键帧锁）、`DeleteTombstoneStore`（删除墓碑）、`LockCodec` / `AtomicJson` 读写 |
| `bbsop` | `BbsOpPermission` 等级与域判定、`BbsOpManager` 玩家等级持久化、`BbsOpDomain` 功能域 |
| `commits` | 提交图（`FilmCommitStore`）、分支工作副本（`BranchWorkspace`）、差异（`FilmDiffBuilder`）、原子写入 |
| `behaviors` | 行为日志（`BehaviorLogManager`）与查询 |
| `utils` | `AtomicJson`、`FileHashes`、`AssetPaths` 等小工具 |
| `duck` | 跨 mixin 的访问器接口（如 `ValueGroupForeign`） |
| `compat` | 服务端版本差异适配（命令、NBT、玩家 API、网络入口） |
| `src/main/java-1.20`、`src/main/java-1.21.11` | 版本覆盖层：`compat` 与 `network/TogetherServerNetworking` 的版本实现 |

### 客户端（`src/client/java/mchorse/bbs_together`）

| 包 / 文件 | 职责 |
|---|---|
| `BBSTogetherClient` / `BBSTogetherModClient` | 客户端入口：注册接收器、初始化 HUD 与定时同步 |
| `network/TogetherClientNetwork` | 客户端全部通道：发送请求、处理快照与广播、资产上传队列 |
| `network/CoopClient` | 协作房间状态机与邀请弹窗 |
| `sync` | 左下角同步状态组件、形态类别共享、超大资产清单 |
| `locks` | 客户端侧的锁缓存与判定（`AssetLockManager`、`KeyframeLockClient`、`ClipLockGuard`） |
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
| `src/main/resources/bbs-together.mixins.json` | 服务端 12 个 mixin |
| `src/client/resources/bbs-together.client.mixins.json` | 客户端 60 个 mixin |
| `src/main/resources-1.21.11/…`、`src/client/resources-1.21.11/…` | 1.21.11 的 mixin 配置副本（服务端 12、客户端 59，少 `ModelBlockEntityRendererBbsOpMixin`） |
| `src/main/resources/assets/bbs-together/lang/`、`assets/strings/` | 服务端语言（`lang/`）与随资产包下发的字符串（`assets/strings/`），键集由 `checkLangCopy` 校验 |

## 协议通道

所有通道都在 `bbs_together` 命名空间下，注册与编解码集中在 `network/TogetherServerNetwork`（服务端）与 `network/TogetherClientNetwork`（客户端）；影片快照类通道另有 `FilmChannels`、回放结构通道在 `ReplayStructureRecovery`。当前共 105 个唯一通道。

命名约定：

- `s_*` 客户端→服务端，`c_*` 服务端→客户端。
- `_fixNN` 后缀是**线上协议的一部分**，不是历史遗留注释：它标记该通道在某个修复版本改变了负载结构，旧版本客户端/服务端会因通道不同而互不解析，从而避免用旧格式读新数据。改名必须同步升级协议版本号并双侧同版本发布。

| 域 | 通道 |
|---|---|
| 握手与快照 | `s_hello`、`c_hello`、`c_server_limits`、`c_permissions`、`c_bbsop_sync`、`s_sync_pref` |
| 权限管理 | `s_bbsop_set`、`s_bbsop_grant`、`c_permissions`、`c_bbsop_sync` |
| 资产同步 | `s_asset_report`、`s_asset_report_delta`、`s_asset_request`、`s_asset_resync`、`s_asset_upload`、`c_asset_manifest`、`c_asset_file`、`c_asset_hint`、`c_assets_changed`、`c_asset_upload_ack`、`c_asset_rejected`、`c_asset_inventory_ack`、`c_server_limits` |
| 资产锁 | `s_asset_lock`、`c_asset_locks` |
| 影片列表与保存 | `s_film_inventory`、`s_film_save_sync`、`s_film_data_sync`、`s_film_renamed`、`s_film_deleted`、`s_film_list_changed`、`s_film_screen`、`s_film_selection`、`c_film_saved_sync`、`c_film_data_sync`、`c_film_renamed`、`c_film_deleted`、`c_film_list_changed`、`c_film_screens`、`c_film_selections`、`c_film_branch`、`c_film_branch_state`、`c_toggle_recording` |
| 加入/离开快照（`FilmChannels`） | `s_film_join_request_fix28`、`c_film_join_source_request_fix28`、`s_film_join_snapshot_fix28`、`s_film_leave_snapshot_fix30`、`s_film_structure_snapshot_fix34`、`s_recording_baseline_snapshot_fix64` |
| 回放结构恢复 | `s_replay_structure_fix1615`、`c_replay_structure_fix1615` |
| 回放选择与形态锁 | `s_replay_selection`、`s_replay_form_lock`、`c_replay_selections`、`c_replay_form_locks` |
| 协作光标与配色 | `s_cursor_position`、`s_player_color`、`c_cursor_positions`、`c_player_colors` |
| 合作录制 | `s_coop_invite`、`s_coop_respond`、`s_coop_pick`、`s_coop_start`、`s_coop_cancel`、`s_coop_leave`、`s_coop_mouse`、`c_coop_request`、`c_coop_request_closed`、`c_coop_room`、`c_coop_begin`、`c_coop_end`、`c_coop_mouse` |
| 提交图与分支 | `s_commits_query`、`s_commit_index`、`s_commit_create`、`s_commit_diff`、`s_commit_head`、`s_commit_selection`、`s_commit_color`、`s_commit_rename`、`s_commit_revert`、`s_commit_squash`、`s_branch_create`、`s_branch_checkout`、`c_commits`、`c_commit_index`、`c_commit_added`、`c_commit_diff`、`c_commit_head`、`c_commit_selections`、`c_commit_color`、`c_commit_renamed`、`c_commit_rejected`、`c_player_commit_positions` |
| 撤销 | `s_undo_sync`、`c_undo_rejected` |
| 录制 | `s_recording_finished`、`s_master_done`、`s_keyframe_edit_focus` |
| 行为日志 | `s_behavior_report`、`s_behavior_query`、`c_behavior_list`、`s_remove_player_logs`、`s_set_operator` |
| 模型删除 | `s_model_delete_request`、`s_model_delete_decision`、`c_model_deleted` |
| 回放合并 | `c_merge_replays` |

协议版本 7 的联机影片粘贴复用 BBS 的影片管理保存请求。服务端检查目标并保存完整副本，再通过原有回调返回创建结果。

## Mixin 分布

共 72 个 mixin 类：服务端 12、客户端 60。1.21.11 副本少一个渲染类。按功能域分组如下。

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
| `FilmRepositoryMixin` | `FilmRepository` | 再次打开影片时直接给出最近收到的副本 |
| `UIUtilityOverlayPanelMixin` | `UIUtilityOverlayPanel` | 工具面板协作状态 |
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
