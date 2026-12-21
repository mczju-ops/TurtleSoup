# TurtleSoup

以 Minecraft 物品为谜底、1–20 人自由抢答的 Paper 小游戏。TurtleSoup 以
[MCZJUGameCore 1.7.0](https://github.com/mczju-ops/MCZJUGameCore)（MGC）为子插件底座，用
MCZJUItemCreator 1.1.0 生成局内快捷物品；目标版本为 Java 版 Minecraft 26.2。

当前已按获批的[策划 v0.3](docs/design.md)实现：26.2 生存可遇见物品知识快照与覆盖门禁、单一
`turtlesoup_game` 游戏类型、全员难度投票与 5 秒倒计时、总时限、自由提问、公开问答记录、
原子猜测结算、单／多人语境计数、中途加入、断线重连、ItemCreator 快捷物品保护（含原版牛奶
饮用与空桶）、6×9 题树、正则搜索、规则书和别名管理。实现状态、已知限制与实机验证证据见
[docs/verification.md](docs/verification.md)。

## 构建

需要 JDK 25 与 Maven ≥ 3.9。POM 把 Paper 26.2、MGC 1.7.0、ItemCreator 1.1.0 都声明为
`provided`；它要求本机 Maven 仓库已安装 `io.mczju:MCZJUItemCreator:1.1.0`（由 ItemCreator
项目或现场内部仓库提供，本仓库不分发其 JAR）。

```powershell
mvn test
mvn -DskipTests package
```

产物是 `target/TurtleSoup-0.1.0-SNAPSHOT.jar`。运行时需要测试服／正式服同时安装
MCZJUGameCore 1.7.0 与 MCZJUItemCreator 1.1.0。插件启动会依次校验 Minecraft 版本 26.2、
内置知识快照格式与 SHA-256、ItemCreator 服务与全部 7 个模板；任一失败只跳过游戏注册并输出
明确错误，不会用未保护的 Material 自拼物品兜底。

## 运行配置

- MGC 游戏 ID：`turtlesoup_game`（唯一房间类型 `TurtleSoupRoom`）。
- 房间配置字段只有 `timeLimitMinutes`：默认 10，允许 5–20 的整数分钟；房间 JSON 例如
  `plugins/MCZJUGameCore/rooms/turtlesoup_game/local.json` 内容为 `{"timeLimitMinutes":10}`。
- 规则书由管理员手持成书执行 `/turtlesoup admin rule upload` 上传；
  `status` 查看、`clear` 清除。规则文件与别名文件位于插件数据目录，已在开局冻结的规则不受
  后续上传影响。
- 别名：`/turtlesoup admin alias add|remove <物品ID> <别名>`、`list [物品ID]`；也可以
  `/turtlesoup vote [普通|困难|专家]` 直接投票（省略难度时打开难度投票 Dialog）。
- 没有子插件 `config.yml`，没有成就定义，也没有 Team／语音组；MGC 自动统计
  `GAMES_PLAYED`、`PLAY_TIME_SECONDS`、`WINS`、`LOSSES` 等，本插件只上报结算事件并持久化
  自己的提问／猜测分语境计数。

## 知识快照

打包的不可变快照位于 `src/main/resources/knowledge/`。生成与核验脚本在
[tools/knowledge/](tools/knowledge/README.md)：输入是官方 26.2 数据生成器输出、官方 26.2
服务端结构模板、官方语言资源以及从 26.2 服务端类提取的运行时事实。每次生成都运行完整性
门禁：入池物品、难度三池非空、每个布尔叶都有明确真／假或确定不适用、无悬空 ID、无 26.2
之后版本泄漏；生成器同时写出 SHA-256 摘要，运行时按原始字节校验。

知识库只对默认原版 26.2 负责；因为自定义数据包修改注册表、配方或世界生成导致的事实偏差
不在保证范围内。`mc-20-questions.md` 只作为玩法灵感保留，不是事实来源。

## 主要源码位置

- `src/main/java/io/mczju/turtlesoup/knowledge`：快照读取、覆盖门禁、确定性求值与题句渲染。
- `src/main/java/io/mczju/turtlesoup/round`：难度投票、抽题、席位表、自由提交、截止点、原子
  结算、动态语境计数、完整记录与结果。
- `src/main/java/io/mczju/turtlesoup/game`：MGC 生命周期、投票倒计时、断线重连、定时与
  结算事件。
- `src/main/java/io/mczju/turtlesoup/item`：ItemCreator YAML／模板门禁、快捷物品发放与保护。
- `src/main/java/io/mczju/turtlesoup/ui` 与 `search`：原版箱子菜单／Paper Dialog／异步正则
  搜索。
- `src/main/java/io/mczju/turtlesoup/data`：规则书、别名与 MGC 玩家数据持久化。
- `src/main/resources/items/turtlesoup.yml`：快捷物品的 ItemCreator 定义（5 号只有
  `material: MILK_BUCKET`）。
