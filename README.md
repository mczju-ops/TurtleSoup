# TurtleSoup（海龟汤）

以 Java 版 Minecraft 物品为谜底的自由抢答小游戏，运行在 Paper 26.2 上，以
[MCZJUGameCore 1.7.0](https://github.com/mczju-ops/MCZJUGameCore)（MGC）为底座，用
MCZJUItemCreator 1.1.0 生成局内快捷物品与菜单图标。

当前版本 **1.0**；MGC 游戏菜单显示名称为金色「海龟汤」，作者 `_YamatoMaya_`，简介
「多人猜物品小游戏」。

## 游戏玩法

- **人数与模式**：只有一个统一模式，1–20 个席位，不按回合、不限制提问次数。
- **谜底**：从 Java 版 26.2 生存模式可遇见的物品中抽取（含基岩、紫水晶母岩等只能看见的方块；
  不含命令方块、调试棒、屏障等创造／调试物品）。
- **入场流程**：
  1. 玩家通过 MGC 菜单或 `/mgc join turtlesoup_game` 加入房间，被传送到等待大厅（房间
     `waitLocation`，未配置时回退到 MGC 本游戏大厅／主大厅）。
  2. **party 队长或最先加入房间的玩家**输入 `/mgc start`。
  3. 插件为所有参与者打开难度选择：普通／困难／专家。所有人可改选；全员选择完成后开始
     5 秒倒计时，由 MGC 正式开局。人数、选择发生变化会重新计算。
  4. 开局时锁定难度并按得票最高难度抽谜底；之后不因中途加入而重抽或重选。平票时随机取一个。
- **进行中**：
  - 0 号「提问」打开 6×9 题树；题目按动作、类别、特性、属性、地点、获得过程、原料和加入版本
    等树状组织，可搜索本层选项。
  - 1 号「搜索并猜测」用正则搜索生存可遇见物品，确认后提交猜测。最先被服务端受理的正确
    猜测者立即获胜。
  - 默认总时限 10 分钟（房间可配 5–20 分钟）。超时后所有仍占席位的玩家（含离线保留席位）
    判负。
  - 题目答案有「是／不是／无法回答」；所有确认的提问与猜测结果都会在本局聊天栏公开。
  - 重复提交同一可见问题会被拒绝，并在提问人 actionbar 提示「这个问题已经被回答过了」，不
    回答、不计历史与计数。
- **冷却**：提问与猜测共享 5 秒冷却。任一被受理后 0/1 号道具显示 ItemCreator 冷却遮罩，
  冷却结束前不能再打开这两个道具或再次提交。
- **离线与中途加入**：断线保留席位、计数与截止时间，重连回到原席位；主动退出或快捷栏 8 号
  确认即认输并移出席位。RUNNING 中容量未满时可随时中途加入并获得完整记录。
- 「问答记录」只显示内容、回答与最后一级叶图标；完整历史不因玩家离线、退出或改名而删除。

### 局内快捷物品

| 槽位 | 物品 | 作用 |
| --- | --- | --- |
| 0 | 绿色染料「提问」 | 打开题树 |
| 1 | 指南针「搜索并猜测」 | 搜索物品并提交猜测 |
| 2 | 书「问答记录」 | 查看公开问答记录 |
| 3 | 成书「游戏规则」 | 阅读管理员上传的规则书 |
| 4 | 玻璃瓶「换大盏」 | 把 5 号槽替换为原版牛奶桶（播放挤奶音效） |
| 5 | 原版牛奶桶 | 可正常饮用；喝空后为普通桶，可再次用 4 号换牛奶 |
| 8 | 屏障贴图时钟「离开对局」 | 打开离开二级确认，确认即认输离场 |

快捷物品由 ItemCreator 生成；除 5 号饮用外，不可丢出、放入容器、合成、烧毁或装水。权限只读
ItemCreator 模板与槽位，不看可被修改的显示名。

### 音效

- 提问／搜索菜单打开与按钮点击：`minecraft:ui.button.click`；打开问答记录：
  `entity.villager.work_librarian`。
- 回答「是」：`entity.arrow.hitplayer` + `entity.villager.yes`；回答「不是」：
  `entity.villager.no` + 两次间隔 2 tick 的 `block.note_block.didgeridoo`。
- 猜对：`entity.player.levelup`，1 秒后 Title 宣布获胜者并播放 `block.note_block.pling` 旋律
  （前 11 个间隔 2 tick，从第 12 个音符起渐慢）；猜错：`block.note_block.trumpet`
  F4 E4 #D4 D4，间隔 10 tick。

## 指令与权限

| 指令 | 说明 | 权限 |
| --- | --- | --- |
| `/mgc join turtlesoup_game` | 加入房间，传送到等待大厅 | `mgc.mgc` |
| `/mgc start` | 由队长／最先加入者发起难度选择；之后所有人选择并在全员选完后自动开局 | `mgc.mgc` |
| `/mgc leave` | 主动离开当前对局（认输） | `mgc.mgc` |
| `/turtlesoup difficulty [普通\|困难\|专家]` | 打开难度选择或直接选择（别名 `vote`、`难度`） | 玩家 |
| `/turtlesoup admin rule upload\|status\|clear` | 上传（主手成书）／查看／清除规则书 | `turtlesoup.admin`（默认 op） |
| `/turtlesoup admin alias add\|remove <物品ID> <别名>`、`list [物品ID]` | 管理别名（只能指向入池物品） | `turtlesoup.admin` |
| `/turtlesoup admin action-cooldown <on\|off>` | 开关提问/猜测冷却（别名 `guess-assist`、`cooldown`），即时生效并写入 `settings.json` | `turtlesoup.admin` |

## 安装与依赖

- Paper **26.2**（POM 使用 `26.2.build.135-stable` API），Java **25**，Maven ≥ 3.9。
- 同服安装 **MCZJUGameCore 1.7.0** 与 **MCZJUItemCreator 1.1.0**，二者在 POM 中为 `provided`。
- 可选安装 **Simple Voice Chat**（`voicechat`）：插件会通过 MGC `VoiceGroupUtil` 自动为当前
  房间所有在线成员维护公共语音组 `TurtleSoup-<房间名>-公共`；未安装时优雅降级为空操作。
- `plugin.yml`：`depend: [MCZJUGameCore, MCZJUItemCreator]`、`softdepend: [voicechat]`。

构建：

```powershell
mvn test
mvn -DskipTests package
```

产物：`target/TurtleSoup-1.0.jar`。启动时依次校验 Minecraft 26.2、知识快照
SHA-256、ItemCreator 服务与 7 个快捷物品模板、`turtlesoup:action` 5 秒 `useCooldown` 组件，
并批量生成题树／记录用的 303 个钟基底菜单图标；任一门禁失败只跳过游戏注册并报错，不用未保护
的 Material 自拼快捷物品兜底。

## 运维与配置

### 房间配置

房间文件：`plugins/MCZJUGameCore/rooms/turtlesoup_game/<房间名>.json`，可用 `/mgcop room edit
turtlesoup_game <房间名>` 编辑：

```json
{
  "timeLimitMinutes": 10,
  "waitLocation": { "world": "lobby", "x": 0.0, "y": 64.0, "z": 0.0, "yaw": 0.0, "pitch": 0.0 },
  "returnLocation": { "world": "lobby", "x": 0.0, "y": 64.0, "z": 0.0, "yaw": 0.0, "pitch": 0.0 }
}
```

- `timeLimitMinutes`：5–20 的整数分钟，默认 10。
- `waitLocation`：等待大厅／房间出生点；加入、整队、中途加入、重连都会传送到这里。未配置时
  回退到 MGC 该游戏的大厅，再回退到主大厅。
- `returnLocation`：结束／中止／主动退出／等待离场的返回点；缺省按
  `returnLocation → waitLocation → 入局前位置 → MGC 游戏大厅 → 主大厅` 回退。
- MGC 本游戏大厅可在 `/mgcop lobby` 配置；`lobbies.json` 中游戏 ID 为 `turtlesoup_game`。
- 插件本身**没有** `config.yml`。运行开关只有插件数据目录的 `settings.json`
  （`guessAssist`: 提问/猜测冷却与快捷反馈开关，默认 true）；用 `action-cooldown` 命令修改，
  保存失败保留旧值。

### 规则书

- 管理员将写好标题、作者、页面内容的成书拿在主手，执行 `/turtlesoup admin rule upload`；
  `status` 查看、`clear` 清除。规则存于 `plugins/TurtleSoup/rulebook.json`，新局生效，已开局
  的规则书副本冻结不变；未上传规则书时无法开始。
- 当前线上说明书最后一页为「祝游玩快乐」；修改 `rulebook.json` 后重启或重新上传生效。

### 别名与玩家数据

- `aliases.json` 保存管理员别名；搜索匹配官方中英文名、物品 ID 与别名。
- 每局计数（提问／猜测）保存到 MGC 玩家数据目录的 `turtlesoup_game` 数据；单人和多人语境
  分桶持久化。

### 部署

主服位于 `E:\MCpaper`。**每次改动完成后都要部署**（用户已明确：部署就行，不用冒烟）。

```powershell
powershell -ExecutionPolicy Bypass -File tools/deploy.ps1
```

脚本会：确认 25565 未监听（运行中需先优雅停服，不能热替换已加载的 jar）→ 把 `plugins/`
根目录旧版 TurtleSoup jar 移到 `E:\MCpaper\_jar-backup\TurtleSoup-<旧版本>-<时间戳>.jar`
（避免同名的两个插件 jar 同时存在）→ 复制并校验 `E:\MCpaper\plugins\TurtleSoup-1.0.jar` →
用 `E:\MCpaper\_jdk25\bin\java.exe`
启动主服并等 `logs/latest.log` 出现 `Done (`。部署后确认启动日志有当前快照 sha256
（`3d8bd347…`）、`已生成 303/303 个 ItemCreator 菜单图标模板`，且无 TurtleSoup 异常。
`build/paper-live` 只是本仓库的临时测试副本，与主服无关。

### 管理员操作备忘

1. 配好房间 `waitLocation` / `returnLocation` 与规则书；必要时配置 `turtlesoup_game` 的 MGC
   游戏大厅。
2. 玩家用 MGC 菜单或 `/mgc join turtlesoup_game` 进房，等待在大厅。
3. 队长或最先加入的玩家 `/mgc start`；所有人选择难度，全员选完后 5 秒由 MGC 开局。
4. 局中重载规则书只影响后续新局；`/mgc leave` 与 8 号快捷物品离开会认输并离场。
5. 关服／插件停用会中止进行中的对局并把在线玩家送回返回点；不会把旧对局恢复到重启后。

### 排查 `/mgc join` 找不到 `turtlesoup_game`

`/turtlesoup` 能补全只说明插件 jar 的命令被读取了；`/mgc join` 的补全与 `/mgc` 菜单只列出
**游戏注册表**里的条目。进服后执行 `/mgc join` 看不到 `turtlesoup_game` 时，请在服务器
`logs/latest.log` 搜 `TurtleSoup`，按日志判断：

0. 新版会在 `plugins/TurtleSoup/startup-status.txt` 写入逐步启动状态；无法看控制台时，
   直接把这个文件发出来，或由管理员在游戏内执行 `/turtlesoup admin doctor` 查看同样内容。
   数据目录里没有规则书／设置／别名文件是正常的（它们只在对应操作时创建）；新版的
   `startup-status.txt` 是唯一会在启动时写入的诊断文件。
1. 启动时应看到 `启动环境检查：Minecraft=26.2，Paper=...，MCZJUGameCore=1.7.0，
   MCZJUItemCreator=1.1.0，TurtleSoup=1.0`。若版本不符，先更新到对应版本。
2. 依次应看到「已载入 26.2 知识快照」「前置门禁已通过」「已向 MCZJUGameCore 注册单一游戏
   类型 turtlesoup_game；注册表校验=true」。
3. 状态文件最后停在 `DATA_FOLDER_READY`、`SNAPSHOT_OK`、`QUICK_ITEMS_OK`、
   `PLAYER_DATA_OK`、`COMMANDS_READY`、`REGISTERING` 或 `SUCCESS`，即可判断卡在哪一步。
   若出现 `知识快照门禁失败`、`快捷物品门禁失败`、`MGC 玩家数据注册失败`、
   `MGC 游戏注册失败`（现在会打印完整堆栈）或 Paper 的 `Error occurred while enabling
   TurtleSoup`，按对应报错处理；最典型的是正式服的 MGC 不是 1.7.0 / ItemCreator 不是 1.1.0。
4. 插件只应从 `plugins/` **根目录**的 `TurtleSoup-1.0.jar` 加载；`plugins/TurtleSoup/` 是
   数据目录（首次成功启用时现在会自动创建，空目录正常）。不要同时保留多个 `TurtleSoup-*.jar`。
5. 若日志完全没有 `[TurtleSoup]` 启动行，说明 jar 没被放入正式服实际运行的 `plugins/` 目录，
   或 jar 被覆盖后没有重启；`/turtlesoup` 的命令补全可能来自旧的残留 jar，需检查 `plugins/`。
6. 已知兼容性问题：部分远端 ItemCreator 1.1.0 构建解析 YAML 后没有真正写入
   `useCooldown` 组件，旧版会在启动门禁报「question 模板缺少 ItemCreator 的 useCooldown
   冷却组件」。新版检测到这种情况时仍使用 ItemCreator 返回的模板，只用 Paper
   `USE_COOLDOWN` DataComponent 补齐 `turtlesoup:action` / 5 秒组件（日志会有一条 warning），
   之后游戏正常注册；若同一旧构建也忽略了 `leave` 模板的 `itemModel`，会补上 barrier 图标
   组件。这两项都是对 ItemCreator 模板的补齐，不在启动阶段自拼 Material 物品。

## 知识库与源码

知识快照位于 `src/main/resources/knowledge/`，生成与核验见
[tools/knowledge/README.md](tools/knowledge/README.md)。事实来自 Java 版 26.2 官方注册表、
默认组件、创造栏、224 个原版物品标签、配方、战利品、结构与审查规则；全部入池物品对每个布尔
叶有明确真／假，不适用才答「无法回答」；未知或冲突使生成门禁失败。快照随插件打包，运行时只读。
26.2 官方给同类物品共用一个名称：快照保留「锻造模板／旗帜图案／音乐唱片」这些可搜索的通用词，
并追加官方变体名，例如「下界合金升级锻造模板」「镶铆盔甲纹饰锻造模板」「苦力怕盾徽旗帜图案」
「音乐唱片（C418 - 13）」。每个入池物品的中英文显示名均唯一。

「可再生」采用逐物品完整审计表 `tools/knowledge/renewable-audit.json`（1434/1434 覆盖，
1250 可再生、184 不可再生；以 Minecraft Wiki 26.2 物品/方块页面的 renewable infobox 与
可再生资源列表为准，按 Java 版、普通生存玩法判断；只靠 129 人宝库特例的物品算不可再生）。
生成器对缺项、多项或非布尔值直接失败，不再有默认 true。

- `knowledge/`：快照读取、覆盖门禁、确定性求值与题句渲染（含所有原版物品标签类别）。
- `round/`：投票、抽题、席位、提交、截止点、原子结算、计数、记录与结果。
- `game/`：MGC 生命周期、等待策略（`/mgc start` 发起难度选择、5 秒倒计时）、等待大厅／返回
  传送、公共语音组、断线重连、定时与结算。
- `item/`：ItemCreator YAML／模板门禁、快捷物品发放保护、钟基底菜单图标、冷却组件。
- `ui/` 与 `search/`：箱子菜单、Paper Dialog、正则搜索与音效回调。
- `data/`：规则书、别名、开关与 MGC 玩家数据。

成就条目尚未注册（另行确认）；没有 Team 队伍或排行榜。
