import snapshot from "./snapshot.json";

export type FileName = keyof typeof snapshot;
export type Step = [line: number, title: string, text: string];
export type Point = {
  id: string; title: string; file: FileName; line: number; group: string; role: string;
  lesson?: {folder: string; chapters: {file?: string; title: string; steps: Step[]}[]};
  question?: string;
};
const git = "RevisionDiff.kt", dock = "ChangeDock.kt", match = "Change.kt";
export const flow: Point[] = [
  {id:"start", title:"点击「比较」", file:dock, line:25, group:"比较入口", role:"入口",
    lesson:{folder:"从工具窗口开始",chapters:[{title:"选定比较范围",steps:[
      [22,"读入两次提交","上面的基准和目标可以来自分支，也可以是短提交号。试试右上角的「工具 → 变更」。"],
      [25,"把当前图传进去","除了两个版本，还传了 record.graph。换一张图，关注的源码就可能不同。"],
    ]}]}},
  {id:"versions", title:"固定两次提交", file:git, line:82, group:"比较入口", role:"准备",
    lesson:{folder:"版本与路径",chapters:[{title:"固定版本",steps:[
      [82,"先解析两个版本","将两个名称各解析一次。哪怕分支稍后移动，本次比较仍使用这两个提交。"],
      [31,"只接受有效提交","rev-parse 确认输入能解析成提交，再返回完整的对象 ID。"],
    ]}]}},
  {id:"files", title:"找出有改动的文件", file:git, line:85, group:"读取 Git 变更", role:"准备",
    question:"文件名里有空格，Git 怎么区分路径？",
    lesson:{folder:"读取 Git 变更",chapters:[
      {title:"先筛文件，再读补丁",steps:[
        [83,"图里涉及哪些文件？","先从节点和它引用的证据拿到源码路径。多个节点落在同一文件时，只保留一份路径。"],
        [85,"一次查出变动路径","changedBlobs 只查图中涉及的文件。返回的表用路径做键，值是文件变更前后的两个 Git 对象 ID。"],
        [87,"跳过未变化的文件","查不到这条路径就返回空列表。这个文件不会再启动一次 Git 去取补丁。"],
      ]},
      {title:"为什么要分批？",steps:[
        [74,"控制命令长度","路径太多时，先发出已经攒好的那一批，给 Windows 命令行参数和引号留出空间。"],
        [78,"处理最后一批","循环结束时，最后几条路径可能还没达到上限，这里会把它们一起送出去。"],
      ]},
      {title:"读懂 Git 的输出",steps:[
        [59,"只看当前项目","--relative 让子目录成为路径起点，避免把上级仓库的路径误当成项目内文件。"],
        [60,"把文件名完整留下","-z 用零字符区分字段。文件名里即使有空格或换行，也能原样读回来。"],
        [63,"每次读取一对字段","第一段是文件的变更信息，第二段才是路径，所以循环每次向前移动两格。"],
        [66,"给路径配上对象 ID","用路径作键，依次保存修改前和修改后的文件对象 ID，后面可以直接读两侧内容。"],
      ]},
      {title:"新增和删除怎么办？",steps:[
        [92,"按对象 ID 取正文","构造快照时分别读取变更前和变更后的文件内容。新增或删除时，其中一侧没有文件。"],
        [49,"缺失的一侧留空","Git 用全零的对象 ID 表示该版本不存在这个文件。这里直接返回空字符串。"],
        [50,"读取存在的一侧","有真实对象时，才调用 cat-file 读取内容，同时检查是否为文本。"],
      ]},
    ]}},
  {id:"patch",title:"按改动块读取补丁",file:git,line:88,group:"读取 Git 变更",role:"读取",
    lesson:{folder:"读取 Git 变更",chapters:[{title:"一个块有多大？",steps:[
      [88,"拿掉相邻的上下文","--unified=0 只留下真正发生变化的行。连续修改仍可能合在一个块里。"],
      [91,"跳过没有文本块的差异","Git 返回的补丁中找不到改动块标记，就没有可与源码行匹配的范围。"],
    ]}]}},
  {id:"locate",title:"找回源码所在的版本",file:match,line:16,group:"匹配源码",role:"匹配",
    lesson:{folder:"匹配源码",chapters:[{title:"同一行的两个版本",steps:[
      [16,"判断应该看哪一侧","根据保存源码时的文件版本，选择旧文件或新文件。两边都对不上就不猜。"],
      [36,"检查上下文是否唯一","同一段文字出现两次时，行号相近也不能证明它就是原来的那一处。"],
      [37,"只取关注的行","外围文字帮助定位。真正决定改动是否有关的，是 focus 覆盖的行。"],
    ]}]}},
  {id:"hit",title:"把改动关联到节点",file:git,line:100,group:"匹配源码",role:"匹配",
    question:"同一段代码被多个节点引用，会丢掉谁吗？",
    lesson:{folder:"匹配源码",chapters:[
      {file:"建立源码索引",title:"从图中取出引用",steps:[
        [83,"把节点和源码配对","每条记录都保留节点 ID。同一段源码可以被不同节点引用。"],
        [84,"先按文件归组","统一路径分隔符，让同一个文件的锚点落在一起。"],
      ]},
      {file:"建立源码索引",title:"复用定位结果",steps:[
        [93,"合并相同锚点","用锚点分组，组内留下全部引用它的节点 ID。"],
        [94,"共享同一段行范围","定位成功时，得到行范围和一组 ID。未定位到的引用不会参与接下来的相交判断。"],
        [96,"保留图上的原顺序","多个引用可能来自同一节点。先按出现顺序去重，稍后用来排列命中结果。"],
      ]},
      {file:"判断改动归属",title:"拆解改动块",steps:[
        [90,"找到补丁中的块头","每一行 @@ 标记都描述一次局部修改。一个文件里可以有很多个块。"],
        [98,"取出两侧的范围","分别得到旧版起始行、删除行数、新版起始行和新增行数。"],
        [99,"补齐省略的行数","只有一行时 Git 可以省略数量，因此没写数量时按一行计算。"],
      ]},
      {file:"判断改动归属",title:"把节点放回图中",steps:[
        [100,"收集命中节点","拿每个改动块与已定位的行范围求交集。只要有重叠，就收下这些节点的 ID。"],
        [101,"按原图的顺序返回","用命中集合过滤原有顺序，避免重复，同时让每次查看的顺序保持一致。"],
      ]},
    ]}},
  {id:"filter",title:"区分问题内和同文件其他",file:match,line:61,group:"显示结果",role:"结果",
    lesson:{folder:"显示结果",chapters:[{title:"为何还有其他变更？",steps:[
      [61,"按命中列表过滤","有节点认领的块进入「问题内」。没有节点的块仍可在「同文件其他」查看。"],
    ]}]}},
  {id:"test",title:"核对新增与删除",file:"RevisionDiffTest.kt",line:41,group:"回归验证",role:"验证",
    lesson:{folder:"回归验证",chapters:[{title:"特殊路径与空结果",steps:[
      [41,"只剩下两个文件","测试把文件换了名字。关闭重命名识别后，Git 把它们当作新增和删除，未变文件被跳过。"],
      [47,"比较相同的提交","两边都选 HEAD 时应得到空列表，可在「变更」里实际试试。"],
    ]}]}},
];

export const questions: Record<string,Point[]> = {
  files:[
    ["raw","用零字符分隔路径",60],["split","按分隔符切开结果",61],
    ["validate","检查元数据和路径成对出现",62],["pair","保留完整路径和对象 ID",66],
  ].map(([id,title,line])=>({id:String(id),title:String(title),line:Number(line),file:git,group:"解析 Git 输出",role:"读取"})),
  hit:[
    ["collect","按相同的源码锚点归组",93],["ids","保留整组节点 ID",94],
    ["unique","汇总并去重",100],["order","按原图顺序还原",101],
  ].map(([id,title,line])=>({id:String(id),title:String(title),line:Number(line),file:git,group:"复用定位结果",role:"匹配"})),
};
export const views = ["原图","目录","文件","流程角色"] as const;
export type View = typeof views[number];
export function groupOf(p: Point, view: View) {
  switch(view) {
    case "目录": return p.file.endsWith("Test.kt") ? "src/test · explore" : "src/main · explore";
    case "文件": return p.file;
    case "流程角色": return p.role;
    default: return p.group;
  }
}
export function groupsFor(points:Point[],view:View) {
  const result = new Map<string,Point[]>();
  for (const p of points) {
    const name = groupOf(p,view);
    if (!result.has(name)) result.set(name,[]);
    result.get(name)!.push(p);
  }
  return [...result];
}

// 原型冻结四个文件的 3982516 正文及 49ee722 → 3982516 的零上下文改动块。
export const sources = snapshot;
export type Revision = {name:string; hash:string; summary:string; group:string; version:0|1|2};
export const refs:Revision[] = [
  {name:"HEAD",hash:"4769c18",summary:"升级 Gradle 与平台设置插件",group:"当前分支",version:2},
  {name:"HEAD~1",hash:"4f54cb4",summary:"记录冷开、布线与历史查询实测",group:"当前分支",version:2},
  {name:"codex-cloud/lessplain-islands",hash:"4769c18",summary:"当前分支",group:"本地分支",version:2},
  {name:"main",hash:"d654559",summary:"新增项目理解与审查工作区",group:"本地分支",version:0},
  {name:"3982516",hash:"3982516",summary:"批量查询 Git 变更并复用证据定位",group:"提交",version:2},
  {name:"49ee722",hash:"49ee722",summary:"优化跨组布线与首图性能",group:"提交",version:1},
  {name:"153ad26",hash:"153ad26",summary:"按改动块审查并核验引用偏移",group:"提交",version:1},
];
export type Hunk = {file:FileName; before:string[]; after:string[]; line:number; points:Point[]};
export function compare(base:Revision, target:Revision):Hunk[] {
  if (base.version===target.version) return [];
  const reverse = base.version>target.version;
  const newest = Math.max(base.version,target.version);
  const fromEmpty = !base.version || !target.version;
  const result:Hunk[]=[];
  for (const file of Object.keys(snapshot) as FileName[]) {
    const {lines,hunks}=snapshot[file];
    const current = lines.slice();
    if (newest===1) {
      for (const h of hunks.slice().reverse()) current.splice(h.start,h.count,...h.removed);
    }
    const blocks = fromEmpty ? [{start:0,count:current.length,removed:[]}] : hunks;
    let offset=0;
    for (const {start,count,removed} of blocks) {
      if (!count&&!removed.length) continue;
      const added = current.slice(start,start+count);
      const points=flow.filter(p=>p.file===file && (newest===2 || !hunks.length) && p.line>start && p.line<=start+count);
      const useOldLine = reverse ? removed.length>0 : count===0;
      result.push({file,before:reverse?added:removed,after:reverse?removed:added,
        line:1+start+(useOldLine?offset:0),points});
      offset+=removed.length-count;
    }
  }
  return result;
}
