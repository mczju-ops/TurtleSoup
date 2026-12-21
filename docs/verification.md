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

结果（2026-12-22）：**33 tests, 0 failures, 0 errors, BUILD SUCCESS**；测试项：

- `KnowledgeSnapshotTest`（11）：内置快照哈希／版本／难度池、生存池边界（基岩、紫水晶母岩
  在内；调试棒、命令方块、屏障、生成蛋等在外）、特性部分语义与容器／燃料一致性、植物边界、
  十六色与近似玻璃、地点（蜜脾—试炼密室回归）、反向配方标签与直接关系、工具采集、版本族
  不泄漏未来版本。
- `RoundSessionTest`（12）：无回合串行提交与唯一胜者、动态语境、截止点先结算与离线席、
  全员离线保活、认输／清空中止、管理中止不造结果、名字快照、数值／原料／属性／采集题、
  无效输入不计数、失败入场回滚、20 席满员时离线保留席仍占容量。
- `DifficultyVoteTest`（4）、`TurtleSoupPlayerDataTest`（1）、`ItemSearchServiceTest`（3）、
  `QuestionTreeLayoutTest`（2）。
- 知识生成器门禁：1434 个生存可遇见物品（注册表 1537 个物品），难度池均非空；190 个布尔
  叶全量覆盖，`unresolved=0`；当前快照内容哈希见快照根与 `.sha256`。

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
