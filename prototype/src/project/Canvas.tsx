import { useEffect, useRef, useState, type Dispatch, type PointerEvent } from "react";
import { Icon } from "./Icon";
import { nodes, originals, records, type Action, type NodeId, type State } from "./model";

export type Props = { state:State; send:Dispatch<Action> };

export function History({state,send}:Props) {
  const [query,setQuery] = useState("");
  const linked = state.panel==="materials";
  const file=nodes[state.file].file;
  const list=originals.filter(id=>{
    const r=records[id];
    return (!linked || r.path.some(n=>nodes[n].file===file)) &&
      (r.title+r.question+r.path.map(n=>nodes[n].symbol).join(" ")).toLowerCase().includes(query.trim().toLowerCase());
  });
  return <div className="history scroll">
    <h2>{linked ? file+".kt · 关联图" : "图历史"}</h2>
    <input type="search" value={query} placeholder="搜索图标题或原始问题" aria-label="搜索理解图" onChange={e=>setQuery(e.target.value)}/>
    <div className="caption">{linked ? "引用当前文件的理解图" : "今天"} · {list.length} 张图</div>
    {list.map(id=>{
      const record=records[id];
      return <button key={id} className="record" data-target={id} onClick={()=>send({type:"graph",graph:id})}>
        <span><Icon name="graph"/><strong>{record.title}</strong><time>{record.time}</time></span>
        <p>{record.question}</p>
        <small>{record.path.length} 个节点　·　{record.path.map(n=>nodes[n].label).join(" → ")}</small>
      </button>;
    })}
    {!list.length && <p>没有找到匹配的理解图。</p>}
    {list.length===2 && <button data-target="compare" onClick={()=>send({type:"panel",panel:"compare"})}><Icon name="layers"/>并排查看两张图</button>}
    {linked && <button onClick={()=>send({type:"panel",panel:"history"})}>所有图历史</button>}
    {(state.revised || state.tracked || state.imported) && <section className="events">
      <div className="caption">审查记录 · fix/restore-draft</div>
      {state.revised && <button onClick={()=>send({type:"panel",panel:"old"})}><Icon name="diff"/>草稿图修订 · 原结论与新版依据</button>}
      {state.tracked && <button onClick={()=>send({type:"panel",panel:"test"})}><Icon name="test"/>未覆盖的空草稿场景</button>}
      {state.imported && <button onClick={()=>send({type:"panel",panel:"spec"})}><Icon name="book"/>REQ-17 · 会话隔离</button>}
    </section>}
  </div>;
}

export function Compare({send}:Props) {
  return <section className="compare scroll">
    <h2>对照两张原图 <small>main</small></h2>
    <div className="pair">
      {originals.map(id=><section key={id}>
        <button onClick={()=>send({type:"graph",graph:id})}><Icon name="graph"/>{records[id].title}</button>
        {records[id].path.map(n=><button key={n} className={"mini "+n} onClick={()=>send({type:"file",node:n})}>
          {nodes[n].label}<code>{nodes[n].symbol}()</code></button>)}
      </section>)}
    </div>
    <div className="match"><Icon name="link"/>两图共同引用
      <button onClick={()=>send({type:"file",node:"load"})}>SnapshotStore.kt:16</button></div>
    <p>组合后保留两条路径。紫色节点只画一次，原图仍可从图历史打开。</p>
    <button className="primary-action" data-target="join" onClick={()=>send({type:"graph",graph:"both"})}>查看组合图</button>
  </section>;
}

type Point={x:number;y:number};
const places:Record<NodeId,Point>={
  open:{x:200,y:36},load:{x:200,y:128},messages:{x:100,y:238},draft:{x:300,y:238},clear:{x:300,y:334},
};
export function Canvas({state:s,send}:Props) {
  const [manualZoom,setZoom]=useState<number|null>(null);
  const [frame,setFrame]=useState({width:410,height:390});
  const [moves,setMoves]=useState<Partial<Record<NodeId,Point>>>({});
  const [menu,setMenu]=useState(false);
  const [origin,setOrigin]=useState(false);
  const [ask,setAsk]=useState(false);
  const [text,setText]=useState("");
  const [choice,setChoice]=useState(false);
  const [copied,setCopied]=useState("");
  const pan=useRef<HTMLDivElement>(null);
  const drag=useRef<{id?:NodeId;x:number;y:number;pos:Point}|null>(null);
  const moved=useRef(false);
  const joined=s.graph==="both";
  const zoom=manualZoom ?? Math.min(1,Math.max(.55,Math.min((frame.width-8)/400,(frame.height-8)/(joined?376:320))));
  useEffect(()=>{
    if(typeof ResizeObserver==="undefined") return;
    const observer=new ResizeObserver(([entry])=>setFrame(entry.contentRect));
    observer.observe(pan.current!);
    return ()=>observer.disconnect();
  },[]);
  const path:NodeId[]=s.graph==="both" ? ["open","load","messages","draft","clear"] : records[s.graph].path;
  const edges:[NodeId,NodeId][] = joined
    ? [["open","load"],["load","messages"],["load","draft"],["draft","clear"]]
    : path.slice(1).map((n,i)=>[path[i],n]);
  const point=(id:NodeId)=>moves[id] ?? (joined ? places[id] : {x:200,y:49+path.indexOf(id)*108});
  const next=edges.filter(([from])=>from===s.node).map(([,to])=>to);
  const prev=edges.find(([,to])=>to===s.node)?.[0];
  const title=s.graph==="both" ? "消息和草稿来自哪里？" : records[s.graph].title;
  const select=(node:NodeId)=>{setChoice(false);setAsk(false);setMenu(false);send({type:"select",node});};
  useEffect(()=>{setChoice(false);},[s.node]);
  useEffect(()=>{
    const area=pan.current!;
    function wheel(e:WheelEvent) {
      if (!e.ctrlKey) return;
      e.preventDefault();
      const rect=area.getBoundingClientRect();
      const x=e.clientX-rect.left+area.scrollLeft,y=e.clientY-rect.top+area.scrollTop;
      const z=Math.min(2.4,Math.max(.45,zoom*(e.deltaY<0?1.1:1/1.1)));
      setZoom(z);
      requestAnimationFrame(()=>{area.scrollLeft=x*z/zoom-x+area.scrollLeft;area.scrollTop=y*z/zoom-y+area.scrollTop;});
    }
    area.addEventListener("wheel",wheel,{passive:false});
    return ()=>area.removeEventListener("wheel",wheel);
  },[zoom]);
  function start(e:PointerEvent<HTMLDivElement>) {
    const id=(e.target as Element).closest<HTMLElement>("[data-node]")?.dataset.node as NodeId|undefined;
    moved.current=false;
    const el=e.currentTarget;
    if(id && e.button===0) drag.current={id,x:e.clientX,y:e.clientY,pos:point(id)};
    else drag.current={x:e.clientX,y:e.clientY,pos:{x:el.scrollLeft,y:el.scrollTop}};
  }
  function move(e:PointerEvent<HTMLDivElement>) {
    const d=drag.current;
    if(!d || !e.buttons) return;
    const x=e.clientX-d.x,y=e.clientY-d.y;
    if(Math.abs(x)+Math.abs(y)<4) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    moved.current=true;
    if(d.id) setMoves({...moves,[d.id]:{x:Math.max(88,d.pos.x+x/zoom),y:Math.max(26,d.pos.y+y/zoom)}});
    else {e.currentTarget.scrollLeft=d.pos.x-x;e.currentTarget.scrollTop=d.pos.y-y;}
  }
  const width=Math.max(400,...path.map(n=>point(n).x+90));
  const height=Math.max(joined?376:320,...path.map(n=>point(n).y+35));
  async function copy(){
    const n=nodes[s.node];
    const value=title+" · "+n.label+" · main · "+n.file+".kt:"+n.line;
    try {await navigator.clipboard.writeText(value);setCopied("已复制节点位置");}
    catch {setCopied(value);}
  }
  return <section className="diagram">
    <div className="graph-title">
      <strong>{title}</strong><button title="查看原始提问" onClick={()=>setOrigin(!origin)}>?</button>
      <small>main · 原图{joined?"组合":""}</small>
    </div>
    {origin && <div className="inline-note">{(s.graph==="both"?originals:[s.graph]).map(g=><p key={g}>{records[g].question}</p>)}</div>}
    <div className="graph-tools">
      <button title="缩小" onClick={()=>setZoom(Math.max(.45,zoom/1.2))}><Icon name="minus"/></button>
      <button title="显示全图" onClick={()=>setZoom(Math.max(.1,Math.min(1.3,(pan.current!.clientWidth-8)/width,(pan.current!.clientHeight-8)/height)))}><Icon name="fit"/></button>
      <button title="放大" onClick={()=>setZoom(Math.min(2.4,zoom*1.2))}><Icon name="add"/></button>
      <button title="一键整理节点" onClick={()=>{setMoves({});setZoom(null);}}><Icon name="graph"/></button>
      <button title="固定源码位置" aria-pressed={s.pinned} onClick={()=>send({type:"pin"})}>{s.pinned?"已固定":"随图定位"}</button>
      <button onClick={()=>send({type:"panel",panel:"pending"})}>待发清单 {s.questions.length}</button>
    </div>
    {s.revised && s.graph!=="messages" && <button className="revision-link" onClick={()=>send({type:"panel",panel:"old"})}>
      <Icon name="diff"/>新版只在草稿不为 null 时调用恢复函数 · 查看修订
    </button>}
    <div ref={pan} className="pan" onPointerDown={start} onPointerMove={move} onPointerUp={()=>drag.current=null}
      onPointerCancel={()=>drag.current=null} onContextMenu={e=>e.preventDefault()}>
      <div style={{width:width*zoom,height:height*zoom,margin:"auto",flex:"none"}}>
        <div className="map" style={{width,height,transform:"scale("+zoom+")"}}>
          <svg width={width} height={height} aria-hidden="true">
            <defs><marker id="arr" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="6" markerHeight="6" orient="auto"><path fill="#a6a8b3" d="M0 0L8 4 0 8Z"/></marker></defs>
            {edges.map(([a,b])=>{
              const p=point(a),q=point(b),mid=(p.y+q.y)/2;
              return <path key={b} d={`M${p.x} ${p.y+23} V${mid} H${q.x} V${q.y-25}`} fill="none" stroke={s.node===b?"#b29bfc":"#989aa4"} strokeWidth="1.6" markerEnd="url(#arr)"/>;
            })}
          </svg>
          {path.map(n=><button className="vertex" key={n} data-node={n} data-target={n}
            style={{left:point(n).x,top:point(n).y}} aria-pressed={s.node===n}
            onClick={event=>{if(!moved.current||!event.detail)select(n);}}
            onContextMenu={e=>{e.preventDefault();if(!moved.current){select(n);setMenu(true);}}}>
            {nodes[n].label}
            {joined && n==="load" && <small>两图共有</small>}
            {s.questions.some(q=>q.node===n&&q.graph===s.graph) && <sup>?</sup>}
          </button>)}
        </div>
      </div>
    </div>
    {choice && <div className="inline-note">选择接下来要看的路径{next.map(n=><button key={n} onClick={()=>select(n)}>{nodes[n].label}</button>)}</div>}
    {copied && <div className="inline-note">{copied}<button onClick={()=>setCopied("")}>关闭</button></div>}
    <div className="step-tools">
      <button disabled={!prev} onClick={()=>prev&&select(prev)}><Icon name="back"/>上一步</button>
      <button disabled={!next.length} onClick={()=>next.length>1?setChoice(!choice):select(next[0])}>下一步<Icon name="arrow"/></button>
      <button onClick={()=>setMenu(!menu)}><Icon name="message"/>节点操作</button>
      {!joined && <button data-target="compare" onClick={()=>send({type:"panel",panel:"compare"})}>对照原图</button>}
    </div>
    {menu && <div className="node-menu"><strong>{nodes[s.node].label}</strong>
      <button onClick={()=>{setAsk(true);setMenu(false);}}>在此追问</button>
      <button onClick={()=>{void copy();setMenu(false);}}>复制节点位置</button>
      <button onClick={()=>send({type:"panel",panel:"tutorial"})}>查看教程</button>
      <button onClick={()=>setMenu(false)}>关闭</button></div>}
    {ask && <form className="node-menu" onSubmit={e=>{e.preventDefault();send({type:"ask",text:text.trim()});setText("");setAsk(false);send({type:"panel",panel:"pending"});}}>
      <label>追问 · {nodes[s.node].label}<textarea autoFocus value={text} onChange={e=>setText(e.target.value)}/></label>
      <button disabled={!text.trim()}>加入待发清单</button><button type="button" onClick={()=>setAsk(false)}>取消</button>
    </form>}
  </section>;
}
