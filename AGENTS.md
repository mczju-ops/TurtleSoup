# AGENTS.md — TurtleSoup

本文件是这个仓库的长期协作约定。用户的明确决定优先于本文件；如果决定改变了这里记录的方向或阶段，先更新本文件，再继续工作。

## 项目与当前阶段

TurtleSoup 是一个以 Minecraft 物品为谜底、1–20 人自由抢答的 Paper 小游戏，以 MCZJUGameCore（MGC）为子插件底座，用 MCZJUItemCreator（ItemCreator）生成局内快捷物品。这里的插件不是 DSH 插件。

需求来源是用户的原始描述、后续补充，以及对话记录 [mc-20-questions.md](mc-20-questions.md)。该记录只是玩法灵感，不是可靠知识来源；用户指出其中第 8 轮「蜜脾不能产出于试炼密室」错误：蜜脾有概率出现在试炼密室的入口奖励箱，合并地点后「能在试炼密室自然找到」必须为是。

**当前状态（2026-12-22）：用户已指示按已批准的[策划案 v0.3](docs/design.md)开始实现。** 已落地 Maven／Paper／MGC／ItemCreator 骨架、版本与依赖门禁、26.2 知识快照生成器与发布门禁、纯规则核心、MGC 大厅投票／计时／提交／结算／计数／中途加入／断线重连、ItemCreator 快捷物品及题树／搜索／记录／管理 UI；正在完成剩余边界复核、Paper 实机验收和交付文档。实现与验收记录见 [docs/verification.md](docs/verification.md)。

**2026-12-22 第一轮实机调整（用户已明确，优先于下文与 docs/design.md 的旧表述；正文冲突处已同步到 docs/design.md 顶部「第一轮实机调整」）：** 问答记录标题固定「问答记录」，条目只显示内容、回答和最后一级叶图标；题树标题「提问」，所有可选项用 MCZJUItemCreator 的钟基底＋代表物品 itemModel 图标；原料搜索补「返回上一级」；工具题拆成「由什么工具加速挖掘」与「由什么工具采集（掉落本体）」，工具按类别合并（剑、镐、铲、斧、锄、剪刀、精准采集工具、空手）；难度「投票」口径改「难度选择」（命令保留 vote 并新增 difficulty／难度）；换大盏成功播放挤奶音效；版本题可选先于／在／晚于某版本；同一可见问题再次提交被拒绝并在提问人 actionbar 提示「这个问题已经被回答过了」，不回答、不计历史与计数。

**2026-12-22 第二轮实机调整（同样优先于前文旧表述）：** 提问与猜测**共享** 5 秒冷却：任一受理后双方都进入冷却；提问树与猜测界面提交后关闭，冷却期间既不能打开 0/1 号道具也不能再次提交，冷却结束后才能再次打开。使用 ItemCreator `useCooldown`（同一冷却组 `turtlesoup:action`，5 秒）并同步 Paper 物品冷却，使 0/1 号道具显示原版冷却遮罩；冷却中尝试打开时用 actionbar 提示剩余秒数。**提问与猜测结果始终在聊天栏广播**；开启时猜测仍额外在 actionbar 显示结果并关闭猜测界面。管理员 `/turtlesoup admin action-cooldown <on|off>`（别名 `guess-assist`、`cooldown`；`turtlesoup.admin`，默认 op，持久化于插件数据目录 `settings.json`）关闭后无冷却、清除遮罩并解除限制。空手选项文案改为「空手」，不再提陶罐，图标改为 barrier。原版标签类别收录**全部 224 个原版 #minecraft 物品标签**（可搜索、分页）；「题材类别」改名「常用类别」，内容之后由用户再调整（常用标签＋自定义常用大类）。

**2026-12-22 第三轮调整：** ① 提问/搜索菜单打开与按钮点击都播 `minecraft:ui.button.click`；题树选项 Lore 不再显示 `ID: ...`；打开问答记录播 `entity.villager.work_librarian`。② 回答「是」播 `arrow.hitplayer` + `entity.villager.yes`；回答「不是」播 `entity.villager.no` + 两次间隔 2 tick 的 `block.note_block.didgeridoo`（0、2 tick）；「无法回答」暂未指定音效。③ 猜对播 `entity.player.levelup`，20 tick 后给结算时在线席位显示 Title「获胜者：名字／答案是 …」并播吉他旋律 B4 A4 #F4 #C5 B4 A4 #F4 E4 #C4 B3 A3 #F3 A3 B3 C4 #C4 E4 F4 #F4（首间隔 2 tick，每两音 +1 tick 逐慢）；猜错播 trumpet F4 E4 #D4 D4，间隔 10 tick。音效发给当前局在线席位。④ 修复「能被玩家使用」：旧探针沿继承链命中 `Item` 默认 use/useOn，并把 `BlockItem.useOn` 放置变体算作使用，导致 1434 个物品全为「是」；现仅计非 BlockItem 的实际 use/useOn 重写及 eat/drink/throw/wear，只可放置的 BlockItem 为「不是」（waxed_copper_grate=false；1434 中 199 个为是）。

**2026-12-22 第四轮调整（MGC 集成与开场流程，优先前文旧表述）：** ① 胜利音乐音色改 `minecraft:block.note_block.pling`；前 11 个音符间隔保持 2 tick，从第 12 个音符起开始减慢：之后每两个音 +1 tick（3,3,4,4,5,5…）。② 语音：通过 MGC `VoiceGroupUtil` 为当前房间所有在线成员维护一个公共语音组（`TurtleSoup-<room>-公共`），成员变化时重建、结束/中止/取消/离场/停用时移除；主服未安装 Simple Voice Chat 时为空操作；`plugin.yml` 加 `softdepend: [voicechat]`。③ party：保留并加固 `GameWaitStrategy.onPartyJoin`，整队同样记录入局位置、传送到等待大厅、打开难度选择、同步语音组；超员由 MGC 回滚整队。④ 房间出生点/返回点：`TurtleSoupRoom` 增加可编辑 `waitLocation`/`returnLocation` 两个 `Location` 字段；加入/整队/中途/重连传送到 waitLocation→MGC 本游戏大厅→主大厅；结束/中止/取消/主动退出/等待离场按 returnLocation→waitLocation→入局前位置→MGC 游戏大厅→主大厅返回。⑤ 开局流程：移除全员选择后的 5 秒自动倒计时；玩家先进入等待大厅并选择难度，所有人选完后由玩家执行 `/mgc start`（MGC 调 `waitStrategy.tryStart()`）→ 校验全员已选与规则书 → 锁定难度抽谜底并调用 `MCZJUGameCore.getGameManager().startGame(this)`；无人执行 `/mgc start` 不会自动开局，未全员选择时 `/mgc start` 只警告不开始。

**2026-12-22 第五轮修正（覆盖第四轮第⑤条，开场顺序以本条为准）：** `/mgc start` 必须在选难度之前：由 **party 队长或最先加入房间的玩家** 输入 `/mgc start` 后，插件才为所有参与者打开难度选择；**全员选择结束后恢复 5 秒倒计时，倒计时归零由 MGC 正式开局**。加入时不再自动打开难度选择，只提示等待发起者 `/mgc start`；非发起者 `/mgc start` 会被警告拒绝；发起者离开时由最早加入的剩余参与者（若在 party 中取其队长）接任。`PlayerCommandPreprocessEvent` 记录 `/mgc start` 发起人（事件不可见时 fail-open 仍允许发起以免卡死）。同时新增 `.gitignore`、重写 `README.md` 为玩法＋运维说明，主服说明书更新为 6 页且最后一页只有「祝游玩快乐」（前 5 页含难度流程与快捷栏说明）。

**2026-12-22 第六轮调整（版本与元数据）：** 项目版本与 `plugin.yml` 版本均由 `0.1.0-SNAPSHOT` 升为 **`1.0`**（产物 `TurtleSoup-1.0.jar`）；MGC 游戏元数据作者改为 `_YamatoMaya_`，显示名称保持金色 `<gold>海龟汤</gold>`，简介改为「多人猜物品小游戏」；`tools/deploy.ps1` 改为部署 `TurtleSoup-1.0.jar`，并在部署前把 `plugins/` 根目录所有旧版 TurtleSoup jar 移入 `_jar-backup`，避免同时存在多个同名插件 jar。`target/TurtleSoup-1.0.0.jar` 是 10:24 旧快照 jar 的人工改名副本（内部 `plugin.yml` 仍是 `0.1.0-SNAPSHOT`，哈希与当时正式服 jar 相同），不代表 1.0 构建。

**2026-12-22 第七轮（远端 `/mgc join` 找不到游戏的诊断加固）：** 用户澄清 `E:\MCpaper` 是本机测试服、正式服在远端；远端 `/turtlesoup` 可补全但 `/mgc join` 与 `/mgc` 菜单都没有海龟汤，且 `plugins/TurtleSoup` 数据目录未创建。Paper 不会自动创建插件数据目录，所以缺目录本身不能证明未启用；已改为在 `onEnable` 最开头创建数据目录，作为明确的启用标记。新增启动环境检查日志（Minecraft、Paper、MGC、ItemCreator、TurtleSoup 版本）、前置门禁通过日志、注册后 `getRegisteredGameIds().contains("turtlesoup_game")` 校验；`registerGame` 改为捕获 `Throwable` 并打印完整堆栈，能暴露 `NoSuchMethodError`/`NoClassDefFoundError` 等版本不兼容。README 加远端排查清单。根因需远端 `latest.log` 的 `TurtleSoup` 行确认，优先怀疑远端 MGC/ItemCreator 版本与 1.7.0/1.1.0 不一致或存在旧/多个 TurtleSoup jar。

**2026-12-22 第八轮（无日志环境的可见诊断）：** 远端只能看插件列表（无 `latest.log`），MGC=1.7.0、ItemCreator=1.1.0，新 jar 只创建了空 `plugins/TurtleSoup/`。旧代码 onEnable 只 mkdir 不写文件，所以空目录只能证明执行过开头，不能定位失败点。现每次启动依次把检查点写入 `plugins/TurtleSoup/startup-status.txt`（STARTED/环境版本 → DATA_FOLDER_READY → SNAPSHOT_OK → QUICK_ITEMS_OK → PLAYER_DATA_OK → COMMANDS_READY → REGISTERING → SUCCESS 或 FAILED+完整堆栈），整段 onEnable 外层捕获 Throwable 并写堆栈；管理员可在游戏内 `/turtlesoup admin doctor` 输出同样状态与 gameRegistered/Minecraft/MGC 版本。提醒：规则书/settings/aliases 文件只在对应操作时创建，空目录属正常；新构建启动后若仍没有文件，说明新 jar 没被实际加载。

**2026-12-22 第九轮（远端启动门禁真实原因 + 兼容修复）：** 用户提供 `startup-status.txt`：`FAILED: 快捷物品门禁失败 question 模板缺少 ItemCreator 的 useCooldown 冷却组件`；因门禁在设置命令执行器之前返回，`/turtlesoup admin doctor` 当时只触发 plugin.yml usage，属预期顺序问题。远端 MGC=1.7.0、IC=1.1.0（列表版本）但该 IC 构建的 `parseYamlToItems` 没把 YAML 的 useCooldown 写入返回的 ItemStack（本地同版本 12/3 构建能写入）。修复：`QuickItemService.load` 在模板解析后，若 question/guess 缺 useCooldown，仍使用 ItemCreator 返回的模板，只用 Paper `USE_COOLDOWN` DataComponent 补上共享 `turtlesoup:action` / 5 秒，并记 warning；`validateTemplates` 仍校验补齐后的组件（不再启动自拼 Material）。这使远端可以越过门禁继续注册；后续若还有模板字段差异会由状态文件与日志继续显示。

**同轮补充：** 对旧解析器可能同样忽略的 `leave` 模板 `itemModel`，若 Missing 则对 ItemCreator 返回的时钟模板补 `barrier` itemModel 组件并 warning；其余验证不变。

**2026-12-22 第十轮（模板/唱片/旗帜图案重名修正）：** 26.2 官方语言把 19 个锻造模板都叫「锻造模板」、8 个旗帜图案都叫「旗帜图案」、22 个音乐唱片都叫「音乐唱片」，造成猜物品 UI 中同名、易点和误判。生成器 `translated_name` 现保留通用词并可检索，同时用官方 `.new`／`.desc` 生成唯一名称：锻造模板＝`.new` + 「锻造模板」（如「下界合金升级锻造模板」「镶铆盔甲纹饰锻造模板」；英文加空格），旗帜图案用 `.new`，音乐唱片＝「音乐唱片（…desc…）」（中文 desc 缺失时回退英文 desc）。共 49 个物品改名；生成器新增中英文显示名全局唯一门禁；`KnowledgeSnapshotTest` 新增重名回归测试（41 tests）。新快照 contentHash `bee0d458……`、文件 SHA-256 `9c86a353…`，物品数 1434/唯一中文名 1434/唯一英文名 1434 不变。猜测仍按物品 ID 严格相等，不是按显示名匹配；此前选到同名但不同模板的 ID 会判错，现在每个模板有唯一名。

**2026-12-22 第十一轮（挖掘掉落本体：概率分支回退）：** 用户指出沙砾被 `harvest.drop.*` 判为不能用镐采集。根因是战利品表 `alternatives` 遇到 `table_bonus` 概率条件（沙砾 10% 燧石）时把第一个「可能命中但不出本体」的分支当成确定终止，忽略了后面的 90% 本体回退。生成器新增 `_loot_condition_certain` 区分确定条件与概率条件：只有确定命中的非本体子项才阻断后续 alternatives，概率子项可回退。修复后沙砾在 sword/pickaxe/shovel/axe/hoe/shears/hand/silk_touch 八类 drop 全为 true；同时修正镀金黑石在 pickaxe 的 drop（之前漏了）。其余字段未变；新增沙砾八类与镀金黑石测试断言。新快照 contentHash `889f9de5…`、文件 SHA-256 `86123712…`；`mvn test` 41 项通过。

**2026-12-22 第十二轮（可再生：末地传送门框架漏网）：** 用户指出末地传送门框架被标为可再生。根因是 `is_renewable` 仍是「默认 true + 显式排除名单」的保守兜底，名单漏了 `minecraft:end_portal_frame`（仅要塞、不可合成、不可破坏/移动）。已将它加入 `renewable_exclusions`，并加测试断言为 false（同时回归 cobblestone 为 true）。新快照仅该物品的 `feature.renewable` 变化；contentHash `bb15638b…`、文件 SHA-256 `778f686f…`。提醒：可再生清单仍不完整，后续应继续按原版可再生来源逐项审计。

**2026-12-22 第十三轮（完整可再生审计）：** 废弃「默认 true + 排除名单」，新增 `tools/knowledge/renewable-audit.json`：对快照全部 1434 个生存可见物品/方块逐项匹配 Minecraft Wiki 的物品/方块页面（1434/1434 匹配，0 未决），读取 infobox `renewable` 与 `List of renewable resources`，并用官方配方/战利品/机制解释多形态物品。`generate_snapshot.py` 新增 `--renewable-audit`（默认该文件），必须覆盖全部候选、值必须为 JSON 布尔，缺项/多项/非布尔直接失败；`is_renewable` 直接取审计值。结果：1250 可再生，184 不可再生；与旧快照比 131 项变化（128 true→false，3 false→true：bedrock、nether_star、sniffer_egg）。约定：Java 版为准；`No (except via vault/ominous vault)` 的 129 人宝库特例不算正常可再生，按 false；wiki 的「仅方块形态可再生」按 true；多形态通用物品取普通/基础变体（装饰陶罐砖版、附魔书普通附魔、普通烟花、物品展示框、河豚/热带鱼、普通药水/药箭、惰性幽匿尖啸体）为 true；6 个普通虫蚀方块 true、虫蚀深板岩 false。新快照 contentHash `cb48814d…`、SHA-256 `c17ea3be…`；`mvn test` 41 项通过；仍无玩法冒烟。

**2026-12-22 第十四轮（首次加入版本：剔除 1.20 实验性 1.21 物品）：** 用户指出重锤/沉重核心被标 `firstVersion=1.20`。根因：`compute_first_versions` 先取 mcdex 的「注册表首次出现」版本（1.20.5 等实验数据包也算），而 1.21 的试验性内容在 1.20.3/1.20.5 正式版中只藏在 `Update 1.21` 实验数据包内。按设计「首次加入取最早正式发布版本族（不含快照/预发布）」应取正常可用的 1.21。逐项读取 99 个候选的 Minecraft Wiki Java Edition History：70 个首个 Added 条目带 `experiment=Update 1.21`（含 mace、heavy_core、breeze_rod、wind_charge、crafter、trial_spawner、trial_key、vault、copper bulb/copper door/grate/trapdoor/chiseled copper 及变种、polished/chiseled/tuff 建筑块及变种、flow/guster/bolt 纹饰等），另 29 个为真正 1.20 新增（如 armadillo_scute、sniffer_egg、wolf_armor、pottery sherd、host/raiser/shaper/silence/wayfinder 纹饰、calibrated_sculk_sensor、music_disc_relic 等）。新增 `tools/knowledge/first-version-audit.json` 覆盖 70 项 → 1.21；生成器新增 `--first-version-audit` 并校验每项当前值仍为 1.20，再覆盖。新快照仅 70 个 firstVersion 1.20→1.21 + provenance/hash；1.20 计数 99→29，1.21 167→237。contentHash `b00d8d98…`、SHA-256 `88befe8c…`；`mvn test` 41 项通过（新增 mace/heavy_core 等 1.21 与真 1.20 回归、计数 29/237）。

**2026-12-22 第十五轮（地点：结块变体的掉落物应传播到结构/群系/维度）：** 用户问为何龙首不能在末地找到。维度其实已并集本维度所有结构的自然方块与容器内容；缺口是 End City 模板里放的是 `dragon_wall_head`（以及 `magenta_wall_banner`），而物品的方块形态是 `dragon_head`，旧逻辑只比较 `block_of(item)`，没有把墙挂/盆栽/墙旗等变体方块映射到它们掉落/对应的物品。生成器新增 `structure_block_item_drops`：`dragon_wall_head→dragon_head`、`*_wall_banner→*_banner`、`*_wall_sign/hanging_sign`、`wall_torch`、`*_wall_coral_fan`、`*_wall_head/skull`、`potted_X→X`、`redstone_wire→redstone`、`water_cauldron→cauldron`、`melon_stem/pumpkin_stem→种子`、`wheat→wheat+wheat_seeds`；映射到结构的 lootItems（即该结构可找到的物品）后自然传播到 biome/dimension。结果 22 个物品的地点布尔修正（无移除）：`dragon_head` 在 end_city、end_highlands/end_midlands、the_end 均 true；`magenta_banner` 同；还补回白色旗帜于掠夺者前哨、墙挂/盆栽/墙牌/墙火把/含水炼药锅等所在结构/群系/维度。其他字段不变。新快照 contentHash `4179ede7…`、SHA-256 `3d8bd347…`；`mvn test` 41 项通过（新增龙首与旗帜等回归）。

阶段门禁：

1. 用户已认可方向、给出多轮补充，并已明确批准策划案 v0.3。
2. 获准后的实现顺序与范围以该策划为准；改规则或缩范围需先取得用户确认，不能因实现方便静默偏离。
3. 旧会话「不写代码、换新会话」的限制，已由用户明确要求「按 v0.3 开始实现」解除；本阶段按获批范围写代码与测试，不再沿用旧限制。
4. 新会话继续工作时先读本文件和 [docs/design.md](docs/design.md)，并加载适用的 MGC 技能。当前状态变化时同步这里。

## 用户已经明确的当前规则

- 只有一个统一模式，1–20 个席位皆可进行；不再分单人、多人入口。不按回合轮流，所有玩家自由提问；所有确认的提问及其回答都在本局聊天栏公开；所有确认的猜测及结果也在本局聊天栏公开（开启冷却时猜测另在猜测者 actionbar 显示结果）。离线重连保留的席位也占容量。
- **题库仅含生存模式可遇见的方块与物品。** 可以取得或在正常生存世界中自然看见的才算，不要求能采集；基岩、紫水晶母岩包含，调试棒、命令方块等生存见不到的不包含。可搜索范围、别名目标、原料参数、谜底池都只取这个集合。
- 默认全局时限 10 分钟，可按房间配置为 5–20 分钟。超时所有仍留有本局席位的玩家（含离线保留席位）判负，已主动离开认输的不重复。
- 取消单人提问次数上限，多人也无总次数上限。计数器在单人和多人语境都必须保留并区分，供成就与未来更新使用；某些成就只允许在多人语境获得。
- 所有入池物品分为普通、困难、专家三级；开局前所有当前参与者投票选难度，再从获胜难度池抽谜底。开局后难度和谜底不重投不重抽。
- **允许任意时刻中途加入，并支持断网重连。** 新加入者在剩余容量内可随时进入 RUNNING 的局，获得完整快捷物品与自开局起的全部公开记录，立即可行动；断线不记负、保留席位与计数直到原截止点，重连回同一局；主动离开按认输移除席位。任何加入者都应看到完整历史，已退出或离线玩家的条目正常显示，不依赖在线查询。
- 局内快捷物品由 ItemCreator 生成并发放：0 号绿色染料打开题树，1 号指南针打开搜索并猜测，2 号书打开「问答记录」，3 号管理员上传内容的成书显示规则，4 号玻璃瓶把 5 号替换为原版牛奶桶，8 号屏障贴图的时钟打开离开二级确认。右键方块、实体和空气都应生效。
- **5 号牛奶桶是未改写的原版物品**，无自定义名称、Lore、PDC、附魔或特殊模型，可以正常饮用；喝光后变普通桶，4 号右键仍可再换为新牛奶桶。受保护快捷物品不能丢出、放入容器或合成，但 5 号喝奶是唯一允许的原版消耗，喝后的空桶仍锁在 5 号且不能装水。
- 题树是 6×9 容器；选项只能在四条边界以内。路径显示在首行中间；底左返回上级、底中时间与提问计数、底右清空。少于 8 个走疏排，多于 8 个走密排；恰好 8 个经批准按疏排处理；各层有搜索。
- 管理员可给物品添加、删除、列出别名；搜索匹配别名并持久化。别名只能指向入池物品。
- 特性至少包括可点燃、可作为燃料、可再生、可氧化、为容器、为透明方块、可被充能、可堆叠；属性至少包括数值、材质、涂蜡、去皮、颜色。颜色十六色必须完整；区分近似物品的关键属性不能省略。
- **类别边界：**「燃料」与特性「可作为燃料」同义，即熔炉接受的燃料；「工具」就是 Java 版创造模式物品栏 Tools & Utilities 的成员，不以主观用途另定义；建筑、着色、自然、功能、红石、工具与实用、战斗、食物与饮品、原材料等创造栏按 26.2 真实分类核定；其他类别可参考 26.2 真实原版标签。
- **植物**是明确清单：所有树苗、花、苔藓及苍白变种、苍白垂须、大／小垂滴叶、藤蔓、发光地衣、荷叶、萤火虫灌木、枯萎灌木、指定下界植物（垂泪藤、缠怨藤、下界苗等）；菌类、树叶、落叶不算，普通木质成品也不算。用户说可能有遗漏，须按 26.2 实际 ID 补审。
- **容器**是可包含物品的方块，基本与比较器可读装载状态的容器一致：陶罐、发射器、炼药台、讲台是；炼药锅、堆肥桶不是（此前把炼药锅列为容器已纠正）。同一集合用于「为容器」与地点里的自然容器内容；单纯奖励机制如宝库不因此被称容器。
- 地点只有结构、群系、维度三层，各层都含自然生成方块与自然生成容器内容；不枚举具体箱子。来源不沿配方或获取流程传递：原料所在群系不能自动变成成品的地点；计划保留空间包含。
- 题内搜索与「可由指定物品作为原料，经某过程获得？」的反向配方题已纳入批准的 v0.3。
- 知识库目标为 Java 版 Minecraft 26.2，所有入池物品对每个叶子谓词必须有明确真／假或确定的无法回答；知识缺口不得冒充无法回答。判定用确定性规则，不依赖自由文本理解或模型。
- 玩家可直接猜具体物品，最先被服务端受理的正确猜测获胜；不能用搜索或管理别名代替一次确认猜测。
- 测试服与正式服都保证安装 MCZJUItemCreator；快捷物品交给该插件生成，不自行拼装作为兜底。
- 工作顺序：先方向、再策划、策划获准后才写代码。

更细的最终规则、题词语义、界面槽位和验收边界见已批准的 [docs/design.md](docs/design.md)。

## 后续实现必须保持的方向

- **确定性规则引擎。** 分开「谜底物品池」「版本化知识库」「题树」。事实从 Java 版 26.2 官方注册表、组件、标签、配方、战利品、结构与明确规则层生成；逐条有依据。「无法回答」只用于确实不适用等确定语义，不用来掩盖缺数据或规则冲突。未知或冲突让构建门禁失败。
- **树状预制问题消除语句歧义，但不能消除定义歧义。** 每个词条有定义、适用集合、正反例。类别和特性优先采用 26.2 真实原版标签；不得编造标签，例如 `can_strip` 并未出现在已核对的 Paper 26.2 标签键清单中，去皮关系应从真实数据或显式规则生成。颜色完整十六色；关键区分维度必须保留，同时避免细碎地点和过度联想。
- **难度是显式元数据。** 每个入池物品恰好一个等级、三池非空；调整难度不改事实答案。开局前全员投票，票数最高者决定池，平票需有确定规则；难度和谜底都不在等待阶段提前抽定。
- **没有回合。** 所有在线席位可随时提交。服务器主线程按受理顺序串行处理，只能产生一个胜者；正确猜测先锁定结算。全局限时在同一处判定，不能依赖迟到的定时任务；到点所有仍持席位者（含离线）负。已主动离开者不重复计负。
- **计数与胜负分开，语境随席位动态变化。** 题树提问与直接猜测分别计数，保留本局值与跨局持久累计，并按事件发生时在线席位＋离线保留席位数分单人／多人桶。加入、断线保留、重连和主动退出会改变之后事件的语境，不能追溯改旧桶。仅多人成就只读取或推进多人桶；具体成就条目另行确认。
- **重连和记录独立于在线对象。** 席位表是容量、重连恢复、公开记录、计数语境的权威；不保存离线 Player 对象。完整记录每条保存行动序号、UUID、提交时名字快照、内容、回答；不查当前在线状态，不因退出或离线删除。全员暂时离线仍保留到截止点，只有所有席位主动离开或异常终止才收尾。重连不跨服务器重启。
- **快捷物品归 ItemCreator，牛奶是明确例外。** 本插件提供自己的 ItemCreator 格式 YAML，通过其 API 生成并核验带 PDC 的模板；发放每次取独立副本。0–4、8 号带 PDC；5 号是只有 material 的原版牛奶桶，不用 PDC／自定义展示，喝后普通空桶仍锁在 5 号，靠槽位＋席位识别。成书动态页由运行时填管理员上传内容。MGC 管理档案与最终收回，不在清理后向旧对象发物。
- **先保证核心闭环。** 获准后先搭骨架和可验证知识快照，再实现大厅投票、总时限、自由问答、原子结算、计数、快捷物品、题树布局、搜索、管理、中途加入与断线重连，最后完成实机验收。指定原料题不能因工期紧而静默删除，若确需缩范围先请用户重审。

## 后续实现不可越过的 MGC 约束

- 做 MGC 相关工作前加载 `mczju-game-plugin`；做 Paper 端到端验证前加载 `mczju-game-test`。涉及退出、中止、清理、实体、传送或全局状态时加载 `mgc-subplugin-safety`；查 Paper 细节加载 `minecraft-plugin-development`。技能示例必须在目标项目实际解析到的源码版本上核对。
- 依赖用 `provided`，子插件声明 `depend: [MCZJUGameCore, MCZJUItemCreator]`；Paper、MGC、ItemCreator、Maven 版本以实际解析依赖、现场版本与 POM 为准。没有 ItemCreator 的可用服务或所需模板时不能用无保护的自制物品顶上。游戏、房间和物品解析 ID 要稳定、防冲突、可作 Windows 目录名。
- 游戏与房间类提供反射所需无参构造；只通过 MGC 管理器注册、开局、结束、取消和中止，不直接调用生命周期钩子，不手改成员关系、房间状态、玩家档案或背包。玩家在局内档案就绪后才发物；最终恢复由核心处理。
- 必须核对并实现 MGC 1.7.0 的 `MidGameJoinable` 与 `AutoReconnect`。已核对的 `PlayerQuitReason` 区分 `DISCONNECT`、`COMMAND_QUIT`、`JOIN_FAIL`：断线保留本插件席位，不记负；主动退出才认输并移除。所有加入／重连、延时、异步、菜单、搜索回调生效时重新核对具体局实例、阶段、席位和角色；结束／离场／中止／停用清理幂等，高并发自由提问不能产生双胜者或在结束后继续记录。
- 插件只清理自己创建且能证明归属的资源；不广域清实体、改方块或动别人 Team。玩家计数写入持久数据时标为已修改。世界／玩家相关 API 在主线程；正则匹配等移出后回主线程校验应用。
- 若提供自己的 `config.yml`，须有带管理权限与成败反馈的重载命令，失败保留旧有效配置，并说明生效时机。当前策划无子插件 config.yml，只有 MGC 房间配置与插件业务数据（规则书、别名、`settings.json` 中的猜测辅助开关）；猜测辅助开关由 op 权限指令即时切换并持久化，保存失败保留旧值。若新增 config.yml 须补足重载约束。规则上传、别名修改须校验、持久化和向玩家反馈；规则在开局前必须存在。
- 成就是另一项需要用户确认的内容；规划统计、不先注册或实现成就定义。具体条目另行确认。语音分组：2026-12-22 第四轮用户要求已接入 MGC `VoiceGroupUtil` 全房公共语音组；游戏没有分队阵营。
- 一般不得把编译通过当作玩法通过；但用户已于 2026-12-22 明确要求：**以后改动完成后直接构建并部署即可，不用冒烟测试**（不再启动一次性 Paper／MCC 实机验证）。遵从用户的最新决定；编译与纯规则单元测试仍照常运行，交付时如实说明未做实时验证。接受 EULA 前须用户明确同意。

## 仓库约定

- 文档用简体中文，技术术语及代码标识符可用英文。保留 [mc-20-questions.md](mc-20-questions.md) 原内容，不把它改写成规则或事实来源。
- 策划 v0.3 已获批准并进入实现阶段；不要因为旧会话曾要求「不写代码」而停止。每次阶段收尾更新 [docs/verification.md](docs/verification.md)，实机未验证的内容不得写成已通过。
- 未获准的玩法选择不得因“先实现再说”落地。新发现会改变已批准规则时，先说明影响并取得决定，再同步文档与实现。
- 每阶段结束检查 `git status` 与文档状态，提交只包含该阶段获准的内容。

## 部署约定（2026-12-22 用户要求）

- **每次改动结束并完成测试后都必须部署到主服，不等待再次提醒。**
- **2026-12-22 用户进一步明确：以后部署就行，不用冒烟。** 改动完成后直接构建并部署，不再启动 `build/paper-live` 或 MCC 做冒烟；单元测试与编译仍按正常流程运行，汇报时不得把未实测内容写成已实测。
- 主服目录 `E:\MCpaper`（Paper 26.2-133、Java 25、端口 25565，RCON 关闭）。把 `target/TurtleSoup-1.0.jar` 复制到 `E:\MCpaper\plugins\TurtleSoup-1.0.jar`；覆盖前先把 `plugins/` 根目录的旧 TurtleSoup jar（包括历史 `TurtleSoup-0.1.0-SNAPSHOT.jar`）移入 `E:\MCpaper\_jar-backup\`，避免同名插件多份 jar。`E:\MCpaper\plugins\TurtleSoup\` 只是插件数据目录，不是被加载的 jar 位置。
- 可用 `tools/deploy.ps1`：它检查 25565 未监听后备份、复制、校验哈希、启动主服并等待日志就绪。主服正在运行时不能热替换（Windows 上已加载的 jar 会锁文件）：必须先优雅停服，退出进程后再运行脚本；脚本遇到正在监听会拒绝执行。
- 主服用 `E:\MCpaper\_jdk25\bin\java.exe -Xms2G -Xmx4G -jar paper-26.2-133.jar nogui`（工作目录 `E:\MCpaper`）启动并保持运行。部署后确认 `E:\MCpaper\logs\latest.log` 出现当前快照的 sha256（2026-12-22 第十五轮后为 `3d8bd347...`）、`已生成 303/303 个 ItemCreator 菜单图标模板` 与 `Done (`，且无 TurtleSoup 异常。
- `build/paper-live` 是一次性实机测试服，与主服部署无关；测试服的 Paper 实际从 `build/paper-live/plugins/` 根目录（不是 `plugins/TurtleSoup/` 子目录）加载 jar。
