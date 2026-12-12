export const nodes = {
  open: { label: "打开会话", symbol: "openSession", icon: "enter", file: "SessionService", dir: "session", line: 38 },
  load: { label: "读取快照", symbol: "loadSnapshot", icon: "db", file: "SnapshotStore", dir: "storage", line: 16 },
  messages: { label: "恢复消息", symbol: "restoreMessages", icon: "message", file: "Timeline", dir: "chat", line: 25 },
  draft: { label: "恢复草稿", symbol: "restoreDraft", icon: "draft", file: "DraftStore", dir: "editor", line: 12 },
  clear: { label: "空草稿清空输入框", symbol: "orEmpty", icon: "draft", file: "DraftStore", dir: "editor", line: 13 },
} as const;
export type NodeId = keyof typeof nodes;
export const ids = Object.keys(nodes) as NodeId[];
export type Graph = "messages" | "draft" | "both";
export type Original = Exclude<Graph, "both">;
export const originals: Original[] = ["messages", "draft"];
export const records: Record<Original, { title:string; question:string; path:NodeId[]; time:string }> = {
  messages: {
    title: "历史消息如何恢复？",
    question: "打开一个会话时，消息列表从哪里拿到历史消息？",
    path: ["open","load","messages"], time: "10:24",
  },
  draft: {
    title: "输入框如何恢复草稿？",
    question: "切到另一个会话时，谁清空了上一个会话的输入框？",
    path: ["load","draft","clear"], time: "10:41",
  },
};
export const panels = ["source","history","compare","materials","tutorial","pending","import","diff","old","spec","test","queue"] as const;
export type Panel = typeof panels[number];
export type State = {
  node: NodeId;
  file: NodeId;
  panel: Panel;
  graph: Graph;
  positions: Record<Graph, NodeId>;
  semantic: boolean;
  imported: boolean;
  revised: boolean;
  tracked: boolean;
  emptySession: boolean;
  tour: boolean;
  step: number;
  finished: boolean;
  explorer: boolean;
  questions: { node:NodeId; graph:Graph; text:string }[];
  split: boolean;
  pinned: boolean;
};

export const initial: State = {
  node:"open", file:"open", panel:"history", graph:"messages", semantic:false,
  positions:{ messages:"open",draft:"load",both:"load" }, imported:false, revised:false,
  tracked:false, emptySession:false, tour:true, step:0, finished:false, explorer:false,
  questions:[], split:false, pinned:false,
};
export const storageId = "lessplain.ide.v2";

export function restore(): State {
  try {
    const raw = localStorage.getItem(storageId);
    if (!raw) {
      const previous = JSON.parse(localStorage.getItem("lessplain.project.v1") ?? "null");
      if (previous) return { ...initial, imported:previous.imported === true,
        revised:previous.revised === true, tracked:previous.tracked === true };
      return initial;
    }
    const s: State = JSON.parse(raw);
    if (s && ids.includes(s.node) && ids.includes(s.file) && panels.includes(s.panel) &&
        [...originals,"both"].includes(s.graph) && ids.includes(s.positions?.both) &&
        originals.every(g => records[g].path.includes(s.positions[g])) &&
        Number.isInteger(s.step) && s.step >= 0 && s.step <= 5 &&
        Array.isArray(s.questions) && s.questions.every(q=>q && ids.includes(q.node) && typeof q.text==="string") &&
        Object.entries(initial).every(([key,v]) => typeof s[key as keyof State] === typeof v)) return s;
  } catch { /* Browser storage may be disabled or contain a partial write. */ }
  return initial;
}

export type Action =
  | { type:"select"|"file"; node:NodeId }
  | { type:"graph"; graph:Graph }
  | { type:"panel"; panel:Panel }
  | { type:"ask"; text:string }
  | { type:"guide"; step:number }
  | { type:"semantic"|"import"|"revise"|"track"|"pause"|"resume"|"finish"|"switch"|"pin"|"split"|"empty"|"filled" };

export function graphFor(graph:Graph, node:NodeId):Graph {
  if (graph==="both" || records[graph].path.includes(node)) return graph;
  return records.messages.path.includes(node) ? "messages" : "draft";
}

export function update(s:State, a:Action):State {
  const advance = (i:number) => s.tour && s.step===i ? i+1 : s.step;
  switch(a.type) {
    case "file": return {...s, file:a.node};
    case "select": {
      const graph = graphFor(s.graph,a.node);
      return {...s, node:a.node, file:s.pinned ? s.file : a.node, graph, panel:"source",
        positions:{...s.positions,[graph]:a.node},
        step:graph==="messages" && a.node==="load" ? advance(0) : s.step};
    }
    case "graph": {
      const node = s.positions[a.graph];
      return {...s, node, file:s.pinned ? s.file : node, graph:a.graph, panel:"source",
        step:a.graph==="both" ? advance(1) : s.step};
    }
    case "panel": return {...s,panel:a.panel,emptySession:a.panel==="test" && s.panel!=="test" ? false : s.emptySession};
    case "empty": return {...s,emptySession:true};
    case "filled": return {...s,emptySession:false};
    case "semantic": return {...s,semantic:!s.semantic};
    case "import": return {...s,imported:true,panel:"diff",step:advance(2)};
    case "revise": return {...s,revised:true,panel:"diff",step:advance(3)};
    case "track": return {...s,tracked:true,panel:"queue",step:advance(4)};
    case "pin": return {...s,pinned:!s.pinned,file:s.pinned ? s.node : s.file};
    case "split": return {...s,split:!s.split,panel:"source"};
    case "ask": return {...s,questions:[...s.questions,{node:s.node,graph:s.graph,text:a.text}]};
    case "guide": {
      const panel:Panel = (["history","materials","source","diff","test","queue"] as const)[a.step];
      const graph = a.step < 2 ? "messages" : "both";
      const node = a.step===0 ? "open" : "load";
      return {...s,panel,graph,node,file:node,positions:{...s.positions,[graph]:node},
        step:a.step,finished:false,tour:true,split:false,pinned:false,semantic:false,emptySession:false};
    }
    case "finish": return {...s,tour:false,finished:true};
    case "pause": return {...s,tour:false};
    case "resume": return {...s,tour:true};
    case "switch": return {...s,explorer:!s.explorer};
  }
}
