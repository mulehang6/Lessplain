# Lessplain MCP 协议

共六个工具，分别用于冻结来源、解析源码以及图的增删查改。调用时直接传对象和数组。IDE 路由的外层 `projectPath` 使用目标工程根目录。返回格式为 `{ok:true,data:…}` 或 `{ok:false,error:{code,field,message,currentRevision?,childId?}}`。

下文 ID 是示例。使用工具实际返回的 ID 和版本。列表和批注查询支持 `limit=1..100` 和 `cursor`，从返回的 `nextCursor` 继续。

## 共用工具

| 工具 | 参数 | 结果 |
| --- | --- | --- |
| `lessplain_context` | 提供 `question` 冻结当前选区或图节点，或提供 `contextId` 读回 | `contextId`、冻结的 `context` 和 `sources`、可用的 `sourceId` |
| `lessplain_source_resolve` | `path`、`context`、`focus`，比较图可加 `commit` | `sourceId` 和精确原文 |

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
| `lessplain_graph_create` | `contextId`、`title`、完整 `graph`。普通展开加 `expandFrom`。根图省略它和旧版 `parentId`。答复问题时加 `questionId`。可指定 `basis` |
| `lessplain_graph_read` | 省略 `id` 搜索列表，可传 `query`。传图 `id` 读取当前版本、图、`sources`、`expansions` 及可用的 `basis`、`expandFrom` |
| `lessplain_graph_update` | `{id,expectedRevision,graph}`。保留节点与边 ID、顺序、端点和关系类型。向普通子图追加独立区域时以 `appendRegion` 替代 `graph`。答复问题时加 `questionId`。两者均可传 `basis` |
| `lessplain_graph_delete` | `{id,expectedRevision}`，ID 必须属于根图。删除根图及其专属子图和问答 |

用户带入已有证据时，先调 `lessplain_graph_read`，参数为 `{"view":"evidence","id":"原图 ID","query":"原节点 ID"}`。该视图只返回这个节点、`citation`、主 `sourceId` 和所用源码。确认返回的 `citation` 等于用户选择的 `{recordId,revision,nodeId}`，再把 `citation` 和 `sourceId` 一起放在新图的复用节点上。原版本已变化、上游失效或目标片段不同则重新核验，不能改写 citation 来绕过校验。更新时原样保留仍有效的引用。

### 普通展开

根图从图历史进入。普通子图使用父记录的真实 ID、当前整数 revision、类型 node 或 edge 和来源 ID。旧版 parentId 表达归属，citation 表达证据复用。主动创建普通下层时可继续使用本轮提问的 contextId。无源码的来源允许 sources 为空。

先创建概览。概念节点必须显式指定 kind，不能携带 sourceId、citation、非空 evidenceIds 或非空 detailFiles。源码节点需要有效 sourceId 或有效证据。两类可混排。不要用 placeholder 代替缺失的源码。对概念节点调用 evidence 视图会得到 NO_EVIDENCE。

~~~json
{"contextId":"ctx_publish","title":"文章怎样进入搜索结果","graph":{
  "nodes":[{"id":"save","label":"保存文章","kind":"concept"},{"id":"index","label":"更新搜索索引","kind":"concept"}],
  "edges":[{"id":"sync","from":"save","to":"index","relation":"data_flow","label":"同步程序读取变更"}]
}}
~~~

用 lessplain_graph_read 传 `{"id":"r1"}`。假设返回的父记录 ID 为 r1、revision 为 1，分两次调用 lessplain_graph_create。示例只演示参数，具体行为须以目标项目为准。

~~~json
{"contextId":"ctx_publish","title":"保存时检查什么","expandFrom":{"recordId":"r1","revision":1,"kind":"node","id":"save"},"graph":{
  "nodes":[{"id":"check","label":"校验发布权限","sourceId":"src_check"},{"id":"write","label":"保存新版本","kind":"concept"}],
  "edges":[{"id":"allow","from":"check","to":"write","condition":"允许发布"}],
  "clusters":[{"id":"publish","label":"授权后保存","nodeIds":["check","write"]}]
}}
~~~

~~~json
{"contextId":"ctx_publish","title":"变更怎样到达索引","expandFrom":{"recordId":"r1","revision":1,"kind":"edge","id":"sync"},"graph":{
  "nodes":[{"id":"event","label":"读取已提交的文章变更","kind":"concept"},{"id":"doc","label":"按文章 ID 更新索引文档","kind":"concept"}],
  "edges":[{"id":"apply","from":"event","to":"doc","relation":"data_flow","label":"传递 ID 与新标题"}]
}}
~~~

读回父图，`expansions` 每项包含 `origin`（与创建时的 expandFrom 同形）和 `childId`。子图详情有 `expandFrom`。按父图、入口类型和 ID 查找，父图修改文字后仍能打开旧下层。重复创建同一入口得到 ALREADY_EXISTS 时用 error.childId 读回。父版本已变化时收到 REVISION_CONFLICT 和 currentRevision，先核对改动，不能只换版本号重试。入口不存在时检查 NOT_FOUND 的 field。普通展开不占用追问。

同一入口后来有完全独立的问题时，按子图 ID 调用 lessplain_graph_update。一次只传 graph、appendRegion、feedbackIds 之一。appendRegion 只写新区域，要求新节点、连线、证据、分组使用各自未占用的 ID。新增分组必须覆盖新节点，不能引用旧区域的节点或证据。旧区未分组时插件按原图标题将其归成一组。成功后仍是同一张子图，revision 增加。原图和原有下层保留。

~~~json
{"id":"child_sync","expectedRevision":1,"appendRegion":{
  "nodes":[{"id":"retry","label":"失败后按退避时间重试","kind":"concept"}],"edges":[],
  "clusters":[{"id":"errors","label":"写入失败时怎么办","nodeIds":["retry"]}]
}}
~~~

### 版本来源

分析固定提交传 `{"kind":"commit","commit":"完整提交ID"}`，比较两个提交传 `{"kind":"comparison","base":"完整基准ID","head":"完整目标ID"}` 作为 basis。使用本仓库解析出的完整小写 Git ID。新图省略则记录 workspace。修订比较图时省略 basis 沿用原比较区间。返回的 savedAt 是毫秒时间戳，工作区可能有 commit 和 dirty。未知字段可缺省，旧图可无 basis。图 revision、Git 提交 ID 与锚点文件版本用途不同。固定提交也不能用已删除的旧源码伪造当前定位。

### 变更概览

“先看整个分支做了什么”时，用 `lessplain_graph_create` 一次提交概览。替换示例中的上下文和完整提交 ID。每个 `change` 至少有一侧非空，前后内容须有区别。标签写变化对象，before 和 after 说同一件事。单侧省略缺失字段。概念节点点选时不跳到代码。

~~~json
{"contextId":"ctx_search","title":"搜索体验的变化","basis":{"kind":"comparison","base":"完整基准ID","head":"完整目标ID"},"graph":{
  "nodes":[
    {"id":"match","kind":"concept","label":"搜索范围","change":{"before":"只查标题","after":"同时查标题和正文"}},
    {"id":"filter","kind":"concept","label":"筛选结果","change":{"after":"可按更新时间筛选"}},
    {"id":"limit","kind":"concept","label":"翻页限制","change":{"before":"只能查看前十页"}}
  ],
  "edges":[]
}}
~~~

读回核对 graph.nodes[].change 和空 sources。继续讲其中一项的实现时，以对应节点为 expandFrom，保留同一 basis。源码节点也可附 change，仍需各自的有效定位。

### 变更源码

比较图中有源码的节点、细讲、连线依据和依赖均须匹配 base 或 head 的文件版本。解析源码时加 `commit`，可读取工作区已经没有的文件。省略时按当前 IDE 文档解析。以下两次调用分别取旧值和新值，实际提交时替换示例 ID 和原文。

~~~json
{"path":"src/Policy.kt","commit":"完整基准ID","context":"val retries = 2","focus":"2"}
~~~

~~~json
{"path":"src/Policy.kt","commit":"完整目标ID","context":"val retries = 4","focus":"4"}
~~~

将返回的两个 sourceId 分别放进证据 `before` 和 `after`。节点可引用目标版，细讲的两条 step 分别引用 `before` 和 `after`。IDE 按文件版本选择对应一侧，两侧内容相同时默认使用目标版。版本或上下文不匹配时重新取证。

### 分组和源码细讲

叶分组可附加 `parents:["订单","计价"]` 表示从外到内的父路径，同名叶按完整路径展示。节点只放入叶分组。

根图和普通子图可省略 clusters，也可提供完整分组。旧版追问子图省略 clusters。`node.detailFiles` 为按序切换的讲解文件，文件内的 `steps` 是按序显示的条目。文件 ID 在节点内唯一，条目 ID 在文件内唯一。新建或修订细讲时，每条显式填写当前节点 `evidenceIds` 中的一个 `evidenceId`。解析该证据时，`focus` 优先定位字段、参数或子表达式，最长一行。`context` 可以跨行。需要串读几行才能讲清的行为放到节点里。旧图的条目省略 `evidenceId` 时会回落到节点主定位。完整图更新时保留已有讲解，显式传 `[]` 关闭讲解。旧图未传该字段时，按 `evidenceIds` 顺序将非空 `note` 合成一篇。证据通过 `evidence:[{id,sourceId,note?,dependencySourceIds:[]}]` 提供。

读取图详情时，`sources` 中失效的源码条目会附加 `sourceIssue` 字符串，说明片段变化或定位失败的原因。正常条目省略该字段。旧的 `path`、`context` 和 `focus` 保留，可用来核对并重新绑定。仅修改文件中无关的位置时，仍能定位的引用不受影响。

下面的 `src_ready` 聚焦条件里的 `ready`，`src_execute` 聚焦调用中的 `execute()`。两者的 `context` 都可以包含完整的条件块。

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
- 连线注释的 `graphContext.edgeSource` 冻结 `edge`、`fromLabel`、`toLabel` 和 `evidence`，同一上下文还包含 `recordId`、`recordRevision` 和 `staticPath`。用注释的 `questionId` 回答。
- 用 `lessplain_graph_update` 传 `{id,expectedRevision,graph,questionId}` 修订原图或原入口已有的子图。向普通子图补独立区域时可用 `appendRegion` 替代 `graph`。
- 需要新建下层时，向 `lessplain_graph_create` 传 `{contextId,questionId,title,graph,expandFrom}`。使用原注释的冻结 `contextId`。`expandFrom` 指定原节点或连线及父图当前版本。独立源码问题创建根图时省略 `expandFrom`。
- 图与问题在同一个事务中保存。成功后原问题返回 `status:"answered"`，`resolution:{recordId,revision}` 记录答复所在图和版本。保存失败可以重新读回再提交。已用旧文字方式答复的问题可以使用原 ID 补成图答复。
- 图节点注释由用户明确指定为缺陷反馈时，向 `lessplain_graph_update` 提交 `{feedbackIds:[…]}`。提交会返回全文并移除这些反馈。普通读取保留内容。

## 版本冲突和重试

收到 `REVISION_CONFLICT` 时读回最新版本再处理。遇到 `AMBIGUOUS_SOURCE` 或 `AMBIGUOUS_FOCUS` 时修正原文范围。相同写入参数可重试。只有用户明确要求删除时才调用删除工具，成功后相同请求可以重试；旧创建或更新请求不能复活已删除内容。

从图历史打开根图，沿节点或连线进入下层，结果通知可直达对应记录。
