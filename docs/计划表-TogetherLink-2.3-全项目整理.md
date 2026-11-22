# 计划表：Together Link 2.3 全项目整理（干净整洁 · 去死代码 · 合并同类）

> 状态：**B3/B5/B6/B7/B8 已完成，B1/B2/B4 待执行**（2026-11-23 更新；§5 的 4 个开放项仍有效）。
> 生成日期：2026-11-22
> 输入：本文件「二、实测基线」全部为脚本实测值，脚本在 `.audit/`（`cleanup_scan2.py`、`cleanup_scan3.py`、`cleanup_scan4.py`、`priv.py`、`refs.py`、`reg_check.py`、`json_diff.py`、`verify_static.py`、`i18n_scan.py`），原始数据在 `.audit/cleanup/`。该目录已 gitignore。
> 前序：`docs/计划表-TogetherLink-2.2-项目整理与mixin收敛.md`（P0/P1 已执行，P2 起未动）。2.3 是它的**续篇 + 修正**，不重复 2.2 已完成的项，也不照抄它的数字（2.2 里有 3 处数据已过期 / 1 处幽灵条目，见 §1.3）。

---

## 一、结论先行

1. **项目整体是健康的**：0 个 `TODO/FIXME`，0 个未登记 mixin，0 个"登记了但文件不存在"，mixin 注册表 100% 对齐；`legacy` 注释 19 处全部是**仍在生效的向后兼容分支**，不是死代码。真正要清的是**命名里的修复编号**和**两个上帝类**，不是大扫除。
2. 需要动手的实质问题只有 6 类：
   - **C1 上帝类**：`TogetherClientNetwork` 4718 行 + `TogetherServerNetwork` 4291 行 = 现有非 mixin 代码的 **约 1/3**，且两者内部各塞了 8–12 个内部类型。
   - **C2 修复编号命名**：`fixNN` 字样 **337 处 / 36 个文件**；10 个类名、21 个 handler 名、大量局部注释都带编号（2.2 里写的"29 处"只统计了注释正文，低估了一个数量级）。
   - **C3 未使用的 public static**：**62 个**方法除了自身文件外**零外部调用**（已交叉复核四个 source set）。
   - **C4 小规模重复**：权限门面 `canEdit/canManage/canOperateLocks` 在 5–6 个类里各写一遍；服务端生命周期 `onServerStarted/Stopping/Stopped` 在 4 个类里各写一遍；`fromData` 5 处；哈希/目录工具 3 处。**只有 3 段真正的复制粘贴逻辑块**（其余 46 个相同片段里 40 个是 import 块，不是重构对象）。
   - **C5 死常量/死私有成员**：8 个 `private static final` 常量与 1 个私有方法零引用（`checkStalledDownloads` 实为方法引用，误报，保留）。
   - **C6 文档漂移**：`README.md` / `README_en.md` 版本号仍写 **2.1**；README 指向的 `docs/12111-p5-checkpoint.md` **不存在**；`BBSOP.md` 与 `BBS_FS_术语表.md` 躺在仓库根目录；`docs/` 里 4 份历史文档（优化表 1.7.9 / 2.1、计划表双版本 / 2.2）已无当前价值但占 193 KB。
3. **不建议本轮做**：P4-1 之外的大重构、`mixin` 目录整体搬迁、协议重命名。理由见 §1.4「不做什么」。

### 1.1 与 2.2 计划的关系

2.2 的 P2/P3/P4 未执行，本计划**继承并重排**它们：

| 2.2 阶段 | 2.3 处置 |
|---|---|
| P2（8 组同 target 合并） | 降级为 **B2**，只做 5 组（A/D/F/G/H），B/E 两组因"`@Unique` 字段位置 + 同方法双 HEAD 的 cancellable 语义"风险高，改为"加注释说明 + 不动" |
| P3（改用 BBS 事件） | 降级为 **B4**，只保留 4 条**低风险**替换；`TimelineEvents` / `FilmEditEvents` 两条因需逐行等价性验证，单独立项等排期 |
| P4-1 拆上帝类 | **升级为 B1（第一优先）**，因为它是"干净整洁"的最大单点 |
| P4-2 重命名 fixNN 类 | **升级为 B3**，与 P4-3（handler 改名）合并为一次机械重命名 |
| P4-4 精简注释 | 细化为 **B6**，规则见该节（保留 why，删编号与变更史） |
| P4-5 文档 | **B8** |
| P5 验证矩阵 | **B9**（三目标分条构建 + runClient 冒烟） |

### 1.2 2.3 修正的 2.2 数据

| 2.2 的说法 | 实测 |
|---|---|
| `UICommitGraph.java` 1204 行 | **1471 行** |
| `fixNN` 字样 29 处 | **337 处 / 36 个文件** |
| "`VanillaAccess` / `ClientVanillaAccess` 可替代 `ValueGroupForeignAccessor`" | 这两个类**在本项目里根本不存在**（全 `src/**/*.java` 零命中），该替代方案是无源条目，删除 |
| mixin 注入数 213 | 213（成立，但本次未复测，B 阶段前后各跑一次 `.audit/mixin_map.py` 复核） |

### 1.3 需要先说的一个"不是问题的问题"

`AssetLock#allows` / `ClipLockData#allows` 那段 `switch (mode)` 被扫描器列为"重复代码"。这是 **Java 事实**：switch 只能处理自己类的字段，两个类字段不同（一个 `Map` + `ConcurrentHashMap`，一个 `LinkedHashMap` + `automatic`），**无法用父类消除**。正确处置是在 `AssetLockMode` 上加一个 `boolean allows(Map<UUID,String> whitelist, Map<UUID,String> blacklist, UUID playerId)`，两个类各自调一行——见 B5-1。**不要**为了"消除重复"把两个 lock 类合成一个，它们一个是资产级持久化实体、一个是嵌在影片数据里的剪辑锁，生命周期完全不同。

### 1.4 明确不做什么

- **不动** `mixin` 包的位置与命名空间：72 个类名已被两份 json 登记，动了要同步改 4 份 json 与 build.gradle 的 exclude，收益是"好看"，成本是"可能启动就崩"。
- **不动** 网络协议里的 `_fixNN` 后缀（`s_film_join_request_fix28` 等 4 个通道名）：那是**线协议**，改名等于协议破坏性升级，客户/服务端不同版本会直接连不上。
- **不动** 19 处 `legacy` 注释与其分支：它们是活的兼容路径（协议 <5 / 旧 `_commits` 目录 / 旧扁平权限表）。
- **不新增** 抽象层。本项目是 addon，加一层"通用框架"只会让 mixin 更难读。

---

## 二、实测基线（`2026-11-22`）

### 2.1 规模

| 指标 | 值 |
|---|---|
| java 文件 / 行 | 206 / 44362（`src/main` + `src/client`，含 4 个 version overlay） |
| 包数 | 14 |
| mixin 文件 / 登记条目 | 72 / 72（`bbs-together.mixins.json` 12 + `bbs-together.client.mixins.json` 60；1.21.11 变体 12 + 59） |
| 重复 6 行窗口 | 46（其中 ≈40 是 import 块；真实逻辑重复 3 段） |
| 注释行 | 4022 / 44362（9.1%） |
| `TODO` / `FIXME` | **0** |
| `fixNN` 字样 | **337 处 / 36 文件** |
| 零项目引用的类 | 68（除 4 个 Fabric 入口外**全部是 json 登记的 mixin**，不是死代码） |
| 仅 1 处引用的类 | 36（多为 mixin 的配套 UI/工具，形态合理） |
| 零外部调用的 `public static` | **62**（已跨四个 source set 复核） |
| 零引用的 `private static final` 常量 | 8 |
| i18n 键 | `strings` 371 / `lang` 371，`en_us` 与 `zh_cn` 键集**完全相等**，代码静态键 296 个全部命中 |

### 2.2 最大文件（行数 / 内部类型数）

| 文件 | 行 | 类型 |
|---|---|---|
| `src/client/java/mchorse/bbs_together/network/TogetherClientNetwork.java` | 4718 | 12 |
| `src/main/java/mchorse/bbs_together/network/TogetherServerNetwork.java` | 4291 | 8 |
| `src/client/java/mchorse/bbs_together/ui/commits/UICommitGraph.java` | 1471 | — |
| `src/main/java/mchorse/bbs_together/commits/FilmCommitStore.java` | 1419 | — |
| `src/main/java/mchorse/bbs_together/commits/FilmDiffBuilder.java` | 1125 | — |
| `src/client/java/mchorse/bbs_together/locks/KeyframeLockClient.java` | 1021 | — |
| `src/main/java/mchorse/bbs_together/network/CoopSessionManager.java` | 916 | — |
| `src/main/java/mchorse/bbs_together/locks/ClipLockGuard.java` | 860 | — |
| `src/client/java/mchorse/bbs_together/ui/commits/UICommitInfo.java` | 814 | — |
| `src/client/java/mchorse/bbs_together/mixin/UIFilmPanelMixin.java` | 811 | — |
| `src/client/java/mchorse/bbs_together/network/CoopClient.java` | 806 | — |

> 超过 800 行的 11 个文件里，只有前 2 个（两个 Network 上帝类）属于"必须拆"；其余是**领域对象本身复杂**（提交图布局、diff、关键帧锁判定），拆了反而增加跳转成本。

### 2.3 包与耦合（`from → to`，只列 ≥10 的边）

| 边 | 次数 |
|---|---|
| `mixin → locks` | 45 |
| `mixin → network` | 36 |
| `mixin → bbsop` | 29 |
| `mixin → root` / `network → root` / `root → network` | 24 / 26 / 24 |
| `mixin → ui` / `mixin → ui.commits` | 15 / 10 |
| `ui → locks` / `ui → network` / `ui → behaviors` | 15 / 13 / 11 |
| `ui.commits → commits` / `ui.commits → network` | 11 / 10 |
| `network → locks` / `network → utils` | 14 / 8 |

**唯一的方向性坏味**：`network` / `locks` / `sync` 反向依赖 `mixin` 包（共 5 条边，全部是 `((ValueGroupForeignAccessor) x)` 形式的强制转换，位于 `src/client/java/mchorse/bbs_together/locks/ClipLockClient.java:51,241,246,264,285,302` 与 `src/main/java/mchorse/bbs_together/locks/KeyframeLockData.java:319,329`）。→ B5-4 处理。

---

## 三、任务单

图例：**风险** = 行为回归风险；**面** = 触碰文件数。每项标注「机械改动」（可脚本化、可逐条复跑构建）或「需判断」。

### B1 — 拆两个网络上帝类（第一优先）

**现状**：`TogetherClientNetwork` 4718 行 / 12 个内部类型 / 218 方法 / 112 字段；`TogetherServerNetwork` 4291 行 / 8 / 159 / 154。它们同时承担：通道注册、包编解码、会话状态、限流与队列、上传聚合、业务分发。

**方案**（纯搬移，不改逻辑；每拆一步跑一次构建）：

| 步 | 产出 | 说明 |
|---|---|---|
| B1-1 | `network/Channels.java` | 从 `BBSTogetherFix28.java` 提升全部 `Identifier` 常量，**原样保留 `_fixNN` 后缀**，`BBSTogetherFix28` 改为只做转发（或直接删，见 B3-1） |
| B1-2 | `network/protocol/Hash*.java`、`network/protocol/Sizes.java` | SHA-1 文件摘要循环（客户端/服务端逐字相同，见 C4-3）与统一的包大小/分片常量 |
| B1-3 | `network/handler/*` | 按协议域拆 handler：`film` `clip` `keyframe` `form` `asset` `coop` `behavior` `locks` `commits`。先拆**无状态**的（asset、behavior），再拆带状态的 |
| B1-4 | `network/state/*` | `UploadAggregate`、`DownloadTask`、`AssetManifestCache` 等从上帝类里拔出来 |
| B1-5 | 上帝类瘦身到 ≤800 行 | 只留 `onRegister`/`receive` 分发与共享字段 |

**风险**：中。客户端 470 处、服务端 523 处交叉引用，容易拆出循环依赖。
**纪律**：每次只搬**一个**内部类型；搬之前 `git diff --stat` 应为 0 除目标文件；搬完三个构建全绿再搬下一个。
**不做**：不在这里顺手改逻辑、不改字段可见性、不改包内类名。

### B2 — 同 target 的 mixin 合并（5 组）

| 组 | target | 现状 | 动作 | 风险 |
|---|---|---|---|---|
| A | `UIFilmPanel` | `UIFilmPanelMixin`(17 注入) + `UIFilmPanelCommitsMixin`(3) | 后者并入前者，**保持 handler 声明顺序**（先后即应用顺序，类注释已写明） | 中：3 处 `@Inject(at=INVOKE)` 的 `@At` 目标别被 lambda 编号影响 |
| D | `ValueChangeUndo` | `ValueChangeUndoLockMixin`(2) + `ValueChangeUndoResolveMixin`(1) | 后者并入前者，类名保留 `ValueChangeUndoLockMixin` | 低：三个都是 HEAD，注意 undo/redo/resolveValue 顺序 |
| F | `UIFilmPreview` | `UIFilmPreviewBbsOpMixin`(2) + `UIFilmPreviewNullGuardMixin`(2) | 后者并入前者，**空指针守卫必须仍是第一个执行的** | 低 |
| G | `UIDataDashboardPanel` | `UIDataDashboardPanelCommitsMixin`(4) + `UIFilmPanelSaveSyncMixin`(3) | 合并后**改名为 `UIDataDashboardPanelMixin`**（现名指向错误 target，属误导命名） | 中：`together_periodicSaveInProgress` 与 commits 的 `saveOpen/showTab` 共用同一 panel，注意重入 |
| H | `ModelBlockEntity` | `ModelBlockEntityMixin`(1, `updateForm` TAIL) + `ModelBlockEntityPacketMixin`(1, `toUpdatePacket` HEAD) | 简单合并 | 低 |

**不改**的两组（2.2 曾计划合并，本次判定风险大于收益）：

- **B 组 `UIClips`**：`UIClipsLockMenuMixin` 注入的是 `<init>` TAIL，依赖字段初始化顺序；合并后 `@Unique` 字段位置一错就是 NPE，收益仅"少一个文件"。
- **E 组 `IUIKeyframeGraph`**：两个 mixin 在同一方法上各有 HEAD 注入，合并时**必须**区分 `cancellable` 语义，否则后一个会吞掉前一个的 cancel——这是锁功能的核心路径。改为：两个文件各加一段注释说明"同 target 的另一半在哪、为什么不能合"。

**验收**：合并前后 `.audit/mixin_map.py` 的注入总数一致；三个构建全绿；`runClient` 冒烟打开影片面板 / 剪辑轴 / 关键帧轴 / 仪表盘 / 模型方块面板，日志无 `MixinApplyError`。

### B3 — 命名去编号（机械改动，可脚本化）

#### B3-1 类名（10 个）

| 现名 | 建议名 | 行数 |
|---|---|---|
| `BBSTogetherFix14` | `CameraKeyframeHighlight` | 471 |
| `BBSTogetherFix19` | `RecordingHandoff` | 181 |
| `BBSTogetherFix28Client` | `FilmLeaveSnapshotClient` | 300 |
| `BBSTogetherFix28Server` | `FilmLeaveSnapshotServer` | 364 |
| `BBSTogetherFix33Client` | `ReplayStructureBroadcast` | 133 |
| `BBSTogetherFix45` | `KeyframeShapeIcons`（待确认职责） | 39 |
| `BBSTogetherFix65` | `DefaultKeyframeStyle` | 48 |
| `BBSTogetherFix66Client` | `ClientInitHooks` | 113 |
| `BBSTogetherFix67UndoPath` | `UndoPathNormalizer` | 43 |
| `BBSTogetherFixReplayStructure` | `ReplayStructureRepair` | 476 |
| `BBSTogetherUndoGuard` | 保留（无编号，名字已有语义） | 58 |
| `BBSTogetherFix18` / `Fix22` / `Fix28` | `ReplayMerge` / `IdentifierConstants`→并入 B1-1 / `FilmChannels` | 101 / 50 / 17 |
| `UIFilmControllerRecordingSyncFix19Mixin` | `UIFilmControllerRecordingSyncMixin` | 117 |

> `BBSTogetherFix28.java` 只有 17 行且全是通道常量 → 直接并入 B1-1 的 `network/Channels.java`，不保留转发壳。

#### B3-2 mixin handler 名（21 处 / 13 文件）

`together_fix1615BeforePasteReplay`、`together_fix133ApplyReplayCategory`、`together_fix164MarkSmallReenter`、`together_fix131SmallExitSave`、`together_fix30Appear`、`together_fix28JoinFilm`、`together_fix132SkipRenderWithoutFilm`、`together_fix65TrackNewKeyframe`、`together_fix65ApplyDefaultKeyframeStyle`、`together_skipEmptyKey` 等，改为语义名（`onBeforePasteReplay` / `onApplyReplayCategory` / `onMarkSmallReenter` / `onSmallExitSave` / `onAppear` / `onJoinFilm` / `onSkipRenderWithoutFilm` / `onTrackNewKeyframe` / `onApplyDefaultKeyframeStyle` / `onSkipEmptyKey`）。

- **可安全改**：这些是 `@Inject` 的 handler 方法名，Mixin 不按名字索引；`@Unique` 字段同理。
- **改名后必须全仓 grep**：确认没有字符串形式的反射/日志引用（实测当前 0 处）。
- **不改**：4 个通道 Identifier 的 `_fixNN` 后缀。

#### B3-3 类内注释里的编号（337 处）

规则见 B6。

### B4 — 用官方事件替换注入（只做 4 条低风险）

| 候选 API | 替代目标 | 等价性 | 判定 |
|---|---|---|---|
| Fabric `CommandRegistrationCallback` | `BBSCommandsMixin`（整类 42 行删除） | 高 | **做** |
| `RegisterDashboardPanelsEvent` | `UIDashboardPanelsBbsOpMixin#registerPanel` TAIL | 高（仅保留 `renderBackground` 那一处注入） | **做** |
| `RegisterFrameOverlaysEvent` | `ModelBlockEntityRendererBbsOpMixin` 的叠加部分（1.21.11 已 exclude，1.20.1 保留） | 中高 | **做**（先跑双端实测） |
| Fabric `AttackBlockCallback` + `PlayerBlockBreakEvents.BEFORE` | `ModelBlockBreakGuardMixin` 的 `attackBlock`/`breakBlock` | 中（`updateBlockBreakingProgress` 无等价事件，长按破坏需保留 1 条注入） | **做一半** |

**推迟（需逐行等价性验证，单独排期）**：`TimelineEvents.OVERLAY.render`（依赖 `UIClips`/`UIKeyframes` 私有滚动缩放状态）、`FilmEditEvents.CHANGED`（只在批事务完成时发，中间样本不发，与 `TogetherEditSyncQueue` 语义不符）。

**明确保留的注入**：`ModelBlockPickGuardMixin`（`doItemPick` 无原版事件）、`ValueGroupForeignAccessor`（**无 BBS 替代**，2.2 提到的 `VanillaAccess` 不存在）。

### B5 — 合并重复实现（6 处）— **已完成 2026-11-23**（提交 `70b0077`，锁归属判定整理于 `1402fbd` 之后一并收尾）

> 与计划的偏差：B5-1 没有引入 `source` 接口（等级转成静态纯函数后接口只会多一层）；B5-3 只统一了
> `locks` 两个数据类的编解码签名，`BehaviorEntry` / `PlayerRecord` / `FilmCommit` 的 `fromData`
> 各自绑定不同的 BBS 基类字段，强行改成同一签名没有收益，未动。
>
> 收尾补一处：关键帧锁"哪条记录谁能解除"原先在客户端 `KeyframeLockClient.unlock()` / `KeyframeLockUi.canRelease()`
> 与服务端 `KeyframeLockGuard` 各写一份，且服务端那份按"载荷里还有没有锁"整体放行，与"他人的锁不受影响"矛盾。
> 现统一为 `locks/KeyframeLockData.mayRelease(boolean canManage, UUID playerId)`，服务端 `keepsLocks()` 改为逐条比对：
> 载荷删掉某条记录时，只有该记录的创建者或等级 2 才放行。

| # | 重复 | 现状 | 动作 | 风险 |
|---|---|---|---|---|
| B5-1 | 权限判定 | `canEdit` 5 处、`canManage` 5 处、`canOperateLocks` 6 处：`bbsop/BbsOpClientState.java`、`locks/AssetLockClient.java`、`locks/ClipLockClient.java`、`locks/KeyframeLockClient.java`、`bbsop/BbsOpManager.java`、`locks/AssetLockManager.java` | 新增 `bbsop/BbsOpPermission`（静态纯函数 + 一个 `source` 接口），六处改为委托；等级语义只保留一份 | 中：权限是安全边界，改完必须跑只读账号用例 |
| B5-2 | 服务端生命周期 | `onServerStarted/onServerStopping/onServerStopped` 在 `BbsOpManager`、`BehaviorLogManager`、`AssetLockManager`、`AssetTombstones` 各一套 | 抽 `ServerLifecycle` 接口 + `BBSTogetherMod` 里一个注册循环 | 低 |
| B5-3 | 数据编解码 | `fromData` 5 处：`behavior/BehaviorEntry`、`behaviors/PlayerRecord`、`commits/FilmCommit`、`locks/ClipLockData`、`locks/KeyframeLockData` | **只统一签名**（`static X fromData(BaseType)` / `BaseType toData()`），不强行抽基类；`locks` 两处共享 `LockCodec`（UUID/Map 读写小工具） | 低 |
| B5-4 | `*Accessor` 接口住错包 | `ValueGroupForeignAccessor` 在 `mixin` 包，却被 `locks` / `network` / `sync` 反向 import（5 条边） | 新增 `mchorse.bbs_together.duck` 包，把 `*Accessor` 接口搬过去；mixin 类 implements 它（注意：接口在 mixin json 里**不需要**登记） | 低 |
| B5-5 | 文件工具 | `locks/AssetLockManager` + `locks/AssetTombstones` 各有一套 reload/persist 读写；SHA-1 循环客户端/服务端逐字相同 | 新增 `utils/AtomicJson`（UTF-8 + 原子写 + 读回）与 `utils/FileHashes`（B1-2 的一部分） | 低 |
| B5-6 | `findProfile` / `isOperator` | `src/main/java-1.20/compat/PlayerCompat`、`src/main/java-1.21.11/compat/PlayerCompat`、`behaviors/BehaviorLogManager` **三份** | `BehaviorLogManager` 改为调 `PlayerCompat`，删自己那份 | 低（但 1.20 与 1.21.11 两份 `PlayerCompat` 内容不同，属正常版本 overlay） |

> 不合并：`elementToString`/`renderElementPart`（3 个 UI 列表，各自绘制语义不同）、`openMenu`/`install`（3 个 lock UI，合并要引一层基类，收益 < 成本）、`receive()`（3 个 crusher 是不同压缩策略）。

### B6 — 注释与 javadoc 规范（需判断）— **已完成 2026-11-23**

> 执行结论：B6-1 的 `fixNN` 在 B3 改名后已清零，代码里只剩 9 处线协议通道名（§1.4 明确不动）；
> B6-2 的变更史字样已为 0。本次补的是"计划阶段编号"这一类同源噪声：`/* B1: … */`、`/* P5: … */`、
> `/* ---- B4: … ---- */` 共 18 处（`TogetherClientNetwork`、`TogetherSettings`、
> `AssetEgressBudget`、`BBSTogetherMod`、`TransferLog` 的 `P5:` 前缀）改为描述行为本身；
> 另外把 `FilmWriteGuard` 类注释里"let one path overwrite a film that another path had just
> frozen"的事故叙事改成现状描述。`KeyframeLockClient` 选区说明、`TransferLog` 计数器说明保留。
> 计划与 README 里的阶段编号属于文档，不在本条范围内。

**保留**：为什么这么做、坑在哪、上游行为前提、兼容分支的触发条件。全项目 81 个类 javadoc 里只有 3 个含历史叙事（`locks/KeyframeLockClient.java` 的 296 行选区说明、`network/FilmWriteGuard.java`、`network/TransferLog.java`）——前两个**写得很好**，只是太长，可拆成方法级注释。

**删除/改写**：
1. 注释里的 `fixNN`：改写成问题现象（`/* fix28: ... */` → `/* 离开影片时快照会被重复应用，这里丢弃 stale 批次 */`）。
2. "第 N 版修的 / 见 vX.Y.Z 更新日志"这类**变更史**：`README.md` 的更新日志已经承担这个职责，代码里不留。
3. 被代码自我解释的逐行说明。
4. `@SuppressWarnings` 旁的"临时"字样——若真的临时则加 `TODO`（当前 0 个 `TODO`，不要为了让扫描器好看而引入）。

### B7 — 死代码清理 — **已完成 2026-11-23**（代码提交 `7f0d052`）

| # | 对象 | 数量 | 判定 |
|---|---|---|---|
| B7-1 | 零外部调用的 `public static` | **62** | **先查接线，确认没用再删**（已拍板）。三类：① 纯死（如 `TogetherSettings.getDefaultKeyframeShape`、`shouldApplyDefaultKeyframeColor`、`getDefaultKeyframeColor`；`FilmCommitStore.sameContent`、`isValidBranchName`；`FilmDiffBuilder.matchClips`；`AssetLockManager.hasLockedFilmUnder`；`utils/AssetPaths.isSafeRelative`）→ **删**；② 兼容壳（`BbsOpClientState.setLevel`，注释明写 kept for compatibility）→ **保留并补 `@Deprecated`**；③ 本该被调用的（`ReadOnlyOverlay.ensureShieldAttached`、`CoopClient.openRoomScreen`、`TogetherClientNetwork.sendAssetUploadWithRetry` 等）→ **先查是不是接线断了**，是 bug 就修（单独提交 + 单独跑 B9），确认无用再删。62 条逐条结论记在附录 B 表格里 |
| B7-2 | 零引用常量 | 8 | 删：`BBSTogetherFix19.RECORDING_SAVE_SUPPRESS_MS`、`BBSTogetherFix28Client.CLOSE_SUPPRESS_MS` / `SMALL_REENTER_APPEAR_SKIP_MS`、`BBSTogetherFix33Client.BACKUP_SLOTS`、`BBSTogetherFix28Server.RECORDING_BASELINE_DEDUP_MS`、`TogetherSourcePack.INTERNAL_PREFIX`、`TogetherServerNetwork.ASSET_QUEUE_MAX` / `UPLOAD_AGGREGATE_WINDOW_MS`（后者两个若是"预留参数"，改成真用或删） |
| B7-3 | 私有方法零引用 | 1 真死 | 逐个复核 `priv.py` 的 95 条告警：绝大多数是 `@Inject` handler（Mixin 反射调用，**不是死代码**）。已知真死：`UIFilmCommitsView.layouts`（待复核）、`TogetherCommands.canUseBbsOp`（待复核） |
| B7-4 | 未使用 import | 3 | `mixin/UIFilmPanelCommitsMixin.java:14`（`UIDockLayout`）、`locks/ClipLockGuard.java:18`（`HashMap`）、`locks/KeyframeLockGuard.java:22`（`Collections`） |
| B7-5 | 类内残留 | 0 | 68 个"零引用类"里除 4 个 Fabric 入口外全是 json 登记的 mixin → **不是死代码**，不动 |

> **所有删除必须在提交信息里写明原因与替代路径**（沿用 2.2 的规则）。

**完成记录（2026-11-23）**：

- **B7-1**：63 条声明（59 个方法名）逐条追过调用方——**0 条真断线**，无功能修复；删除 5 个纯死方法
  （`CameraKeyframeSync.isReplayEditorType` / `isCameraKeyframeEditorType` / `shouldUseClipRenderer` /
  `currentEditorType`、`ReplayStructureRecovery.getMaxStructureReplays`）与 2 个零调用
  String-domain 重载（`ReadOnlyOverlay`），46 条收窄为 `private static`。逐条结论见**附录 B**。
- **B7-2**：8 个常量全部落地——6 个删除（`RecordingSyncGate.RECORDING_SAVE_SUPPRESS_MS`、
  `FilmSnapshotClient.CLOSE_SUPPRESS_MS` / `SMALL_REENTER_APPEAR_SKIP_MS`、`ReplayBackupSlots.BACKUP_SLOTS`、
  `FilmSnapshotServer.RECORDING_BASELINE_DEDUP_MS`、`TogetherSourcePack.INTERNAL_PREFIX`）；
  `TogetherServerNetwork.ASSET_QUEUE_MAX` / `UPLOAD_AGGREGATE_WINDOW_MS` 改为真用，替代 :1552 的 `4096`
  与 :3030 的 `3000L` 魔法数。
- **B7-3**：`priv.py` 的 95 条告警复核完毕，**0 真死**——全部是 `@Inject` handler 或 `::` 方法引用
  （`UIFilmCommitsView.layouts` 由 :49 `onChange(this::layouts)` 引用、
  `TogetherCommands.canUseBbsOp` 由 :150 `requires(TogetherCommands::canUseBbsOp)` 引用）。
- **B7-4**：3 个未使用 import 删除（`mixin/UIFilmPanelCommitsMixin.java:14`、`network/TogetherServerNetwork.java:7`
  与 :15）；计划表原文列的 `locks/ClipLockGuard.java:18`、`locks/KeyframeLockGuard.java:22` 此前已清理。
- **B7-5**：68 个零引用类确认为 mixin json 登记项与 Fabric 入口，未动。
- 验证：`build` / `build1204` / `build12111` 三条命令分别执行，各自 `BUILD SUCCESSFUL`。

### B8 — 文档与仓库卫生 — **已完成 2026-11-23**（提交 `a400ccf`、`5672da1`）

| # | 对象 | 动作 |
|---|---|---|
| B8-1 | `README.md` / `README_en.md` 写「当前版本：**2.1**」、安装 jar 名 `together-link-2.1-*` | 同步到实际版本号；**中英双语逐节对齐维护完整更新日志**（已拍板），发版时两份必须同批提交 |
| B8-2 | README 第 201 行指向 `docs/12111-p5-checkpoint.md` | **该文件不存在** → 要么补写，要么删链接 |
| B8-3 | README「代码结构」表 | 补 `commits` / `sync` / `behavior` / `compat` / `duck`（B5-4 后新增） |
| B8-4 | `BBSOP.md`（38 行，权限表，未跟踪） | 合并进 README「权限等级」一节（内容重复度 > 80%），删除根目录文件 |
| B8-5 | `BBS_FS_术语表.md`（260 行） | 移入 `docs/术语表.md` 并在 README 链接 |
| B8-6 | `docs/优化表-TogetherLink-1.7.9.md`、`docs/优化表-TogetherLink-2.1-*.md`、`docs/计划表-1.20.1与1.20.4双版本.md`、`docs/计划表-TogetherLink-2.2-*.md` | **直接 `git rm`**（已拍板不归档）；删前在 git 提交信息里写明文件清单，历史记录留在 git 历史 |
| B8-7 | 新建 `docs/架构-TogetherLink.md` | 模块地图 + 协议通道表（含 `_fixNN` 后缀说明）+ mixin 清单（按功能域）+ 「为什么这里是 mixin」决策表 |
| B8-8 | `scripts/` 只有 `gen_vanilla_lang.py` | 把 `.audit/` 里 `mixin_vs_bbs.py`、`version_matrix.py`、`reg_check.py`、`i18n_scan.py` 提升为 `scripts/audit/`（改 BBS 版本时必跑），其余 `.audit/` 脚本随目录清理 |
| B8-9 | 当前工作区有 4 个未提交的 lang JSON 改动（`edit_lock_clips` 文案 "Lock clips when editing" → "Lock clips while editing"） | 属正常文案调整，B1 开始前先单独提交，避免与重构混在一个 diff 里 |
| B8-10 | `.gitignore` 已覆盖 `.audit/`、`build*/`、`run*/`、`dist/*.jar` | 校验通过，无需改 |
| B8-11 | 发版检查项：中英双语更新日志同批提交 | 写进 README 贡献/发版一节（已拍板：双语维护完整，不降级为英文概览） |

**完成记录（2026-11-23）**：

- **B8-1**：核对 `README.md` / `README_en.md`，版本号与 jar 名此前已同步到 2.1.1（`92dc4a7` 发版），
  本轮补的是构建表——1.20.4 的 `-Pmcver=1.20.4` 单行换成 `build1204` / `runClient1204` /
  `runServer1204` 三行，并注明 `build` / `build1204` / `build12111` **必须分三条命令**执行；
  新增「发版检查」一节（5 项，含双语更新日志同批提交 = B8-11）。
- **B8-2**：计划表写的 `docs/12111-p5-checkpoint.md` 链接已不在 README 里；实际待修的是 1.21.11
  说明段的「测试记录」链接指向要删的 `docs/计划表-1.20.1与1.20.4双版本.md`（`README.md:202`、
  `README_en.md:200`），已改指本计划表。
- **B8-3**：代码结构表补 `compat`（main / client）、`src/*/java-1.20` 与 `java-1.21.11` 版本覆盖层、
  `resources-1.21.11` 的 mixin 配置，表后加术语表与架构文档链接。
- **B8-4**：`BBSOP.md` 的 31 行能力矩阵（外加两条补充说明）并入 README 权限一节的中英两份，
  根目录文件删除（`git rm`）。
- **B8-5**：`BBS_FS_术语表.md` → `docs/术语表.md`（213 行，内容未改），README 双语已链接。
- **B8-6**：四份历史文档 `git rm`（`5672da1`，提交信息逐个列出文件名）：1.7.9 优化表、2.1 资产同步
  优化表、1.20.1/1.20.4 双版本计划表、2.2 项目整理计划表。
- **B8-7**：新建 `docs/架构-TogetherLink.md`：模块地图（服务端 / 客户端 / 资源）、105 个协议通道分
  16 个域列表与 `_fixNN` 后缀约定、72 个 mixin 按功能域的 7 张表、「为什么这里是 mixin」决策表。
- **B8-8**：`.audit/` 的四个审计脚本提升为 `scripts/audit/`，并修正到可长期使用：按版本覆盖层选择
  对应 BBS 源码树（`java-1.21.11` 的 mixin 对 1.21.11 源码）、`<init>`/`<clinit>` 视为存在、
  报告统一写 `build/audit/`。四个脚本本轮全部 rc=0：`mixin_vs_bbs` 74 项 / OK 72 / VANILLA 2、
  `reg_check` 磁盘 72 / 登记 72、`version_matrix` 全列 `yes`、`i18n_scan` strings 373/373 与
  lang 373/373 键集一致。
- **B8-9**：4 个 lang JSON 文案改动早前已在 `f0ec3c5` 单独提交，本轮无残留。
- **B8-10**：`.gitignore` 已覆盖 `.audit/`、`build*/`、`run*/`、`dist/*.jar`，仅校验，未改。
- 验证：`build` / `build1204` / `build12111` 三条命令分别执行，各自 `BUILD SUCCESSFUL`。

### B9 — 验证矩阵（每个 B 段结束都跑）

| 用例 | 判定 |
|---|---|
| `.\gradlew.bat build`、`.\gradlew.bat build1204`、`.\gradlew.bat build12111`（**必须分三条命令**，串在一条会报 included build 路径冲突） | 三条各自 `BUILD SUCCESSFUL` |
| `runClient` 冒烟 | 无 `MixinApplyError`；打开影片面板 / 剪辑轴 / 关键帧轴 / 仪表盘 / 模型方块面板 / 表单列表 |
| 双开：只读账号 | 只读账号看不到可写菜单 |
| 双开：关键帧锁 / 剪辑锁 / 撤销 | 锁内不可写、撤销不能绕过 |
| 双开：资产同步 + 超大模型 | 角标与提示正常 |
| 双开：合作录制 | 邀请 → 选人 → 录制 → 合并全链路 |
| `checkLangCopy` | `lang/` 与 `assets/strings/` 键集一致（i18n 实测已一致，改键后必跑） |

---

## 四、顺序与工作量

| 段 | 内容 | 面 | 风险 | 是否阻塞后续 |
|---|---|---|---|---|
| **B0** | B8-9 单独提交现有 lang 改动；建 `docs/` 目录结构 | 5 文件 | 无 | — |
| **B3+B7** | 机械重命名 + 死代码删除 + import 清理（一趟做完，避免改名与删除互相干扰） | ~45 文件 | 低 | 阻塞 B1/B2（先改名再拆类，diff 才可读） |
| **B5** | 重复实现合并（1→4 顺序：`BbsOpPermission` → `ServerLifecycle` → `duck` 包 → 编解码） | ~20 文件 | 中（权限） | — |
| **B1** | 拆两个上帝类（分 5 步，每步一构建） | ~10 新文件 | 中 | 阻塞 B4（handler 拆分后事件替换更清晰） |
| **B2** | mixin 合并 5 组 | 10 文件 | 中 | — |
| **B4** | 事件替换 4 条 | 6 文件 | 中 | — |
| **B6** | 注释改写（与 B3 同一趟更省事，可合并执行） | 36 文件 | 低 | — |
| **B8** | 文档 | 8 文件 | 无 | 最后做，反映实际结构 |

**建议执行顺序**：`B0 → B3/B6/B7（一趟机械改动）→ B5 → B1 → B2 → B4 → B8`。

**预期数字**（目标，不作为考核指标）：

| 指标 | 制定时 | 目标 | 2.3 实测（2026-11-23） |
|---|---|---|---|
| 最大单文件 | 4718 行 | ≤ 900 行 | 4871 行（B1 后收缩） |
| `fixNN` 字样 | 337 | 只剩协议通道常量 | 9 处，全部是协议通道常量名（`FilmChannels` 6、`ReplayStructureRecovery` 2 + `TogetherServerNetwork` 1 处同名） |
| `fixNN` 命名的类 | 14 | 0 | **0**（B3 已达成） |
| 零外部调用的 `public static` | 62 | ≤ 5 | **0**（B7；另 2 条接线修复后保留 public） |
| 零引用私有常量 | 8 | 0 | **0**（B7） |
| 未使用 import | 3 | 0 | **0**（B7） |
| mixin 文件 | 72 | 67 | 74（按 `src` 下所有 mixin 包内文件计；B2 后收缩） |

---

## 五、已拍板（2026-11-22）

| # | 原问题 | 决定 | 对计划的影响 |
|---|---|---|---|
| 1 | B7-1 第三类"本该被调用却没被调用"的方法怎么处理 | **先查接线，确认没用再删** | B7-1 增为"查一次接线"的独立小步，排在 B3/B7 段内、删之前；每条要在附录 B 表格里留结论（修接线 / 删 / 保留） |
| 2 | B1 拆上帝类本轮做吗 | **本轮做** | B1 保留在主线，仍是第一优先；执行时严格"一次一个内部类型 + 每次三构建"，避免与其它段混在一个提交 |
| 3 | `README_en.md` 更新日志 | **维护完整**（与中文对齐） | B8-1 扩为"中英双语逐节对齐"，新增 B8-11：发版时双语更新日志必须同批提交 |
| 4 | `docs/` 4 份历史文档（193 KB） | **直接删**（不归档） | B8-6 由"移入 archive"改为 `git rm`；删前在 2.3 计划表「变更记录」里留一行"历史文档已删，见 git 历史" |

> 由此产生的执行约束：
> 1. **B7-1 先查接线**：62 个方法逐条追调用方（含 mixin 反射、事件注册、方法引用、`instanceof` 后的接口调用），结论写进附录 B 的「处置」列——`修接线` / `删` / `保留(@Deprecated)`。
> 2. 查出真断线的属**功能修复**，单独一个提交、单独跑一次 B9 矩阵，**不混进重构提交**。
> 3. **B1 本轮做**，但严格「一次只搬一个内部类型 + 搬完三构建」；B1 的每个提交必须自成可构建状态。
> 4. **README 中英双语更新日志维护完整**：发版时 `README.md` 与 `README_en.md` 的更新日志同批提交，新增 B8-11 列为发版检查项。
> 5. **docs/ 4 份历史文档直接 `git rm`**，删除动作单独一个提交（只删文档，不夹带代码），提交信息里列全文件名。

---

## 附录 A：B3-1 类名映射的命名依据

| 现名 | 依据 |
|---|---|
| `Fix14` → `CameraKeyframeHighlight` | 类内 55 处 `fixNN` 中绝大多数围绕相机关键帧的"高亮/光标同步" |
| `Fix19` → `RecordingHandoff` | 与 `Fix19Mixin` 共同负责录制开始/停止时的保存抑制与交接 |
| `Fix28Client/Server` → `FilmLeaveSnapshotClient/Server` | 处理 `s_film_leave_snapshot_fix30` 等"离开影片时的快照" |
| `Fix33Client` → `ReplayStructureBroadcast` | 只做 `broadcastReplayStructureChanged` |
| `Fix65` → `DefaultKeyframeStyle` | 新关键帧的默认形状/颜色 |
| `Fix66Client` → `ClientInitHooks` | 被 `BBSClientInitMixin` 调用 |
| `Fix67UndoPath` → `UndoPathNormalizer` | 撤销包路径分段解析 |
| `FixReplayStructure` → `ReplayStructureRepair` | 回放结构损坏时的重建 |
| `Fix18` → `ReplayMerge` | `mergeReplayKeyframes` / `mergeActions` / `mergeFormProperties` |

## 附录 B：B7-1 的零外部调用 public static 处置结果（63 条声明 / 59 个方法名）

口径说明：本节原按旧类名分组列出「62 个」方法，各分组数字相加实为 59；而改动前快照
`.audit/cleanup/unused_public_static.txt` 逐行统计是 **63 行声明**——`cameraKeyframeEditorType`、
`createClickThrough`、`ensureShieldAttached`、`sendRespond` 各有一组重载，去重后为 59 个方法名。
下表以 63 行声明逐条为准，「处置」列即 §5 执行约束 1 要求的结论。

| 文件 | 方法 | 处置 | 结论 |
|---|---|---|---|
| CameraKeyframeSync.java | `isReplayEditorType` | 删 | 零调用 → 已删（`21fd7bb`） |
| CameraKeyframeSync.java | `isCameraKeyframeEditorType` | 删 | 零调用 → 已删（`21fd7bb`） |
| CameraKeyframeSync.java | `legacyEditorType` | 删 | 零调用 → 已删（`21fd7bb`） |
| CameraKeyframeSync.java | `cameraKeyframeEditorType` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| CameraKeyframeSync.java | `cameraKeyframeEditorType` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| CameraKeyframeSync.java | `clearCameraKeyframeHighlights` | 删 | 零调用 → 已删（`21fd7bb`） |
| CameraKeyframeSync.java | `tickRowFromKeyframes` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| FilmSnapshotClient.java | `sendFilmLeaveSnapshot` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| FilmSnapshotClient.java | `sendFilmStructureSnapshot` | 删 | 零调用 → 已删（`21fd7bb`） |
| FilmSnapshotClient.java | `sendCachedFilmLeaveSnapshot` | 删 | 零调用 → 已删（`21fd7bb`） |
| FilmSnapshotClient.java | `markCloseSaveBroadcastSuppressed` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ReplayBackupSlots.java | `broadcastReplayStructureChanged` | 删 | 零调用 → 已删（`21fd7bb`） |
| DefaultKeyframeStyle.java | `applyDefaults` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ReplayStructureRecovery.java | `registerServerReceiver` | 删 | 随 `e840192` 重写 `ReplayStructureRecovery` 并入 network 层 → 已删 |
| ReplayStructureRecovery.java | `resetServer` | 删 | 随 `e840192` 重写 `ReplayStructureRecovery` 并入 network 层 → 已删 |
| bbsop/BbsOpClientState.java | `setLevel` | 删 | 原计划按兼容壳保留；实测无调用方也无兼容需求 → 已删（`21fd7bb`） |
| bbsop/ReadOnlyOverlay.java | `createClickThrough` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| bbsop/ReadOnlyOverlay.java | `createClickThrough` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| bbsop/ReadOnlyOverlay.java | `ensureShieldAttached` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| bbsop/ReadOnlyOverlay.java | `ensureShieldAttached` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| locks/KeyframeLockClient.java | `fail` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| locks/KeyframeLockClient.java | `lockedKey` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/CoopClient.java | `sendRespond` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/CoopClient.java | `sendRespond` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/CoopClient.java | `sendLeave` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/CoopClient.java | `openRoomScreen` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/CoopClient.java | `closeRoomScreen` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/CoopClient.java | `tryOpenPendingRoom` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `sendReplaySwap` | 删 | 零调用 → 已删（`21fd7bb`） |
| network/TogetherClientNetwork.java | `clientMaxAssetBytes` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `ensureOversizedPlaceholder` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `sendAssetUploadSliced` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `sendAssetUploadWithRetry` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `purgeStaleTransferTemps` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `sendFilmInventory` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `sendMasterRecordingDone` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherClientNetwork.java | `isReplayFormLocked` | 删 | 零调用 → 已删（`21fd7bb`） |
| network/TogetherClientNetwork.java | `sendCommitColor` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| sync/AssetSyncTracker.java | `getFinishedAt` | 删 | 零调用 → 已删（`21fd7bb`） |
| sync/AssetSyncTracker.java | `findByDocumentKey` | 删 | 零调用 → 已删（`21fd7bb`） |
| sync/FormCategorySync.java | `directory` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| sync/OversizedAssets.java | `humanSize` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ui/BehaviorSort.java | `sortKey` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ui/UIBehaviorList.java | `occurrenceCount` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ReplayMerge.java | `mergeReplayKeyframes` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ReplayMerge.java | `mergeFormProperties` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| ReplayMerge.java | `mergeActions` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| TogetherSettings.java | `getDefaultKeyframeShape` | 修接线 | 接线已由 `913db63` 修好（外部调用 1 处）→ 保持 public |
| TogetherSettings.java | `shouldApplyDefaultKeyframeColor` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| TogetherSettings.java | `getDefaultKeyframeColor` | 修接线 | 接线已由 `913db63` 修好（外部调用 1 处）→ 保持 public |
| commits/FilmCommitStore.java | `sameContent` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| commits/FilmCommitStore.java | `isValidBranchName` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| commits/FilmDiffBuilder.java | `matchClips` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| locks/AssetLockManager.java | `hasLockedFilmUnder` | 删 | 零调用 → 已删（`21fd7bb`） |
| network/TogetherServerNetwork.java | `maxAssetBytes` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `syncMaxBytes` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `sendFilmBranchState` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `markBranchStateDelivered` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `broadcastReplayFormLocks` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `denyLockedFilm` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `sweepUploadAggregates` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| network/TogetherServerNetwork.java | `broadcastAssetLocks` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |
| utils/AssetPaths.java | `isSafeRelative` | 私有化 | 仅本文件调用 → 改 private（`7f0d052`） |

补充说明：

- `ReadOnlyOverlay` 的两个 **String-domain 重载**（`ensureShieldsAttached(..., String, ...)`、
  `ensureShieldAttached(..., int, String, ...)`）无任何调用方，已在 `7f0d052` 删除；表内同名的
  `BooleanSupplier` 版本保留为 private，目前仍由 `mixin/UIModelBlockPanelBbsOpMixin`（屏蔽区）与
  `mixin/UIReplayPropertiesPanelBbsOpMixin` / `UIReplaysListPanelBbsOpMixin`（`ensureAttached`）使用。
- `registerServerReceiver` / `resetServer` 的删除归到 `e840192`：该提交整体重写了
  `ReplayStructureRecovery`（-478/+282 行），把服务端接收与重置并入 `network` 层的通道注册。
- 三个「疑似断线」全部查实为**内部 helper、接线完好**，没有真断线，因此本轮 B7 不含功能修复：
  `ReadOnlyOverlay.createClickThrough`（`ensureAttached` 调用）、
  `CoopClient.openRoomScreen`（`handleRoom` :388 与 :554 调用）、
  `TogetherClientNetwork.sendAssetUploadWithRetry`（上传线程 :1694 调用）。
- 结果：零外部 `public static` 62 → **0**（`TogetherSettings.getDefaultKeyframeShape` /
  `getDefaultKeyframeColor` 不再计入——`913db63` 后各有 1 处外部调用）。

## 附录 C：变更记录

| 日期 | 段 | 动作 |
|---|---|---|
| 2026-11-23 | B3 | 去掉 `fixNN` 命名（`21e4d7f`）；`fixNN` 命名的类 14 → 0 |
| 2026-11-23 | B5 | 权限、生命周期与锁判定统一入口（`70b0077`，锁归属判定收尾 `1402fbd`） |
| 2026-11-23 | B6 | 注释与 javadoc 规范（`ff0685a` 日志统一到 slf4j 同批） |
| 2026-11-23 | B7 | 收窄内部方法可见性、删死代码/常量/未用 import（`7f0d052`）；零引用私有常量 8 → 0、未用 import 3 → 0 |
| 2026-11-23 | B7 | 本附录 B 落地：63 条零外部 public static 逐条给定处置 |
| 2026-11-23 | B8 | 架构文档 + 审计脚本 + README 双语对齐 + 权限矩阵并入 + 术语表移位（`a400ccf`）；审计脚本 4 项全绿 |
| 2026-11-23 | B8 | 四份历史文档直接 `git rm`（`5672da1`），原文留在 git 历史；B8 全部完成 |
