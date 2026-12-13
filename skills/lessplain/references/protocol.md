# Lessplain MCP 协议

图和教程各有增、删、查、改四个工具，另有三个共用工具。调用时直接传对象和数组。IDE 路由的外层 `projectPath` 使用目标工程根目录。返回格式为 `{ok:true,data:…}` 或 `{ok:false,error:{code,field,message,currentRevision?}}`。

下文 ID 是示例。使用工具实际返回的 ID 和版本。列表和批注查询支持 `limit=1..100` 和 `cursor`，从返回的 `nextCursor` 继续。

## 共用工具

| 工具 | 参数 | 结果 |
| --- | --- | --- |
| `lessplain_context` | 提供 `question` 冻结当前选区或图节点，或提供 `contextId` 读回 | `contextId`、冻结的 `context` 和 `sources`、可用的 `sourceId`、当前 `readerPreferences` |
| `lessplain_source_resolve` | `path`、`context`、`focus` | `sourceId` 和精确原文 |
| `lessplain_link` | `graphId`、`tutorialId`，可选 `nodeId`、`stepId` | 两端的 ID |

`path` 相对于 IDE 当前的工程根目录。`context` 必须是文件中唯一出现的连续原文，`focus` 必须在其中唯一出现。图的函数节点只关注签名，截止到函数体之前；同文件重名时扩大 `context`，`focus` 仍保留签名。调用节点关注含参数的完整调用，分支和逻辑节点关注完整代码块。教程步骤按讲解需要选字段、表达式或代码块。

~~~json
{"path":"src/Runner.kt","context":"fun run(input: Input): Result","focus":"fun run(input: Input): Result"}
~~~

同文件另有一处相同签名时，带上外层类声明定位这一处。

~~~json
{"path":"src/Runners.java","context":"class SafeRunner {\n    public Result run(Input input) {","focus":"public Result run(Input input)"}
~~~

逻辑节点的 focus 则覆盖整个分支。

~~~json
{"path":"src/Runner.kt","context":"if (ready) {\n    execute()\n}","focus":"if (ready) {\n    execute()\n}"}
~~~

为每个节点保存一个配套入口。绑定单篇教程传 `tutorialId`，绑定现有目录传 `folderPath`，两者二选一。目录路径从外到内，目录绑定不得传 `stepId`。用户要求直达文件中的一步时才传 `stepId`。省略 `nodeId` 可绑定整图。相同引用重复调用只保留一条。

~~~json
{"graphId":"graph_run","nodeId":"run","tutorialId":"tut_flow"}
~~~

~~~json
{"graphId":"graph_run","nodeId":"run","folderPath":["执行入口","执行节点细讲"]}
~~~

## 理解图

| 工具 | 参数 |
| --- | --- |
| `lessplain_graph_create` | `contextId`、`title`、完整 `graph`。可加 `parentId` 创建子图 |
| `lessplain_graph_read` | 省略 `id` 搜索列表，可传 `query`。传图 `id` 读取当前版本、图和 `sources` |
| `lessplain_graph_update` | `{id,expectedRevision,graph}`。保留节点与边 ID、顺序、端点和关系类型 |
| `lessplain_graph_delete` | `{id,expectedRevision}`，ID 必须属于根图。删除根图及其专属子图和问答 |

用户带入已有证据时，先调 `lessplain_graph_read`，参数为 `{"view":"evidence","id":"原图 ID","query":"原节点 ID"}`。该视图只返回这个节点、`citation`、主 `sourceId` 和所用源码。确认返回的 `citation` 等于用户选择的 `{recordId,revision,nodeId}`，再把 `citation` 和 `sourceId` 一起放在新图的复用节点上。原版本已变化、上游失效或目标片段不同则重新核验，不能改写 citation 来绕过校验。更新时原样保留仍有效的引用。

收到「复制单条路径」提供的材料时，先核对比较版本、变更位置和所选引用的路径与偏移。可选的 `related` 是按源码位置筛出的 `{recordId,revision,nodeId}` 候选，最多 4 条。按需使用上面的 evidence 视图核对。只分析用户选中的路径，分别写清改动、静态引用、影响推断和验证依据。缺少测试结果时写明尚未验证。

叶分组可附加 `parents:["订单","计价"]` 表示从外到内的父路径，同名叶按完整路径展示。节点只放入叶分组。

根图默认使用一个 cluster，包含所有节点。追问子图省略 clusters。建图示例中的证据可通过 `evidence:[{id,sourceId,note?,dependencySourceIds:[]}]` 提供。

读取图详情、教程列表和教程详情时，`sources` 中失效的源码条目会附加 `sourceIssue` 字符串，说明片段变化或定位失败的原因。正常条目省略该字段。旧的 `path`、`context` 和 `focus` 保留，可用来核对并重新绑定。仅修改文件中无关的位置时，仍能定位的引用不受影响。

~~~json
{"contextId":"ctx_run","title":"执行入口","graph":{"nodes":[{"id":"run","label":"准备并执行","sourceId":"src_run_signature"}],"edges":[],"clusters":[{"id":"main","label":"主流程","nodeIds":["run"]}]}}
~~~

## 教程

| 工具 | 参数 |
| --- | --- |
| `lessplain_tutorial_create` | `contextId`、`title`、`markdown`，可一次附 `diagrams`、`simulations` 和首次放置的 `folderPath` |
| `lessplain_tutorial_read` | 省略 `id` 搜索列表，可传 `query`。传教程 `id` 读正文和资源列表；用完整 ID 读资源，如 `tut_flow/simulations/cold` |
| `lessplain_tutorial_update` | 传 `id` 和 `expectedRevision`，再传 `edits`、`diagram` 或 `simulation` 中的一项 |
| `lessplain_tutorial_delete` | `{id,expectedRevision}`，使用当前正文版本，删除教程及其专属资源、批注 |

正文通过 `edits:[{find,replace}]` 定点改写，按顺序执行，每个 `find` 在当前正文必须唯一。插图和模拟各有版本，新增传 `expectedRevision:0`，更新传对应资源的版本。更新单项资源时用所属教程的 `id`，资源 ID 放进 `diagram` 或 `simulation`。用户移动或改名后的目录不因创建重试改变。

图的配套教程默认用 `folderPath:["<图标题>"]`，子图用 `["<根图标题>","<子图标题>"]`。确需拆成多篇时再追加一层节点专属目录，按阅读顺序保存该节点的文件。

批量替换用户明确授权删除的旧教程时，可在逐篇删除请求传 `pruneEmptyFolders:true`，收起本次删除后没有条目的祖先目录。

~~~json
{"id":"tut_flow","expectedRevision":0,"diagram":{"id":"delivery","graph":{"nodes":[{"id":"producer","label":"生产者"}],"edges":[]}}}
~~~

~~~json
{"id":"tut_flow","expectedRevision":0,"simulation":{"id":"cold","language":"kotlin","code":"println(1)","scenarios":[{"id":"on","label":"打印","steps":[{"highlightLines":[1],"caption":"输出","stdout":"1\n"}]}]}}
~~~

Markdown 用 `lessplain://source/sourceId` 链接真实源码，用 `![事件传递](lessplain://diagram/id)` 和 `![冷热流对照](lessplain://simulation/id)` 引用同篇教程的资源。方括号里的标题用于源码气泡的单行浮窗入口。步骤标记独占一行，后接空行和正文。标记的 ID 在教程内唯一，移动和修订时保留。背景步骤可省略 `source`。代码围栏可用 `kotlin source=src_ID`，点击时完整选中关联范围。

~~~markdown
<!-- lessplain:step start source=src_collect -->

## 开始收集

调用 collect 后执行流的生产逻辑。
~~~

## 查阅和回答问题

- 图侧用 `lessplain_graph_read` 的 `view:"questions"` 查问题，`view:"feedback"` 查缺陷反馈候选。教程侧用 `lessplain_tutorial_read` 的 `view:"annotations"`，可用 `kind:"question"` 或 `"note"` 过滤。两侧都可传 `id` 限定材料，或传 `status:"pending"` 只查待答。教程批注也可用批注 ID 单独查阅。
- 在对应的更新工具传 `{answer:{questionId,markdown,materialId?}}`。回答跟随冻结来源。只有需要时才附已保存的图或教程。教程气泡追问含 `stepId` 和 `stepSourceId`，答复归入原步骤。
- 图节点注释由用户明确指定为缺陷反馈时，向 `lessplain_graph_update` 提交 `{feedbackIds:[…]}`。提交会返回全文并移除这些反馈。普通读取保留内容。

## 版本冲突和重试

收到 `REVISION_CONFLICT` 时读回最新版本再处理。遇到 `AMBIGUOUS_SOURCE` 或 `AMBIGUOUS_FOCUS` 时修正原文范围。相同写入参数可重试。只有用户明确要求删除时才调用删除工具，成功后相同请求可以重试；旧创建或更新请求不能复活已删除内容。`PERSISTENCE_FAILED` 表示写入尚未可靠保存，`CLEANUP_PENDING` 表示教程已删除，剩余清理可在重试或重新打开项目时完成。

保存图后可从图历史或通知打开，教程可从目录或通知打开。图与教程的引用也可在 IDE 管理。
