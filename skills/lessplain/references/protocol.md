# Lessplain MCP 协议

共六个工具，分别用于冻结来源、解析源码以及图的增删查改。调用时直接传对象和数组。IDE 路由的外层 `projectPath` 使用目标工程根目录。返回格式为 `{ok:true,data:…}` 或 `{ok:false,error:{code,field,message,currentRevision?}}`。

下文 ID 是示例。使用工具实际返回的 ID 和版本。列表和批注查询支持 `limit=1..100` 和 `cursor`，从返回的 `nextCursor` 继续。

## 共用工具

| 工具 | 参数 | 结果 |
| --- | --- | --- |
| `lessplain_context` | 提供 `question` 冻结当前选区或图节点，或提供 `contextId` 读回 | `contextId`、冻结的 `context` 和 `sources`、可用的 `sourceId` |
| `lessplain_source_resolve` | `path`、`context`、`focus` | `sourceId` 和精确原文 |

`path` 相对于 IDE 当前的工程根目录。`context` 必须是文件中唯一出现的连续原文，`focus` 必须在其中唯一出现。图的函数节点只关注签名，截止到函数体之前；同文件重名时扩大 `context`，`focus` 仍保留签名。调用节点关注含参数的完整调用，分支和逻辑节点关注完整代码块。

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

## 理解图

| 工具 | 参数 |
| --- | --- |
| `lessplain_graph_create` | `contextId`、`title`、完整 `graph`。可加 `parentId` 指定记录归属，省略时为可独立打开的根图 |
| `lessplain_graph_read` | 省略 `id` 搜索列表，可传 `query`。传图 `id` 读取当前版本、图和 `sources` |
| `lessplain_graph_update` | `{id,expectedRevision,graph}`。保留节点与边 ID、顺序、端点和关系类型 |
| `lessplain_graph_delete` | `{id,expectedRevision}`，ID 必须属于根图。删除根图及其专属子图和问答 |

用户带入已有证据时，先调 `lessplain_graph_read`，参数为 `{"view":"evidence","id":"原图 ID","query":"原节点 ID"}`。该视图只返回这个节点、`citation`、主 `sourceId` 和所用源码。确认返回的 `citation` 等于用户选择的 `{recordId,revision,nodeId}`，再把 `citation` 和 `sourceId` 一起放在新图的复用节点上。原版本已变化、上游失效或目标片段不同则重新核验，不能改写 citation 来绕过校验。更新时原样保留仍有效的引用。

收到「复制单条路径」提供的材料时，先核对比较版本、变更位置和所选引用的路径与偏移。可选的 `related` 是按源码位置筛出的 `{recordId,revision,nodeId}` 候选，最多 4 条。按需使用上面的 evidence 视图核对。只分析用户选中的路径，分别写清改动、静态引用、影响推断和验证依据。缺少测试结果时写明尚未验证。

图历史只列根记录。节点追问层级还要有问题 ID 和冻结的来源节点。创建工具的 `parentId` 不提供这两项。主动组织多张学习图时，按[分层阅读](project-reading.md)保存可独立检索的根图，在共用片段上用 `citation` 关联。已存在的待答问题可用 `answer.materialId` 引用相关图。

叶分组可附加 `parents:["订单","计价"]` 表示从外到内的父路径，同名叶按完整路径展示。节点只放入叶分组。

根图默认使用一个 cluster，包含所有节点。追问子图省略 clusters。`node.detailFiles` 为按序切换的讲解文件，文件内的 `steps` 是按序显示的条目。文件 ID 在节点内唯一，条目 ID 在文件内唯一。条目 `evidenceId` 必须属于当前节点，省略时使用节点主定位。完整图更新时保留已有讲解，显式传 `[]` 关闭讲解。旧图未传该字段时，按 `evidenceIds` 顺序将非空 `note` 合成一篇。证据通过 `evidence:[{id,sourceId,note?,dependencySourceIds:[]}]` 提供。

读取图详情时，`sources` 中失效的源码条目会附加 `sourceIssue` 字符串，说明片段变化或定位失败的原因。正常条目省略该字段。旧的 `path`、`context` 和 `focus` 保留，可用来核对并重新绑定。仅修改文件中无关的位置时，仍能定位的引用不受影响。

~~~json
{
  "contextId": "ctx_run",
  "title": "执行入口",
  "graph": {
    "nodes": [
      {
        "id": "run",
        "label": "准备并执行",
        "sourceId": "src_run_signature",
        "evidenceIds": [
          "check",
          "call"
        ],
        "detailFiles": [
          {
            "id": "entry",
            "title": "进入条件",
            "steps": [
              {
                "id": "ready",
                "title": "检查状态",
                "body": "只有 ready 为真才会调用 execute。",
                "evidenceId": "check"
              },
              {
                "id": "invoke",
                "title": "执行任务",
                "body": "检查通过后，调用 execute 执行任务。",
                "evidenceId": "call"
              }
            ]
          },
          {
            "id": "skip",
            "title": "跳过执行",
            "steps": [
              {
                "id": "guard",
                "title": "条件不满足",
                "body": "ready 为假时直接跳过调用。",
                "evidenceId": "check"
              }
            ]
          }
        ]
      }
    ],
    "edges": [],
    "evidence": [
      {
        "id": "check",
        "sourceId": "src_ready"
      },
      {
        "id": "call",
        "sourceId": "src_execute"
      }
    ],
    "clusters": [
      {
        "id": "main",
        "label": "主流程",
        "nodeIds": [
          "run"
        ]
      }
    ]
  }
}
~~~

## 查阅和回答问题

- 用 `lessplain_graph_read` 的 `view:"questions"` 查问题，`view:"feedback"` 查反馈候选。传 `id` 限定图，传 `status:"pending"` 只查待答。
- 用 `lessplain_graph_update` 传 `{answer:{questionId,markdown,materialId?}}`。回答跟随冻结来源，`materialId` 可引用已有图。
- 图节点注释由用户明确指定为缺陷反馈时，向 `lessplain_graph_update` 提交 `{feedbackIds:[…]}`。提交会返回全文并移除这些反馈。普通读取保留内容。

## 版本冲突和重试

收到 `REVISION_CONFLICT` 时读回最新版本再处理。遇到 `AMBIGUOUS_SOURCE` 或 `AMBIGUOUS_FOCUS` 时修正原文范围。相同写入参数可重试。只有用户明确要求删除时才调用删除工具，成功后相同请求可以重试；旧创建或更新请求不能复活已删除内容。

保存图后可从图历史或通知打开。
