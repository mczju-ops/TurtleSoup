# TurtleSoup 实现与验证记录

- 依据：[策划 v0.3](design.md)；[协作约定](../AGENTS.md)
- 目标：Paper 26.2（POM 为 `26.2.build.135-stable`）、MCZJUGameCore 1.7.0、MCZJUItemCreator 1.1.0、Java 25
- 最后更新：2026-12-22

## 已落地范围

1. Maven／Paper 骨架、`plugin.yml`、`provided` 依赖、Java 25 与 Maven 3.9 强制检查；唯一
   `turtlesoup_game` 游戏与 `TurtleSoupRoom`（`timeLimitMinutes`，默认 10，5–20）。
2. 26.2 知识快照生成器、版本化快照、SHA-256 摘要与运行时门禁。输入、来源与手动规则层见
   [tools/knowledge/README.md](../tools/knowledge/README.md)。
3. 纯规则核心：难度投票／注入随机源平票、均匀抽题、1–20 席位、离线保留、主动认输移除、
   截止点前后竞争、正确猜测原子锁定唯一胜者、超时全员负、单／多人动态语境计数、完整公开
   记录与提交时名字快照、题目求值与渲染。
4. MGC 接入：全员已投后 5 秒倒计时（加入／改票／离开重算）、未上传规则书时禁止开局、开局
   冻结难度和谜底、中途加入 `MidGameJoinable`、`AutoReconnect`、`DISCONNECT`／
   `COMMAND_QUIT`／`JOIN_FAIL` 三分处理、MGC 主线程定时与结果事件。
5. ItemCreator 1.1.0 YAML；启动时解析并核验 7 个模板，0–4、8 号 PDC、8 号屏障 `itemModel`、
   3 号每份副本填动态成书页、5 号原版牛奶桶模板。快捷物品保护、牛奶饮用与空桶再替换、右键
   方块／实体／空气、丢出／容器／合成／铁砧／燃料等拦截。
6. 6×9 题树（四边控制与装饰，不出现选项；≤8 疏排 2×4、≥9 密排 4×7、28/页；精确 8 疏排）、
   路径／返回／清空／分页／层内正则搜索／计时与计数底栏。
7. 猜测／原料搜索菜单、异步 Java 正则检索（64 字符、500ms 预算、请求编号与回主线程复核）、
   确认猜测／原料后才提交、公开记录分页、规则书上传／状态／清除、别名增删查与持久化。

## 自动化检查（本机实际执行）

工作目录：`E:\Intellij_Idea\plugins\TurtleSoup`，JDK 25（`E:\MCpaper\_jdk25`）。

```powershell
mvn -B test
mvn -B -DskipTests package
```

结果（2026-12-22 第三轮调整后，最终）：**40 tests, 0 failures, 0 errors, BUILD SUCCESS**；测试项：

- `KnowledgeSnapshotTest`（15）：内置快照哈希／版本／难度池、生存池边界（基岩、紫水晶母岩
  在内；调试棒、命令方块、屏障、生成蛋等在外）、特性部分语义与容器／燃料一致性、植物边界、
  十六色与近似玻璃、地点（蜜脾—试炼密室回归）、反向配方标签与直接关系、拆分后的加速／
  掉落本体采集事实与按类合并的 6／8 项工具类、版本先于／在／晚于比较、全部题树节点与叶子
  图标存在且可解析、版本族不泄漏未来版本、全部 224 个原版物品标签类别（含带 `/` 的
  `enchantable/weapon`）、空手图标为 barrier 且文案无陶罐、「常用类别」分支名、
  「能被玩家使用」不是仅放置（涂蜡铜格栅/泥土/木板/睡莲/蛙卵/告示牌为否，苹果/雪球/胸甲/
  望远镜/斧/船/指南针为是）。
- `RoundSessionTest`（15）：无回合串行提交与唯一胜者、动态语境、截止点先结算与离线席、
  全员离线保活、认输／清空中止、管理中止不造结果、名字快照、数值／原料／属性／采集题、
  无效输入不计数、失败入场回滚、20 席满员时离线保留席仍占容量、重复可见问题拒绝且不计数／
  不入历史（同一文本经两个不同羊毛类别叶子也算重复）、每席 5 秒冷却与关闭冷却的入参、
  提问与猜测共享同一冷却（提问后立即猜测被拒，猜测后立即提问被拒）。
- `DifficultyVoteTest`（4）、`TurtleSoupPlayerDataTest`（1）、`ItemSearchServiceTest`（3）、
  `QuestionTreeLayoutTest`（2）。
- 知识生成器门禁：1434 个生存可遇见物品（注册表 1537 个物品），难度池均非空；389 个布尔
  谓词全量覆盖，`unresolved=0`；当前快照 523 个叶子（布尔 263、版本 72、采集 14 等），
  248 个类别（常用 13、创造栏 11、原版标签 224），内容哈希
  `e854ae1ff90a89aff18770c025f2680c173674fd342602d0b99cdc79375e3c44`，
  文件 SHA-256 `2b46a9c88eb3a848ffbb0735d71944ed3e7f64432d6eb6fc23b32529170b8ee9`。

第一轮实机调整（2026-12-22，见 `docs/design.md` 顶部）已同步到代码、快照生成器与上述测试：

- 问答记录容器与快捷物品书只叫「问答记录」，记录条目只显示内容、最后一级叶图标与回答；
  图标由 ItemCreator 生成（CLOCK + `itemModel`），问题条目取该叶图标，猜测条目取所猜物品图标。
- 题树容器标题「提问」；全部唯一图标（叶子与分支）都有代表物品，启动时一次批量
  `parseYamlToItems` 生成钟基底模板（第一轮 211/211；第二轮随全部标签加入为 303/303）；
  矿石→金矿石、26.2→硫磺等均实际可见。
- 原料搜索（「选择原料」）槽位 45 补「返回上一级」；点击回到来源题树当前层（保留草稿），
  题树自身返回按钮随后可继续回到根，两步均不计提交。
- 「工具采集」拆成「由什么工具加速挖掘」（剑／镐／铲／斧／锄／剪刀，6 项）与
  「由什么工具采集」（再加精准采集工具、空手，8 项）。生成器依据 26.2 战利品表
  与工具规则计算掉落本体：石头被镐加速但只有精准采集掉石头本体、锄加速树叶但掉落本体为否、
  剪刀或精准采集为是、空手可获泥土等方块本体；旧的 38 个具体材质工具分支已移除。
- 「难度选择」文案（自动 Dialog 实际抓到「难度选择」且不含「难度投票」）；命令保留
  `/turtlesoup vote`，新增 `/turtlesoup difficulty`（及 `难度`）与 `admin action-cooldown on|off`
  （别名 `guess-assist`）。
- 版本题改为每个版本族下的「先于／在／晚于 X 被加入」三层；实测 26.2 节点图标为硫磺、
  三个关系选项分别为回收指南针／硫磺／望远镜，提交「在 26.2 被加入」进入记录与回答。
- 第一轮的“猜测独占冷却／不广播”已经被第二轮的共享冷却和始终广播取代，见下节；
  重复问题与换大盏的结果保持。
- 重复问题：同一路径再次提交「矿石」类别问题后，聊天中该问题仍只有 1 条（未再回答／未计数）；
  客户端日志不记录 actionbar 文本，actionbar 的肉眼验收仍属真实客户端人工项。
- 4 号「换大盏」后 5 号实际变 MilkBucket（音效调用已接入 `ENTITY_COW_MILK`，但 MCC 无音频
  通道，未作听感验收）。

实机证据：`build/live-round1.log`、`build/live-round1b.log`、`build/live-round1-evidence2/`、
`build/live-round1-evidence3/`；服务端日志 `build/paper-live/stdout-round1.log`。实机用一次性
Paper 26.2 副本与 MCC 20260929-519；新 jar 需同时覆盖 `build/paper-live/plugins/` 根下实际被加载的
`TurtleSoup-0.1.0-SNAPSHOT.jar`（不是只看子目录中的同名副本）。

### 第二轮实机调整（2026-12-22）

实机日志：`build/live-round2.log`、`build/live-round2-evidence/`、`build/paper-live/stdout-round2.log`。

- 启动：快照 sha `0a310b06…` 载入成功；ItemCreator 外部 YAML 成功解析 7 个快捷物品 + 303 个
  菜单图标模板，TurtleSoup 报告 `已生成 303/303 个 ItemCreator 菜单图标模板`，无异常。
- ItemCreator `useCooldown` 实际写入 0/1 号快捷物品（MCC 读取 NBT）：两者都是
  `minecraft:use_cooldown = {Seconds: 5, HasCooldownGroup: true, CooldownGroup: "turtlesoup:action"}`；
  启动门禁校验两端同组同秒。
- 共享冷却：提交「矿石」问题后聊天仍出现 `#1 AliceTest：它属于「矿石」类别吗？ → 不是`，
  题树随即关闭；立刻点 0 号道具不打开，等 5.2 秒后可正常打开。随后提交猜测「沉重核心」，
  **自己与其他玩家**聊天栏都收到 `猜 沉重核心 → 不是`；猜测界面关闭；冷却中点击 0 号与
  1 号道具均不打开。RCON `turtlesoup admin action-cooldown off` 后立刻点击 0 号可打开
  （遮罩/限制清除），执行 `on` 恢复。
- 类别树线上读取：「常用类别」「创造模式物品栏」「原版标签」三组；点进「原版标签」
  第一页出现 28 个 Clock 选项（另有 1 个底栏 Clock 状态物），证实 224 个标签已接入分页。
- `空手` 叶子已无陶罐文案、图标模型为 barrier（快照断言）；未单独实机点开该叶子。

### 第三轮调整（2026-12-22，音效与「被使用」修复；用户要求不再冒烟）

- 代码层新增音效（本轮按用户要求只编译/单元测试后部署，未启动 MCC 实机监听）：
  - 提问/搜索菜单打开与按钮点击播 `minecraft:ui.button.click`（含 Dialog 确认/取消按钮）；
    题树选项 Lore 已移除 `ID: ...`；打开问答记录播 `minecraft:entity.villager.work_librarian`。
  - 回答「是」：`entity.arrow.hitplayer` + `entity.villager.yes`；回答「不是」：
    `entity.villager.no` + 在 0、2 tick 各一次 `block.note_block.didgeridoo`；
    「无法回答」未指定音效，暂不播放。
  - 猜对：`entity.player.levelup`，20 tick 后 Title「获胜者：…／答案是 …」，吉他
    `block.note_block.guitar` 按 B4 A4 #F4 #C5 B4 A4 #F4 E4 #C4 B3 A3 #F3 A3 B3 C4 #C4 E4 F4 #F4
    演奏，间隔从 2 tick 起每两个音 +1 tick（2,2,3,3,4,4…）；
    猜错：`block.note_block.trumpet` F4 E4 #D4 D4，间隔 10 tick（0/10/20/30 tick）。
    音效/Title 只发当前局在线席位；延迟任务在局结束后不泄漏到其他局（胜利演出除外，演出捕获
    结算时在线席位 UUID 并在 1 秒后仅对仍在线者显示）。
  - 另对导航菜单的分页点击和离开确认等共用 Dialog 按钮也复用 `ui.button.click`。
- 「能被玩家使用」修复：`VanillaProbe.itemUseOverrides` 原先的 `declaresMethod` 沿继承链走到
  `Item`，命中所有物品默认的 `Item.use`/`Item.useOn`，并把 `BlockItem.useOn` 的普通放置变体
  当作使用，导致 1434 个入池物全部 `action.use=true`（所以涂蜡铜格栅也显示“是”）。现在只统计
  `Item`/`BlockItem` 以下的真实行为重写，且 BlockItem 的 placement-only 变体不算使用；再与
  eat/drink/throw/wear 合并。重跑探针和生成器后 1434 个物品中 199 个为是：`waxed_copper_grate`、
  `dirt`、`oak_planks`、`lily_pad`、`frogspawn`、`oak_sign` 为否，`apple`、`snowball`、
  `diamond_chestplate`、`spyglass`、`iron_axe`、`oak_boat`、`compass`、`bucket`、`bow` 为是。
  快照内容哈希 `e854ae1f…`、文件 SHA-256 `2b46a9c8…`。

### 第四轮调整（2026-12-22，MGC 集成与开场流程；仍按用户要求不做冒烟）

- 胜利演出音色改为 `minecraft:block.note_block.pling`；前 11 个音符间隔 2 tick，从第 12 个
  音符起每两个音 +1 tick（3,3,4,4,5,5…）渐慢。节奏/曲谱映射由代码常量确定，未实机听验。
- 语音：`TurtleSoupGame` 通过 `VoiceGroupUtil.createGroup("TurtleSoup-<room>-公共", onlineMembers)`
  维护全房公共语音组；成员变化时先 `removeGroup` 旧组再建新组，`onGameInit`/cleanup/最后离场
  都会移除；组创建抛 RuntimeException 时只告警不阻断游戏。`plugin.yml` 增加
  `softdepend: [voicechat]`。主服当前 `plugins/` 没有 Simple Voice Chat，`VoiceGroupUtil` 为空
  操作路径，因此真实语音连通/隔离未验证，需要安装 voicechat（及客户端 voice mod）后人工确认。
- party：`TurtleSoupWaitStrategy.onPartyJoin` 保留；`onWaitingParty` 对整队每个成员做与单人
  加入相同的记录位置、传送等待大厅、打开难度选择；`syncVoiceGroup` 使用 MGC 已加入的
  `getPlayers()`（不重复加人数），超员仍由 MGC 的 `joinGame` 回滚整队。无真实 party 冒烟。
- 房间出生/返回点：`TurtleSoupRoom` 新增 `waitLocation`、`returnLocation` Location 字段；
  `TurtleSoupRoom.teleportWait` 解析 waitLocation→MGC 游戏大厅→主大厅，`teleportReturn` 解析
  returnLocation→waitLocation→入局前位置→MGC 游戏大厅→主大厅，找不到可用坐标仅告警跳过。
  加入/整队/中途/重连传送到等待点；正常结束/中止/取消/主动退出/等待离场按回退链返回。
- 开局流程：删除 5 秒自动倒计时及任务字段；`onWaitingChanged` 只广播选择进度，全员已选时提示
  `/mgc start`。`TurtleSoupWaitStrategy.tryStart()` 调用 `tryStartFromWait()`：校验全员已选与
  规则书后锁定难度、抽谜底并调用 `MCZJUGameCore.getGameManager().startGame(this)`；未全员选择
  只警告不开始。MGC 的 `/mgc start` 是唯一自动/手动开局入口（不再在投票回调中直接调用）。
- 以上第四轮只做编译与 40 项单测（全部通过），按用户「部署就行不用冒烟」未做 Paper/MCC 实机
  冒烟；语音、传送与 `/mgc start` 的真实运行待现场人工验证。

### 第五轮修正（2026-12-22，开场顺序回正、README/gitignore/说明书）

- 开场顺序改正：`/mgc start` 由 party 队长或最先加入房间的玩家发起；**发起后**才向全体参与者
  打开难度选择，**全员选择后恢复 5 秒倒计时**，倒计时归零由 MGC `startGame` 正式开局。
  加入房间时不再自动弹难度选择，只提示等待发起者；非发起者 `/mgc start` 被拒绝；发起者离开
  时按最早加入剩余成员（若在 party 中取其队长）接任。`TurtleSoupStartCommandListener`
  监听 `PlayerCommandPreprocessEvent` 捕获发起人；事件不可见时 fail-open 允许发起。
- 新增/更新 `.gitignore`（构建、本机测试服、日志、IDE、Python 缓存、本地环境与临时文件）；
- 重写 `README.md`：覆盖玩法规则、快捷物品、指令权限、开局流程、房间出生/返回点、语音/party、
  规则书与别名、开关配置、构建与部署运维。
- 主服 `plugins/TurtleSoup/rulebook.json` 更新为 6 页：第 2 页同步 `/mgc start`→选难度→5 秒
  倒计时流程，第 5 页快捷栏速查，**最后一页只有「祝游玩快乐」**（BOM 保留）。
- 本轮 `mvn test` 40 项通过；按用户要求不做冒烟，只部署并确认启动日志无异常。

### 第六轮调整（2026-12-22，版本 1.0 与游戏元数据）

- `pom.xml` 与 `plugin.yml` 版本改为 `1.0`，Maven 产物为 `target/TurtleSoup-1.0.jar`，正式服加载
  目标为 `E:\MCpaper\plugins\TurtleSoup-1.0.jar`；`tools/deploy.ps1` 会先把 `plugins/` 根目录
  的历史 TurtleSoup jar（如 `TurtleSoup-0.1.0-SNAPSHOT.jar`）移入 `_jar-backup`，只保留一份。
- MGC 游戏元数据：作者 `_YamatoMaya_`，显示名称继续是金色 `<gold>海龟汤</gold>`，简介
  `多人猜物品小游戏`；`plugin.yml` 的 `authors`／`description` 同步。
- 说明：此前 `target/TurtleSoup-1.0.0.jar` 的 SHA-256 与 10:24 部署的 0.1.0-SNAPSHOT jar 相同，
  它只是旧快照改名，内部 `plugin.yml` 仍写 0.1.0-SNAPSHOT；该 jar 已被 `mvn clean` 清掉。
  正式服 `/mgc join` 找不到 `turtlesoup_game` 时，先看插件是否从 `plugins/` 根目录加载（不是
  `plugins/TurtleSoup/` 数据目录）、是否只有一份 TurtleSoup jar、以及启动日志是否出现注册行。
- 本轮 `mvn clean test` 40 项通过；不做冒烟，部署后检查启动日志的版本号、注册行与 `Done (`。

### 第七轮（2026-12-22，远端识别诊断）

- 远端正式服现象：`/turtlesoup` 可自动补全，但 `/mgc join` 与 `/mgc` 菜单找不到海龟汤，
  `plugins/TurtleSoup/` 数据目录未创建。`/turtlesoup` 来自 `plugin.yml` 命令声明，不能证明
  `registerGame` 成功；Paper 不自动创建插件数据目录（只有 `saveDefaultConfig`/`mkdirs` 才会），
  所以缺数据目录本身也不等于未启用。游戏只会在 `onEnable` 的 `registerGame` 成功并进入
  MGC `getRegisteredGameIds()` 后出现在 `/mgc join` 补全与菜单。
- 加固：`onEnable` 一开始 `mkdirs` 数据目录；启动日志加入 Minecraft/Paper/MGC/ItemCreator/
  TurtleSoup 版本行；注册前打印「前置门禁已通过」；注册后校验 `getRegisteredGameIds()`；
  `registerGame` 捕获 `Throwable` 并输出完整堆栈（旧代码只捕获 RuntimeException 且只打消息，
  版本不兼容的 `NoSuchMethodError`/`NoClassDefFoundError` 会漏出）。README 增加排查步骤。
- 根因尚未确认：需远端 `logs/latest.log` 的 `TurtleSoup` 启动行与 `plugins` 实际版本/多份 jar
  情况；优先怀疑远端 MGC ≠ 1.7.0 或 ItemCreator ≠ 1.1.0（本地测试服为 1.7.0 / 1.1.0）。
- 本轮 `mvn clean test` 40 项通过；无新增玩法冒烟。

### 第八轮（2026-12-22，无日志环境的启动状态文件）

- 远端只有插件列表可看，无法取 `latest.log`；MGC=1.7.0、ItemCreator=1.1.0 已确认；新 jar
  只创建空 `plugins/TurtleSoup/`。旧 onEnable 只 `mkdirs` 不写文件，所以空目录本身不能说明
  卡在哪一步。
- 新增 `startup-status.txt` 检查点（STARTED + 环境版本、DATA_FOLDER_READY、SNAPSHOT_OK、
  QUICK_ITEMS_OK、PLAYER_DATA_OK、COMMANDS_READY、REGISTERING、SUCCESS/FAILED+堆栈），
  外层捕获整个 onEnable 的 Throwable 并持久化堆栈；新增 `/turtlesoup admin doctor`
  （别名 diag/diagnose）输出相同状态。README 排查清单同步。
- 提醒：rulebook.json／settings.json／aliases.json 只在规则上传、开／关冷却、别名操作时创建；
  新 jar 启动后若目录仍完全为空，说明这份新 jar 没有被加载。
- `mvn test` 40 项通过；本地测试服部署后按计划重启检查（无玩法冒烟）。

### 第九轮（2026-12-22，远端 useCooldown 门禁根因与兼容）

- 用户提供的远端 `startup-status.txt`：`FAILED: 快捷物品门禁失败 question 模板缺少
  ItemCreator 的 useCooldown 冷却组件`。远端 MGC/IC 版本列表均为 1.7.0/1.1.0，但其 IC
  jar 对 YAML `useCooldown` 的解析结果与本地构建不同；本地同版本能写入。
- 修复：`QuickItemService.load` 解析后为 question/guess 检查 `hasUseCooldown()`；缺失时
  使用 ItemCreator 返回的模板，仅通过 Paper `DataComponentTypes.USE_COOLDOWN` +
  `UseCooldown.useCooldown(5f).cooldownGroup(turtlesoup:action)` 补齐组件并 warning。
  `validateTemplates` 继续检验补齐后的 Material/PDC/useCooldown/itemModel 等；不自拼物品。
- `/turtlesoup admin doctor` 在快捷物品门禁失败时不可用，是因为命令执行器在门禁之后才
  setExecutor；这正是截图只返回 plugin.yml usage 的原因。启动状态文件不依赖命令执行器。
- 同轮补充：若旧 ItemCreator 解析器也忽略 `leave` 的 `itemModel`，由 Paper 模板补上
  `barrier` 组件并 warning；Material／PDC／数量等仍由 `validateTemplates` 校验。
- `mvn test` 40 项通过；本地测试服部署后重启检查（无玩法冒烟）。

### 第十轮（2026-12-22，26.2 通用名导致的锻造模板重名）

- 原因：26.2 官方语言把 19 个锻造模板都命名为「锻造模板」（另 8 个旗帜图案、22 个音乐唱片也
  各自同名）。猜测按物品 ID 严格相等（`secretItemId.equals(guessedItemId)`）；搜索/猜测 UI
  只显示同名而图标和 ID 不同，选到另一个模板就会判错。`subject.smithing_template` 分类成员
  实际一直是 19 个，`category.subject.smithing_template` 对这 19 个全为 true。
- 生成器 `translated_name` 保留通用词并追加官方 `.new`/`.desc` 变体名（中文如
  「下界合金升级锻造模板」「镶铆盔甲纹饰锻造模板」「苦力怕盾徽旗帜图案」
  「音乐唱片（C418 - 13）」；英文对应加空格/括号；中文 disc desc 缺失用英文 desc）。共 49
  个物品改名，其余字段未变；生成器增加中英文显示名全局唯一门禁。
- 新快照：contentHash `bee0d458fe93a790adfa719afa5c1ff03b7aa313a61737a4d447fac9ec3bcd33`，
  `.json` SHA-256 `9c86a353450ccf0c52eebdb2a080fea2a3ada3e7ee51f65341fa3e704ce937a0`；
  1434 物品，中文/英文显示名各 1434 个唯一值；19 个锻造模板分类成员不变。
- 新增 `KnowledgeSnapshotTest.genericVanillaNamesAreDisambiguatedForTemplatesPatternsAndDiscs`；
  `mvn test` 41 项通过。测试确认上述名称与唯一性；猜测仍按 ID，不改成按显示名模糊匹配。

### 第十一轮（2026-12-22，挖掘掉落本体的概率回退修正）

- 用户指出沙砾被判定为不能用镐采集本体。沙砾战利品表是无 `requiresCorrectToolForDrops`
  的 `alternatives`：有精准采集掉本体；否则 10% `table_bonus` 掉燧石、其余掉本体。旧
  `_loot_entry_yields(alternatives)` 遇到 `table_bonus` 概率条件即当成命中并返回「不出本体」，
  忽略后续回退，导致沙砾在所有普通工具/空手 drop 中缺失。
- 生成器新增 `_loot_condition_certain`：`random_chance`/`table_bonus` 只有概率到 1 才确定，
  其余条件确定为 holds；alternatives 只有确定命中的非本体分支才终止，概率分支继续尝试后续
  子项。修复后新增：sand/gravel 全部 8 类（sword/pickaxe/shovel/axe/hoe/shears/silk_touch/
  hand）drop 均有 `minecraft:gravel`；另补回 pickaxe 的 `minecraft:gilded_blackstone`
  （共 8 个追加项：gravel×8? 实际为 gravel 在 7 个普通类+hand，pickaxe 另有 gilded_blackstone；
  silk_touch 原本已有 gravel）。无移除项，speed 与其余字段未变。
- 新快照 contentHash `889f9de59a314edb40bc3ca9491c4ac4947f0b93921ddf98f1d6ee3b9423b21d`，
  `.json` SHA-256 `861237127f6412c6dccfa7a32c37523a2ec138799b83a1d61167c26058e4c635`。
- `KnowledgeSnapshotTest.harvestFactsAreToolAndBlockSpecific` 增补 gravel 八类 drop 与
  gilded_blackstone pickaxe 断言；`mvn test` 41 项通过。

### 第十二轮（2026-12-22，末地传送门框架可再生漏网）

- 用户指出 `minecraft:end_portal_frame` 被标为可再生。它只在要塞生成、不可合成、
  不可破坏/移动，显然不是可再生资源。根因：`is_renewable` 目前采用「默认 true + 显式排除
  名单」的粗规则，名单漏掉了它。
- 已把它加入 `renewable_exclusions`，新增 `feature.renewable == false` 断言与 cobblestone
  为正例的回归；快照只有该物品的一个布尔值变化（其余字段和物品不一致项为 0）。
- 新快照 contentHash `bb15638b1045e7ce2c628fdef3288457b77d9e51bdbc638b58d0ed6934768c00`，
  `.json` SHA-256 `778f686fd7f73a54c1833ceff536e266bc16c24c921589078d4707b4297eee6d`。
- 说明：可再生的完整审计仍未完成，此轮只修复已报告项。

### 第十三轮（2026-12-22，完整可再生审计）

- 用 `tools/knowledge/renewable-audit.json` 替代「默认 true + 排除名单」。审计方法：将
  1434 个快照物品全部匹配到 Minecraft Wiki 的物品/方块页面（1434/1434 有匹配页，0 未决），
  读取 infobox `renewable` 字段并用 `List of renewable resources` 逐组核对；多形态页面用
  官方配方/战利品/机制逐项解释。生成器新增 `--renewable-audit`，要求候选集合与审计 keys
  完全相等、值全为布尔，否则失败；`is_renewable` 直接取值，不再兜底。
- 结果：1250 true / 184 false；与第十二轮比 131 项变化：128 true→false（例如全部 19 个
  锻造模板、全部陶片、旗帜图案 Flow/Guster/Mojang、多数结构发现音乐唱片、镀金黑石、
  海洋之心、潮涌核心、龙首、附魔金苹果、刷怪笼/试炼刷怪笼/宝库、各种深板岩/凝灰岩/方解石、
  矿物矿石与粗矿、下界岩、下界菌岩、基岩相关旧误判等），3 false→true（bedrock、nether_star、
  sniffer_egg）。其余字段不变（除 provenance 的 renewable 描述与哈希）。
- 判定约定：Java Edition；`No (except via vault/ominous vault)` 的 129 人宝库特例不算
  正常可再生，按 false；wiki 的 renewable-only-in-block-form（如 bedrock 的出口传送门基岩
  再生、farmland 重新耕地、普通虫蚀方块等）按 wiki 的 renewable 定义 true；多形态通用物品
  取普通/基础变体（decorated_pot 砖版、enchanted_book 普通附魔、firework 无拖尾、item_frame、
  glow_item_frame、pufferfish/tropical_fish、potion/splash/lingering/tipped_arrow 普通效果、
  sculk_shrieker 惰性不召唤形态）为 true；`infested_deepslate` false、其余 6 个普通虫蚀
  方块 true；桶类/装瓶类等用通用可再生判断。
- 新快照 contentHash `cb48814d8e6e45a77e439ed0601f4f349692fb6791bc55ef4be1f7c635491587`，
  `.json` SHA-256 `c17ea3bedfb296e14fe0ad030735c9e20bbdc92b6c700fe1597715e65b4886e1`。
- `KnowledgeSnapshotTest` 断言 1250/184、关键正反例、全部锻造模板与陶片 false；`mvn test`
  41 项通过。无玩法冒烟。

### 第十四轮（2026-12-22，首次加入版本剔除实验性 1.21 内容）

- 用户指出 `mace`（重锤）与 `heavy_core`（沉重核心）的 firstVersion 写作 1.20，但它们是
  1.21 内容。根因：`compute_first_versions` 先用了 mcdex 的「注册表首次出现」版本，1.20.3/
  1.20.5 正式版虽然带有 Update 1.21 的实验性数据包内容，正常玩法尚未启用；设计明确
  「首次加入取最早正式发布版本族，不含快照/预发布」。
- 逐项读取 99 个 firstVersion=1.20 候选的 Minecraft Wiki Java Edition History：70 个首个
  `Added` 条目标记 `experiment=Update 1.21`（其中含 mace、heavy_core、breeze_rod、
  wind_charge、crafter、trial_spawner、trial_key、vault、copper bulb/door/grate/trapdoor、
  chiseled copper、polished/chiseled/tuff 及其变种、bolt/flow/guster 纹饰等），改判 1.21；
  29 个真正在 1.20/1.20.5 正常加入的（armadillo_scute、sniffer_egg、wolf_armor、pottery
  sherd、host/raiser/shaper/silence/wayfinder 纹饰等）保持 1.20。
- 新增 `tools/knowledge/first-version-audit.json`（70 个覆盖）；生成器新增
  `--first-version-audit`，校验每项仍为 1.20 后覆盖为 1.21，并更新 provenance。
- 新快照仅 70 个 firstVersion 1.20→1.21、provenance.version 文字与哈希变化；1.20 计数
  99→29，1.21 167→237；contentHash
  `b00d8d98f5fede53c51e2cea381d2ad82700091d2a3e6606f3f26dd2fcde642c`，SHA-256
  `88befe8c6d4fa406a59ff9d2a23a2887f5707e9086f83c6e32c576bc94961247`。
- 测试新增 mace/heavy_core/breeze_rod/crafter 等 1.21 与真 1.20 对照、1.20/1.21 计数；
  `mvn test` 41 项通过。无玩法冒烟。

### 第十五轮（2026-12-22，结构变体方块的掉落物传播到地点）

- 用户问为什么龙首不能在末地找到。维度地点已含该维度所有结构的自然方块和容器内容；根因是
  End City 模板里放的是 `minecraft:dragon_wall_head`（以及 `magenta_wall_banner`），而物品
  的方块形态是 `dragon_head`（banner 是 `magenta_banner`），旧逻辑只比较 `block_of(item)`，
  没把墙挂变体方块映射到它们破坏后掉落的物品。
- 新增 `structure_block_item_drops`：`dragon_wall_head → dragon_head`；墙旗→对应旗帜；墙牌/
  墙挂式告示牌→告示牌；墙火把/红石墙火把；墙珊瑚扇；墙头/墙骷髅；盆栽→对应植物；红石线→
  红石；含水炼药锅→炼药锅；南瓜/西瓜茎→种子；小麦→小麦+种子。映射结果纳入结构的
  `lootItems`，自然传播到 biome 与 dimension。
- 结果 22 个物品的地点布尔有修正（只增不减）：`dragon_head` 的 end_city、end_highlands、
  end_midlands、the_end 均为 true（overworld/the_nether 仍 false）；`magenta_banner` 同；
  并补回白色旗帜/白墙旗、盆栽花卉、告示牌、墙火把、炼药锅、种子、红石等所在结构/群系/维度。
- 新快照 contentHash `4179ede74831d7a2b744fc8ee1b02a4d321a6875d4e7942c1a00bcf6ce578bf5`，
  SHA-256 `3d8bd34730264a6d13a4898bc72070ea2ac48b4c551e4439028336ccd29c50b3`。
- `KnowledgeSnapshotTest.locationsAreDerivedFromWorldgenAndDirectRewards` 新增龙首
  end_city/群系/维度及旗帜断言；`mvn test` 41 项通过。无玩法冒烟。

## Paper 26.2 实机快速验收

环境：一次性副本 `build/paper-live`，Paper 26.2（本机缓存的 build 133；POM／API 为
135-stable）、MCZJUGameCore 1.7.0、MCZJUItemCreator 1.1.0、本插件 jar；`online-mode=false`，
MCC 20260929-519 headless 客户端；EULA 文件复用本机 `E:\MCpaper` 既有已接受副本，未代替
用户新作 EULA 同意。房间 `plugins/MCZJUGameCore/rooms/turtlesoup_game/local.json` 配置 5 分钟；
规则书用测试 fixture 预置（`turtlesoup admin rule upload` 另见“未完成／人工项”）。

实际通过（日志在 `build/live-probe.log`、`build/live-smoke2.log`、`build/live-smoke3.log`、
`build/live-smoke4.log`，对应 `build/live-evidence*/`）：

- 插件加载：KnowledgeSnapshot 读取并校验、ItemCreator 外部 YAML **成功 7 个、失败 0 个**，
  MGC 注册 `turtlesoup_game` 并加载房间；无启动异常。
- 两名真实 MCC 玩家 `/mgc join turtlesoup_game`，进入等待并显示投票 Dialog；通过
  `/turtlesoup vote 普通`（新增的可选聊天参数，仍走同一票表）验证全员已投 → 5 秒 →
  开局。MCC 日志确认服务端发出了原版投票 Dialog（`Server showed custom dialog`）。
- 开局后物品栏槽位精确为：0 GreenDye（PDC=question）、1 Compass（guess）、2 Book
  （record）、3 WrittenBook（rule）、4 GlassBottle（refill）、6/7 空、8 Clock（leave）；
  快捷物品名称／PDC 来自 ItemCreator。
- 4 号右键后 5 号变 MilkBucket（无 PDC、无自定义名称／Lore、不是特殊模型）；正常饮用后
  变原版 Bucket；4 号再次右键又变 MilkBucket；丢出 MilkBucket／Bucket 被服务端取消。
- 题树 6×9 边界与稀疏槽位实际读取：8 个根部选项只出现在 10、12、14、16、28、30、32、34；
  点击“能被玩家怎样操作”→ 第二层 6 个选项 → 点击“使用”真实提交；聊天公开
  `#1 AliceTest：它能被玩家使用吗？ → 是`，记录菜单出现 `#1 AliceTest`。
- **搜索 Dialog → 确认猜测 → 唯一胜者**：两名玩家投票专家（用 MCC 内部的
  `dialog show/set/click` 驱动真实 Paper Dialog，非聊天替代）；Bob 打开指南针搜索菜单，
  逐项输入正则并确认猜测，前 13 个专家池物品得到“不是”，第 14 个
  `silence_armor_trim_smithing_template` 得到“是”；聊天公开
  `猜中了！答案就是 …`，Alice 同时被结算负。停止并保存后 MGC 统计中 Bob 的 WINS 为 1、
  Alice 本次也新增 LOSSES；没有出现第二个胜者（证据：`build/live-guess-win.log`）。
- 8 号二级确认：取消按钮关闭菜单且仍保有快捷物品；确认按钮走 MGC 离开流程，另一方收到
  `AliceTest 主动离开并认输，剩余 1 个席位`，第一方明确记负；MGC 统计文件中 LOSSES 增加。
- 中途加入：Bob 在 RUNNING 直接 `/mgc join`，收到零计数中途加入提示、完整快捷物品；随后
  提问进入同一记录。
- 断线重连：Bob 断线时收到“不记负、保留席位”提示；重连由 MGC AutoReconnect 恢复原席位与
  快捷物品，计数不清零。Alice 与 Bob 全部断线后重新登录，仍自动回到原局，题树底栏显示剩余
  约 03:44（原截止点未重置），验证全员离线保活。
- 数据持久化：`plugins/MCZJUGameCore/player_data/turtlesoup_game/*.json` 实际写入单／多人
  提问计数并在多轮测试后保留；断线重连没有把旧多人事件追溯改桶。
- 管理持久化：RCON 执行 `/turtlesoup admin alias add/list/remove`，实际写入并清空
  `plugins/TurtleSoup/aliases.json`；`rule status` 读取预置规则书。
- **5 分钟全离线下到期**：AliceTest 与 BobTest 开局后全部断线，等待超过原截止点（约 320 秒）
  后重连；MGC 日志显示原游戏已结束、不再自动入局，`/mgc leave` 回答当前不在任何游戏。
  服务端保存后的 MGC 统计文件对两个 UUID 的 `turtlesoup_game.LOSSES` 均从 5 变为 6；
  证明超时对离线保留席位各记一负、正常结束且不会把重连者写回已结束局（证据：
  `build/live-timeout.log` 与 `build/paper-live/plugins/MCJUGameCore/player_data/mgc_achievements/`）。

### 仍在验收中／未覆盖

- 本轮实际 MCC 20260929-519 的 `/dialog show|set|click` 可驱动自定义 Dialog，并已用它验证
  搜索输入、结果分页第一项点击与确认猜测。**数字题、原料题、原料搜索与 `/dialog click-label`
  的输入‑确认路径**还没有逐条实机走完；纯求值/布局由单测覆盖，真实客户端键盘／成书原生阅读
  仍需人工验证。
- 管理员用真实成书执行 `/turtlesoup admin rule upload` 的客户端路径未在本轮实机走完
  （自动验收使用预置 fixture 验证了加载、展示与规则状态；`status`／`alias` 已由 RCON 验证）。
- 尚未实机逐项压测：20 席满员含离线保留席、21 席拒绝、两局并发、重启后不恢复、插件停用／
  管理中止时的收尾、跨服务端重启的持久化。代码有所有权与幂等守卫及相应纯规则分支，但不能
  据此宣称这些 Paper 场景已通过。
- 知识快照的历史首次版本：1.7.2 及之后由 mcdex 目录与官方注册表修正；1.7.2 已存在的更早
  物品仍回退为 `1.0` 版本族（1.0–1.6 的逐版数字清单未纳入本轮），属于后续来源审计项。
- 硬编码结构（要塞、海底神殿、沙漠／丛林神殿、下界要塞、矿井等）使用显式审核表；模板结构
  走 NBT／template pool 追踪。审核表不是对所有 26.2 生成代码的自动证明，后续每次知识版本
  更新都应复核。
- 26.2 的 mcmeta／mcdex 等历史来源只在生成阶段缓存于 `build/`；生产构建不联网，只认打包的
  快照和 SHA-256。
- Paper 实机快速验收使用的是本轮早期打包的同一批游戏类与首版快照；之后仅把首次版本历史
  来源改为 mcdex（1.7.2 之后更精确）并更新摘要，随后 33 项纯测试与最终打包重新通过。
