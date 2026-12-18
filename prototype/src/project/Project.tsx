import { useEffect, useReducer, useState } from "react";
import Explorer from "../App";
import { Canvas, Compare, History, type Props } from "./Canvas";
import { Code } from "./Code";
import { Guide, lesson } from "./Guide";
import { Icon } from "./Icon";
import { Inspector } from "./Inspector";
import { nodes, records, restore, storageId, update, type NodeId } from "./model";

const files:NodeId[]=["open","load","messages","draft"];

function ProjectTree({state:s,send}:Props) {
  const [folded,setFolded]=useState<string[]>([]);
  const toggle=(name:string)=>setFolded(f=>f.includes(name)?f.filter(x=>x!==name):[...f,name]);
  const groups = s.semantic ? [["open","load","messages"],["draft"]] as NodeId[][] : files.map(id=>[id]);
  return <aside className="project-tree-ide scroll">
    <button data-target="semantic" onClick={()=>send({type:"semantic"})} title="切换项目目录与功能视图">
      <strong>{s.semantic?"项目 · 按功能":"项目"}</strong><Icon name="down" size={14}/>
    </button>
    <button aria-expanded={!folded.includes("root")} onClick={()=>toggle("root")}>
      <Icon name={folded.includes("root")?"next":"down"} size={14}/><Icon name="folder"/>mulehang-agent
    </button>
    {!folded.includes("root") && <>
      {!s.semantic && <div className="tree-label"><Icon name="down" size={14}/><Icon name="folder"/>shared</div>}
      {groups.map((group,i)=>{
        const name=s.semantic?["打开会话","编辑草稿"][i]:nodes[group[0]].dir;
        return <div className={s.semantic?"feature-group":"folder-group"} key={name}>
          <button aria-expanded={!folded.includes(name)} onClick={()=>toggle(name)}>
            <Icon name={folded.includes(name)?"next":"down"} size={13}/><Icon name={s.semantic?"layers":"folder"}/>{name}
          </button>
          {!folded.includes(name)&&group.map(id=><button key={id} className="kt-file" title={nodes[id].dir+"/"+nodes[id].file+".kt"}
            aria-pressed={nodes[s.file].file===nodes[id].file && !["diff","test","old","queue"].includes(s.panel)}
            onClick={()=>{send({type:"file",node:id});if(!["history","source","compare","tutorial"].includes(s.panel))send({type:"panel",panel:"source"});}}>
            <i/>{nodes[id].file}.kt</button>)}
        </div>;
      })}
      {s.semantic && <small>暂无分析记录</small>}
      {["plugins","infra"].map(name=><div key={name} className="tree-label"><Icon name="folder"/>{name}</div>)}
    </>}
  </aside>;
}

function Tutorial({state:s,send}:Props) {
  const path=s.graph==="both"?["open","load","messages","draft","clear"] as NodeId[]:records[s.graph].path;
  return <section className="lessons scroll">
    <h3><Icon name="book"/>教程目录</h3>
    <p>读懂会话恢复 · 点击步骤看源码讲解</p>
    {path.map((n,i)=><button aria-pressed={s.file===n} key={n}
      onClick={()=>{send({type:"select",node:n});send({type:"file",node:n});if(!s.split)send({type:"panel",panel:"tutorial"});}}>
      {i+1}. {nodes[n].label}<code>{nodes[n].file}.kt:{nodes[n].line}</code>
    </button>)}
    {!s.split && <button onClick={()=>send({type:"panel",panel:"source"})}><Icon name="back"/>回到图节点</button>}
  </section>;
}

function Pending({state,send}:Props) {
  const [result,setResult]=useState("");
  const questions=state.questions.map(q=>
    (q.graph==="both"?"组合图":records[q.graph].title)+" · main · "+nodes[q.node].file+".kt:"+nodes[q.node].line+"\n"+q.text);
  return <section className="history scroll"><h2>待发清单</h2>
    {!questions.length && <p>右键点击图节点，选择「在此追问」。</p>}
    {questions.map((q,i)=><button className="record" key={i} onClick={()=>{
      const entry=state.questions[i];send({type:"graph",graph:entry.graph});send({type:"select",node:entry.node});
    }}>{q}</button>)}
    {!!questions.length && <button onClick={async()=>{
      const value=questions.join("\n\n");
      try{await navigator.clipboard.writeText(value);setResult("已复制，请粘贴给你的 Agent。");}
      catch{setResult(value);}
    }}>复制全部问题</button>}
    {result && <textarea readOnly value={result} onFocus={e=>e.target.select()}/>}
    <button onClick={()=>send({type:"panel",panel:"source"})}>返回理解图</button>
  </section>;
}

function Understanding({state,send}:Props) {
  const p=state.panel;
  const props={state,send};
  return <aside className="understanding">
    <header><strong>Understanding</strong>
      <button title="打开图历史" aria-label="打开图历史" aria-pressed={p==="history"} onClick={()=>send({type:"panel",panel:"history"})}><Icon name="graph"/>图历史</button>
      <button title="教程目录" aria-label="教程目录" aria-pressed={p==="tutorial"} onClick={()=>send({type:"panel",panel:"tutorial"})}><Icon name="book"/></button>
      <button title="上下分屏" aria-label="上下分屏" aria-pressed={state.split&&p==="source"} onClick={()=>send({type:"split"})}><Icon name="panel"/></button>
    </header>
    <div className="mode">
      <button aria-pressed={p==="source"} onClick={()=>send({type:"panel",panel:"source"})}>当前图</button>
      <span>规划演示</span>
      <button data-target="import" aria-pressed={p==="import"} onClick={()=>send({type:"panel",panel:"import"})}>导入资料</button>
      <button data-target="diff" aria-pressed={["diff","old","test","spec"].includes(p)} onClick={()=>send({type:"panel",panel:"diff"})}>变更审查</button>
      <button data-target="queue" aria-pressed={p==="queue"} onClick={()=>send({type:"panel",panel:"queue"})}>待核验</button>
    </div>
    {p==="source" ? <><Canvas key={state.graph} {...props}/>{state.split&&<Tutorial {...props}/>}</>
     : p==="compare" ? <Compare {...props}/>
     : p==="history"||p==="materials" ? <History key={p} {...props}/>
     : p==="tutorial" ? <Tutorial {...props}/>
     : p==="pending" ? <Pending {...props}/>
     : <Inspector {...props}/>}
  </aside>;
}

export default function Project() {
  const [state,send]=useReducer(update,undefined,restore);
  const [saved,setSaved]=useState(true);
  const [tree,setTree]=useState(true);
  const [windowOpen,setWindowOpen]=useState(true);
  const [expanded,setExpanded]=useState(false);
  const [editorGraph,setEditorGraph]=useState(false);
  const props={state,send};
  useEffect(()=>{
    try {localStorage.setItem(storageId,JSON.stringify(state));setSaved(true);}
    catch {setSaved(false);}
  },[state]);
  useEffect(()=>{
    function escape(e:KeyboardEvent) {
      if(e.key==="Escape"&&!state.explorer) {
        if(expanded) setExpanded(false);
        else send({type:"pause"});
      }
    }
    window.addEventListener("keydown",escape);
    return ()=>window.removeEventListener("keydown",escape);
  },[expanded,state.explorer]);
  useEffect(()=>{setExpanded(false);setWindowOpen(true);setEditorGraph(false);},[state.panel,state.step]);
  useEffect(()=>{if(state.semantic)setTree(true);},[state.semantic]);
  if(state.explorer) return <Explorer onProject={()=>send({type:"switch"})}/>;
  const tour=state.tour;
  return <div className="lp ide" data-guide={tour?lesson(state).target:""}>
    <header className="ide-top">
      <b className="idea-logo">IJ</b><span className="project-icon">MA</span>mulehang-agent
      <span className="vcs"><Icon name="branch"/>main</span>
      <span className="fill"/>
      <button onClick={()=>{window.location.hash="project-reading";}}><Icon name="book"/>图内阅读</button>
      <button onClick={()=>send({type:"switch"})}><Icon name="history"/>源码探索与回放</button>
      <button aria-pressed={tour} onClick={()=>{setWindowOpen(true);setExpanded(false);send(tour?{type:"pause"}:state.finished?{type:"guide",step:0}:{type:"resume"});}}>
        <Icon name="book"/>{tour?"退出引导":state.finished?"重看引导":"继续引导"}</button>
      <button title="从头演示，保留审查记录" onClick={()=>send({type:"guide",step:0})}>从头开始</button>
    </header>
    <main className="ide-work">
      <div className="rail"><button aria-label="项目窗口" aria-pressed={tree} onClick={()=>setTree(!tree)}><Icon name="folder" size={20}/></button>
        <button aria-label="查看变更" onClick={()=>send({type:"panel",panel:"diff"})}><Icon name="branch" size={18}/></button></div>
      {tree&&!expanded&&<ProjectTree {...props}/>}
      {!expanded&&<div className="editor-area">
        {state.panel==="source" && <div className="editor-mode">
          <button aria-pressed={!editorGraph} onClick={()=>setEditorGraph(false)}><Icon name="code"/>源码</button>
          <button aria-pressed={editorGraph} onClick={()=>setEditorGraph(true)}><Icon name="graph"/>在编辑器打开图</button>
        </div>}
        {editorGraph && state.panel==="source" ? <Canvas key={state.graph} {...props}/> : <Code {...props}/>}
      </div>}
      {windowOpen&&<div className={expanded?"tool expanded":"tool"}>
        <Understanding {...props}/>
        {tour&&<Guide {...props}/>}
      </div>}
      <div className="rail">
        <button aria-label="Understanding" aria-pressed={windowOpen} onClick={()=>{setExpanded(false);setWindowOpen(!windowOpen);}}><Icon name="graph" size={19}/></button>
        <button aria-label="放大或还原工具窗口" onClick={()=>{setWindowOpen(true);setExpanded(!expanded);}}><Icon name="fit" size={18}/></button>
      </div>
    </main>
    <footer className="ide-status"><span>Lessplain　/　IDE 交互原型　·　示例数据</span><span className="fill"/>
      <span role="status">{saved?"进度已保存":"当前浏览器无法保存"}</span>　Kotlin　 UTF-8　 LF</footer>
  </div>;
}
