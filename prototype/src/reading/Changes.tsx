import { useState } from "react";
import { Icon } from "../project/Icon";
import { compare, refs, type Hunk, type Revision } from "./model";

export type Difference = {base:Revision;target:Revision;hunk:Hunk};

function VersionMenu({label, value, select, close}:{
  label:string;value:Revision;select:(r:Revision)=>void;close:()=>void;
}) {
  const [query,setQuery]=useState("");
  const [index,setIndex]=useState(0);
  const [closed,setClosed]=useState<string[]>([]);
  const matches=refs.filter(r=>[r.hash,r.name,r.summary].join(" ").toLowerCase().includes(query.trim().toLowerCase()));
  const visible=matches.filter(r=>!closed.includes(r.group));
  const current=visible[index];
  return <div className="version-list" role="dialog" aria-label={"选择"+label} onKeyDown={e=>{
    if(e.key==="Escape"){e.stopPropagation();close();}
    if(e.target instanceof window.HTMLInputElement) {
      if(e.key==="Enter" && current) select(current);
      if(e.key==="ArrowDown" || e.key==="ArrowUp") {
        e.preventDefault();
        const next=Math.min(visible.length-1,Math.max(0,index+(e.key==="ArrowDown"?1:-1)));
        setIndex(Math.max(0,next));
        e.currentTarget.querySelector('[data-index="'+next+'"]')?.scrollIntoView({block:"nearest"});
      }
    }
  }}>
    <div className="read-row version-find"><Icon name="search"/>
      <input autoFocus aria-label="搜索分支或提交" placeholder="搜索分支、提交号或说明" value={query}
        onChange={e=>{setQuery(e.target.value); setIndex(0);setClosed([]);}}/>
      <button title="关闭版本选择" onClick={close}><Icon name="close"/></button>
    </div>
    <div className="versions">
      {!matches.length && <p>快照中没有匹配项</p>}
      {Array.from(new Set(matches.map(r=>r.group))).map(group=><section key={group}>
        <button className="version-group" aria-expanded={!closed.includes(group)} onClick={()=>{
          setClosed(closed.includes(group)?closed.filter(c=>c!==group):[...closed,group]);setIndex(0);
        }}><Icon name={closed.includes(group)?"next":"down"} size={14}/>{group}</button>
        {!closed.includes(group)&&matches.filter(r=>r.group===group).map(r=>
          <button key={r.name} className="version-opt" data-index={visible.indexOf(r)} data-highlight={r===current}
            aria-pressed={r===value} onClick={()=>select(r)} title={r.name+" · "+r.summary}>
            <Icon name={r===value?"check":group==="本地分支"?"branch":"history"}/>
            <code>{r.name}</code><span>{r.hash===r.name?r.summary:r.hash}</span>
          </button>)}
      </section>)}
    </div>
  </div>
}

export function Changes({onCompare,open,pair,setPair}:{
  onCompare:(value:Difference|null)=>void;open:Difference|null;
  pair:Revision[];setPair:(pair:Revision[])=>void;
}) {
  const [which,setWhich]=useState<number|null>(null);
  const [results,setResults]=useState<Hunk[]|null>(open?compare(pair[0],pair[1]):null);
  const [other,setOther]=useState(open?!open.hunk.points.length:false);
  const items=results?.filter(h=>(!h.points.length)===other);
  function change(next:Revision[]) {
    setWhich(null);setPair(next);setResults(null);setOther(false);onCompare(null);
  }
  return <div className="changes">
    <div className="versions-row">
      {["基准","目标"].map((title,i)=><div key={title}>
        <label>{title}</label>
        <button aria-label={title+"版本 "+pair[i].name} aria-expanded={which===i} title={pair[i].summary}
          onClick={()=>setWhich(which===i?null:i)}><Icon name={pair[i].group==="提交"?"history":"branch"}/>
          <code>{pair[i].name}</code><Icon name="down" size={14}/></button>
      </div>)}
      <button title="交换版本" onClick={()=>change([pair[1],pair[0]])}><Icon name="swap"/></button>
      <button className="go" onClick={()=>{
        setWhich(null);const list=compare(pair[0],pair[1]);setResults(list);
        setOther(!list.some(h=>h.points.length));onCompare(null);
      }}>比较</button>
    </div>
    {which!==null && <><div className="version-shade" onClick={()=>setWhich(null)}/>
      <VersionMenu key={which} value={pair[which]} label={which?"目标":"基准"} close={()=>setWhich(null)}
        select={r=>change(pair.map((v,i)=>i===which?r:v))}/></>}
    {!results && <p>离线快照 · 当前流程涉及的 4 个文件</p>}
    {results && !results.length && <p>两个版本在这 4 个文件中没有差异。</p>}
    {!!results?.length && <><div className="read-row">
      {["问题内","同文件其他"].map((title,i)=><button key={title} aria-pressed={other===!!i}
        onClick={()=>setOther(!!i)}>{title} · {results.filter(h=>!h.points.length===!!i).length}</button>)}</div>
      <div className="change-list">
        {!items?.length && <p>此范围内没有改动块</p>}
        {items?.map(h=><button key={h.file+":"+h.line} aria-pressed={open?.hunk.file===h.file&&open?.hunk.line===h.line}
          onClick={()=>onCompare({base:pair[0],target:pair[1],hunk:h})}>
          <code>{h.file}:{h.line}</code><span>{h.points.map(p=>p.title).join("、")||"仅同文件"}</span>
          <em>+{h.after.length}</em><i>−{h.before.length}</i>
        </button>)}
      </div></>}
  </div>;
}
