import { useEffect, useMemo, useRef, useState } from "react";
import { Icon } from "../project/Icon";
import { Changes, type Difference } from "./Changes";
import { flow, groupOf, groupsFor, questions, refs, views, type Point, type View } from "./model";
import { Flow, type Focus } from "./Flow";
import { Source } from "./Source";

type Tool="视角"|"变更";
const tools={视角:"eye",变更:"swap"} as const;
type Cursor={point:Point;step:number;page:number;positions:number[];view:View;folds:string[];zoom:number;originalZoom?:number};
const initial:Cursor={point:flow[3],page:0,positions:[],step:-1,view:"原图",folds:[],zoom:1};

export default function Reading(){
  const [cursor,set]=useState<Cursor>(initial);
  const [parent,setParent]=useState<Cursor|null>(null);
  const {point,step,page,view,folds,zoom}=cursor;
  const points=parent?questions[parent.point.id]:flow;
  const groups=useMemo(()=>groupsFor(points,view),[points,view]);
  const [focus,setFocus]=useState<Focus>({id:point.id});
  const viewport=useRef<HTMLDivElement>(null);
  const savedScroll=useRef<number|undefined>(undefined);
  const [tray,showTray]=useState(false);
  const [tool,showTool]=useState<Tool|null>(null);
  const [map,setMap]=useState(true);
  const [diff,setDiff]=useState<Difference|null>(null);
  const [pair,setPair]=useState([refs[5],refs[4]]);
  const [width,resize]=useState(46);
  const [phone,setPhone]=useState(false);
  const files=point.details??[];
  const steps=files[page]?.steps??[];
  function turn(delta:number){
    if(!files[page+delta])return;
    const positions=cursor.positions.slice();
    positions[page]=step;
    set({...cursor,page:page+delta,step:positions[page+delta]??0,positions});
  }
  const group=groupOf(point,view), index=points.indexOf(point);
  function go(p:Point,at=-1,name?:string){
    const area=viewport.current;
    const original=cursor.originalZoom??zoom;
    const rows=Math.min(4,Math.max(1,...p.details?.map(file=>file.steps.length)??[]));
    const fit=area?.clientWidth&&area.clientHeight?
      Math.min((area.clientWidth-24)/710,(area.clientHeight-36)/(252+60*rows)):original;
    set({...cursor,point:p,step:at,page:0,positions:[],folds:folds.filter(g=>g!==groupOf(p,view)),
      zoom:at<0?original:Math.max(.7,Math.min(1.15,fit)),originalZoom:at<0?undefined:original});
    setFocus({id:p.id,group:name});setDiff(null);
  }
  function jump(name:string){
    const target=groups.find(([g])=>g===name)?.[1][0];
    if(target)go(target,-1,name);
  }
  function fold(name:string){
    const closing=name===group&&!folds.includes(name);
    set({...cursor,...(closing?{step:-1,originalZoom:undefined,zoom:cursor.originalZoom??zoom}:{}),folds:folds.includes(name)?folds.filter(g=>g!==name):[...folds,name]});
    setFocus({id:point.id,group:name});
  }
  function restore(){
    if(!parent)return;
    set(parent);setFocus({id:parent.point.id,scroll:savedScroll.current});setParent(null);setDiff(null);
    showTool(null);showTray(false);
  }
  function reveal(p:Point){
    if (point===p && step>=0) go(p);
    else go(p,0);
  }
  function move(at:number){
    if(steps[at])set({...cursor,step:at});
  }
  function locate(){
    setDiff(null);
    setFocus({id:point.id});
  }
  function ask(p:Point){
    savedScroll.current=p===point?viewport.current?.scrollTop:undefined;
    setParent({...cursor,point:p,step:p===point?step:-1});
    const first=questions[p.id][0];
    set({...initial,point:first,step:-1,zoom});setFocus({id:first.id});
    setDiff(null);showTray(false);showTool(null);
  }
  function selectDiff(d:Difference|null) {
    if(d && parent) {
      const p=d.hunk.points[0]??parent.point;
      set({...parent,point:p,step:-1,folds:[],originalZoom:undefined,zoom:parent.originalZoom??parent.zoom});
      setParent(null);setFocus({id:p.id});
    } else if(d?.hunk.points.length)go(d.hunk.points[0]);
    setDiff(d);
  }
  useEffect(()=>{
    function key(e:KeyboardEvent){
      if(!e.key || e.defaultPrevented || (e.target as HTMLElement)?.tagName==="TEXTAREA")return;
      if(e.key.startsWith("Arrow") && (e.target as HTMLElement)?.getAttribute?.("role")==="separator")return;
      if(step>=0&&!tool&&!diff){
        if(e.key==="ArrowUp")move(step-1);
        if(e.key==="ArrowDown")move(step+1);
        if(e.key==="ArrowLeft")turn(-1);
        if(e.key==="ArrowRight")turn(1);
        if(e.key.startsWith("Arrow"))e.preventDefault();
      }
      if(e.key==="Escape") {
        if(tool)showTool(null);
        else if(tray)showTray(false);
        else if(diff)setDiff(null);
        else if(step>=0)reveal(point);
        else if(parent)restore();
      }
    }
    window.addEventListener("keydown",key);
    return ()=>window.removeEventListener("keydown",key);
  });
  const clamp=(n:number)=>Math.round(Math.max(30,Math.min(68,n)));
  const previous=points[index-1], next=points[index+1];
  return <main className="reading" data-code={phone} data-motion="true"
    onPointerDownCapture={e=>{e.currentTarget.dataset.motion="true";}}
    onKeyDownCapture={e=>{e.currentTarget.dataset.motion="false";}}>
    <header className="read-row read-header">
      <b className="read-logo">L</b><strong>Lessplain</strong>
      <span className="read-row read-git"><Icon name="branch"/>codex-cloud/lessplain-islands</span>
      <span className="read-grow"/>
      <a href="#project">其他原型<Icon name="next" size={14}/></a>
      <button className="phone" onClick={()=>setPhone(!phone)}>{phone?"看图":"看源码"}</button>
    </header>
    <div className="read-work" style={{gridTemplateColumns:"minmax(0, 1fr) 8px "+width+"%"}}>
      <Source point={point} step={step} steps={steps} move={move}
        diff={diff} back={locate} hide={()=>reveal(point)}/>
      <div className="read-divider" role="separator" aria-label="编辑器与图的宽度" tabIndex={0}
        aria-valuemin={30} aria-valuemax={68} aria-valuenow={width} aria-orientation="vertical"
        onDoubleClick={()=>resize(46)} onPointerDown={e=>e.currentTarget.setPointerCapture(e.pointerId)}
        onPointerMove={e=>{
          if(!e.currentTarget.hasPointerCapture(e.pointerId))return;
          const rect=e.currentTarget.parentElement!.getBoundingClientRect();
          resize(clamp((rect.right-e.clientX)*100/rect.width));
        }} onKeyDown={e=>{
          if(e.key==="ArrowLeft")resize(clamp(width+2));
          if(e.key==="ArrowRight")resize(clamp(width-2));
        }}/>
      <section className="read-panel">
        <div className="read-row read-title">
          <Icon name="graph" size={18}/><strong>Understanding</strong><div className="read-grow"/>
          <button title="缩小" disabled={zoom<=.7} onClick={()=>set({...cursor,zoom:Math.max(.7,zoom-.1)})}><Icon name="minus"/></button>
          <button title="恢复原始比例" onClick={()=>set({...cursor,zoom:1})}>{Math.round(zoom*100)}%</button>
          <button title="放大" disabled={zoom>=1.4} onClick={()=>set({...cursor,zoom:Math.min(1.4,zoom+.1)})}><Icon name="add"/></button>
          <button className="read-trigger" aria-expanded={tray} onClick={()=>{showTray(!tray);showTool(null);}}>
            <Icon name="tuning"/>工具<Icon name={tray?"down":"next"} size={13}/>
          </button>
        </div>
        <div className="read-row read-subtitle">
          {parent?<><button onClick={restore}><Icon name="back"/>原图</button><Icon name="question"/><strong>{parent.point.question}</strong></>
            :<><strong>点击「比较」，Git 改动怎么落到节点？</strong>
              {view!=="原图"&&<span>{view}</span>}</>}
        </div>
        {tray&&<div className="read-tools">
          <div className="read-row">
            {(Object.keys(tools) as Tool[]).map(t=><button key={t} aria-expanded={t===tool}
              onClick={()=>showTool(t===tool?null:t)}><Icon name={tools[t]}/>{t}</button>)}
            <span className="read-grow"/>
            <button title="收起工具" onClick={()=>{showTray(false);showTool(null);}}><Icon name="close" size={15}/></button>
          </div>
          {tool==="视角"&&<div className="read-views">
            <div className="read-row">
              {views.map(v=><button key={v} aria-pressed={view===v} onClick={()=>{
                if(view!==v)set({...cursor,view:v,folds:[]});
                setFocus({id:point.id});
              }}>{v}</button>)}
            </div>
            <div className="read-row">
              <select aria-label="跳转到分组" value={group} onChange={e=>jump(e.target.value)}>
                {groups.map(([name,members])=><option key={name} value={name}>{name} · {members.length}</option>)}
              </select>
              <button disabled={folds.length===groups.length} onClick={()=>{
                set({...cursor,step:-1,zoom:cursor.originalZoom??zoom,originalZoom:undefined,folds:groups.map(([name])=>name)});
                setFocus({id:point.id,group});
              }}>全部收起</button>
              <button disabled={!folds.length} onClick={()=>{set({...cursor,folds:[]});setFocus({id:point.id});}}>全部展开</button>
            </div>
            <label><input type="checkbox" checked={map} onChange={()=>setMap(!map)}/>小地图</label>
          </div>}
          {tool==="变更"&&<Changes open={diff} onCompare={selectDiff} pair={pair} setPair={setPair}/>}
        </div>}
        <Flow scene={parent?.point.id??"main"} viewport={viewport} points={points} groups={groups} point={point} step={step} view={view} folds={folds} map={map}
          focus={focus} zoom={zoom} fold={fold} jump={jump} select={p=>go(p)} reveal={reveal} ask={ask}
          move={move} turn={turn} page={page}/>
        <div className="read-row read-bottom">
          <button title="上一个节点" disabled={!previous} onClick={()=>go(previous)}><Icon name="back"/></button>
          <span>{index+1} / {points.length}</span>
          <button title="下一个节点" disabled={!next} onClick={()=>go(next)}><Icon name="arrow"/></button>
          <button title="定位当前节点" onClick={locate}><Icon name="target"/></button>
          <div className="read-grow"/>
          {point.details&&<button aria-pressed={step>=0} onClick={()=>reveal(point)}><Icon name="branch"/>
            {step>=0?"收起细节":"展开细节"}</button>}
          {point.question&&<button className="read-question" onClick={()=>ask(point)}><Icon name="question"/>追问子图</button>}
          {parent&&<button onClick={restore}><Icon name="back"/>返回提问处</button>}
        </div>
      </section>
    </div>
    <footer className="read-row read-status">
      <span>Lessplain　/　{point.file.endsWith("Test.kt")?"test":"main"}　/　explore　/　{point.file}</span>
      <div className="read-grow"/><span>{steps[step]?.[0]??point.line} 行　　Kotlin　　UTF-8</span>
    </footer>
  </main>
}
