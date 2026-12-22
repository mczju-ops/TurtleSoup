# 26.2 知识快照生成

生成器不改写运行时的官方数据，也不联网补答案；生成出的快照及其摘要随插件打包，运行时只读。

## 输入

1. **官方 26.2 数据生成器输出**（`build/mojang-generated`）：从 Mojang 正式 26.2 服务端 jar
   （SHA-256 `CDACDFB25898DE5E4B4B0E5DDCC2722F77067E46605709C2D886C000EBB63EC5`）运行：

   ```powershell
   java -DbundlerMainClass=net.minecraft.data.Main -jar mojang_26.2.jar --all --output build/mojang-generated
   ```

   生成器需要约 5 秒，产出 `reports/`（blocks、registries、默认物品组件）和 `data/`（标签、
   配方、战利品表、交易、世界生成 JSON）。

2. **官方 26.2 服务端内层 jar**：`META-INF/versions/26.2/server-26.2.jar`（解包后放到
   `build/knowledge-input/server-26.2.jar`）。用于读取 1212 个结构 NBT 模板、英文语言文件和
   运行时类。

3. **官方语言资源**：英文从服务端 jar 的 `assets/minecraft/lang/en_us.json` 读取；简体中文
   来自 Mojang 26.2 正式资源索引中的 `minecraft/lang/zh_cn.json`
   （26.2 的 SHA-1 为 `de1ae476a280886cd270351333c1f05e4ee9c5a5`）。保存为
   `build/knowledge-input/official/en_us.json` 与 `zh_cn.json`。

4. **运行时类探针**：`VanillaProbe.java` 用 26.2 官方服务端类读取数据生成器 JSON 不暴露的事实
   （创造模式物品栏成员、`FuelValues` 燃烧时间、`FireBlock.canBurn`、`WeatheringCopper`／
   `HoneycombItem`／`AxeItem` 关系、`FallingBlock`、方块遮挡标志、工具挖掘速度／正确掉落及物品
   行为覆盖）。这不会启动服务器、世界或接受 EULA。

   ```powershell
   $jdk = 'E:\MCpaper\_jdk25\bin'
   $cp = ((Get-ChildItem build/knowledge-input/bundler-libraries -Recurse -Filter *.jar | % FullName) +
          (Resolve-Path build/knowledge-input/server-26.2.jar).Path) -join ';'
   & "$jdk\javac.exe" -cp $cp -d build/vanilla-probe-classes tools/knowledge/VanillaProbe.java
   & "$jdk\java.exe" -cp "build/vanilla-probe-classes;$cp" VanillaProbe unused build/knowledge-input/vanilla-runtime.json
   ```

   `bundler-libraries` 与 `bundler-versions` 是一次解包产生的离线参考目录（位于被 `.gitignore`
   忽略的 `build/`），不来自仓库内容。

## 生成与门禁

```powershell
python tools/knowledge/generate_snapshot.py `
  --generated build/mojang-generated `
  --server-jar build/knowledge-input/server-26.2.jar `
  --runtime-json build/knowledge-input/vanilla-runtime.json `
  --zh-cn build/knowledge-input/official/zh_cn.json `
  --en-us build/knowledge-input/official/en_us.json
```

生成器输出：

- `src/main/resources/knowledge/minecraft-26.2.snapshot.json`（约 13 MB，压缩后随 jar 分发）
- 相邻的 `.sha256`（运行时按原始字节校验）
- `build/knowledge-input/snapshot-report.json`（覆盖率统计与来源哈希）

发布门禁在生成器和 `KnowledgeSnapshot` 运行时读取器中都执行：格式／版本、三难度池非空、
布尔叶全量覆盖、仅方块谓词对非方块不可用、部分属性显式不可用、题树悬空引用、反向配方
ID、哈希与 26.2 之后版本泄漏。未知数据或冲突会让命令失败，不会静默删题。

第一轮实机调整后，生成器还负责：把 38 个具体材质工具枚举改成 6 个加速挖掘类别（剑、镐、铲、
斧、锄、剪刀）与 8 个采集类别（再加精准采集工具、空手）；前者取该类别任一材质
等级的 `destroySpeed > 1` 并集，后者按 26.2 方块 loot table（`alternatives`、`match_tool`、
`silk_touch`、`block_state_property` 等条件）与 `requiresCorrectToolForDrops`／
`isCorrectToolForDrops` 判断最高材质代表工具、精准采集（等级 1）或空手能否掉落方块本体；
每个版本族拆出先于／在／晚于三个叶子。第二轮的调整把「原版标签」类别改为收录 26.2
`data/minecraft/tags/item/` 全部 224 个标签（不再使用 allowlist，叶子可搜索／分页），并把
「题材类别」标签改为「常用类别」（ID 仍为 `subject`）；空手选项去掉了陶罐提示，图标改为
`minecraft:barrier`。生成器同时为全部题树节点与叶子写 `icon`（真实 26.2 物品 ID，303 个唯一
图标；1.1 的刷怪蛋与 barrier 为展示例外、不在生存池但在 26.2 注册表），并校验其存在。

第三轮修复 `VanillaProbe.itemUseOverrides`：`declaresMethod` 原先沿继承链走到 `Item`，命中
所有物品默认的 `Item.use`/`Item.useOn`，且把 `BlockItem.useOn` 的放置变体也算进使用，导致
1434 个物品的 `action.use` 全为 true。现只认 `Item`/`BlockItem` 以下的真实 `use`/`useOn` 重写，
并对 BlockItem 排除仅放置变体；再与 eat/drink/throw/wear 合并（修复后 1434 中 199 个为是）。
`VanillaProbe.java` 需要重新编译/运行产生 `vanilla-runtime.json`，再重跑生成器。

第十轮修复 26.2 通用名：官方把 19 个锻造模板都叫「锻造模板」、8 个旗帜图案都叫「旗帜图案」、
22 个音乐唱片都叫「音乐唱片」，猜测 UI 同名易选错（判定按 ID）。`translated_name` 现保留通用
词，并用官方 `.new`/`.desc` 拼出唯一的变体名（如「下界合金升级锻造模板」「镶铆盔甲纹饰锻造
模板」「音乐唱片（C418 - 13）」），共 49 个物品改名；并在生成时校验中英文显示名全局唯一。
重跑生成器后同步 `.sha256`、测试与文档。

第十一轮修复 `alternatives` 的概率分支：`table_bonus`/`random_chance` 只代表可能命中，不能
阻断后续回退；新增 `_loot_condition_certain`。这补回沙砾在 sword/pickaxe/shovel/axe/hoe/
shears/hand（精准采集原本就有）的「掉落本体」以及镀金黑石的镐 drop；其余分类未变。

第十二轮把 `minecraft:end_portal_frame` 加入 `renewable_exclusions`（要塞专属、不可合成、
不可破坏/移动，非可再生）；生成器仍是「默认 true + 排除名单」的兜底规则，完整可再生审计待续。

第十三轮完成可再生全量审计：`tools/knowledge/renewable-audit.json` 覆盖全部 1434 个快照物品
（1250 true / 184 false，0 未决），来源是 2026-12-22 的 Minecraft Wiki 物品/方块 infobox
`renewable` 与可再生资源列表，按 Java 26.2 正常生存判断；vault-only（129 人）按 false，
仅方块形态可再生按 wiki 计 true，多形态通用物品取普通/基础变体。生成器新增
`--renewable-audit` 参数并强制完整、布尔覆盖；旧的硬编码 `renewable_exclusions` 已移除。

第十四轮修正 firstVersion：1.20.3/1.20.5 的 Update 1.21 实验性内容（mace/heavy_core/
breeze_rod/copper bulb/trial spawner 等 70 项）之前被 mcdex 的首次出现版本记成 1.20。
新增 `first-version-audit.json` 按 `Update 1.21` 实验标记的 Wiki Java History 覆盖为 1.21，
保留真正 1.20 新增的 29 项（如 armadillo/sniffer/wolf armor、1.20 陶片与纹饰）。
生成器新增 `--first-version-audit` 并校验覆盖假设。

第十五轮地点修正：End City 模板里的 `dragon_wall_head`（墙上的龙首）破坏掉落
`dragon_head`，旧逻辑只看 `dragon_head` 方块本身。新增结构变体方块掉落映射（墙头/墙旗/
墙牌/墙火把/盆栽/红石线/含水炼药锅/瓜茎/小麦等），并把掉落物并入结构可找到物品后传播到
biome/dimension；龙首与品红色旗帜现在在末地、末地高地/中部及 End City 均为是。

## 显式审核层

所有无法直接从官方数据读取的判定都在生成器顶部以具名规则表冻结，并在生成时校验：

- `SURVIVAL_RULES`：数据生成器没有 JSON 的少量生存取得路径（如书成书、龙息、羊毛剪取等）。
- `MANUAL_STRUCTURE_BLOCKS`／`STRUCTURE_LOOT_RULES`：原版 Java 里硬编码、无模板池可追踪的
  结构（要塞、海底神殿、沙漠神殿等）方块与箱子表；模板结构走 NBT／template pool 追踪。
- `CONTAINER_BLOCKS`、`POWERABLE_BLOCKS`：容器与可被红石激活／供能方块的显式集合（26.2
  新增的铜箱、搁板等已纳入）。
- 植物主题类别由真实 26.2 标签、方块类名与显式排除清单共同冻结；不是模型推断。
- 难度是逐物品冻结的显式元数据（`difficulty()`），三池非空；不是事实值。

首次加入版本优先取 mcdex 历史目录的精确首次出现版本（1.7.2 之后）；1.14+ 与官方 mcmeta
逐版本物品注册表交叉核对；对 1.7.2 已存在的更早物品，使用 1.0 版本族作为历史下限（当前
脚本没有把 1.0–1.6 的逐版本清单数字化，这是后续来源审计项）。mcdex 的原始目录仅缓存在
`build/knowledge-input/history/`，不提交到仓库。

## 更新快照时

1. 对齐官方版本／数据版本与全部来源哈希；不要混用 26.3 或 26.4 的注册表。
2. 重跑探针与生成器，检查 `snapshot-report.json` 与 `mvn test`。
3. 更新 `docs/verification.md` 中覆盖与回归结果；不要直接手改快照 JSON。
