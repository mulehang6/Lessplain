import { useLayoutEffect, useRef, useState, type RefObject } from "react";
import { Icon } from "../project/Icon";
import { canAnimate } from "./flowMotion";
import { groupOf, type Point, type View } from "./model";


export type Focus={
  id:string;
  group?:string;
  scroll?:number;keep?:boolean;
};

type Props={
  scene:string;step:number;page:number;
  move:(n:number)=>void;turn:(delta:number)=>void;
  points:Point[];groups:[string,Point[]][];view:View;point:Point;
  viewport:RefObject<HTMLDivElement|null>;
  folds:string[];zoom:number;focus:Focus;map:boolean;
  fold:(name:string)=>void;select:(p:Point)=>void;reveal:(p:Point)=>void;
  ask:(p:Point)=>void;jump:(name:string)=>void;
};

// 连线始终按同一条源码流程生成。分组顺序变化时，绕到节点外侧。
export function Flow({scene,viewport,points,groups,view,point,step,page,move,turn,folds,zoom,focus,map,fold,select,reveal,ask,jump}:Props){
  const expanded=step>=0;
  const files=point.details??[];
  const steps=files[page]?.steps??[];
  const multiple=files.length>1;
  const showHeading=multiple||files[page]?.title.trim()!==point.title.trim();
  const visible=Math.min(4,Math.max(0,...files.map(f=>f.steps.length)));
  const start=Math.max(0,Math.min(step-1,steps.length-4));
  const content=useRef<HTMLDivElement>(null);
  const previous=useRef<{scene:string;id:string;expanded:boolean;width:number;height:number;scroll:number;zoom:number}|null>(null);
  const [paths,setPaths]=useState<{d:string;active:boolean;test:boolean}[]>([]);
  const [bounds,setBounds]=useState([0,1]);
  function track() {
    const el=viewport.current!;
    if(el.scrollHeight) setBounds([el.scrollTop/el.scrollHeight,el.clientHeight/el.scrollHeight]);
  }
  useLayoutEffect(()=>{
    const canvas=content.current!, area=viewport.current!;
    function draw(){
      const origin=canvas.getBoundingClientRect();
      // 进入子图时画布整体缩放，SVG 与节点共用同一个局部坐标系。
      const scale=canvas.offsetWidth && origin.width ? origin.width/canvas.offsetWidth : zoom;
      const boxes=points.map(p=>{
        const marker=canvas.querySelector<HTMLElement>('[data-traveler="'+p.id+'"]')
          ??canvas.querySelector<HTMLElement>('[data-point="'+p.id+'"]')!;
        const node=marker.closest<HTMLElement>(".folded")??marker;
        const b=node.getBoundingClientRect();
        const slot=node.closest<HTMLElement>(".read-slot");
        const space=slot?.getBoundingClientRect()??b;
        return {node,x:(b.x+b.width/2-origin.x)/scale,y:(b.y-origin.y)/scale,
          bottom:(b.bottom-origin.y)/scale,right:(b.right-origin.x)/scale,
          topLimit:(space.top-origin.y)/scale,bottomLimit:(space.bottom-origin.y)/scale};
      });
      const outside=Math.max(...boxes.map(box=>box.right))+8;
      const next:typeof paths=[];
      const seen=new Set<string>();
      boxes.slice(1).forEach((b,i)=>{
        const a=boxes[i];
        if(a.node===b.node)return;
        const route=a.y+"-"+b.y;
        if(seen.has(route))return;
        seen.add(route);
        const side=outside+4*(i%3);
        const ay=a.y+a.node.getBoundingClientRect().height/(2*scale);
        const by=b.y+b.node.getBoundingClientRect().height/(2*scale);
        const adjacent=b.y>a.bottom&&!boxes.some(box=>box.y>a.y&&box.y<b.y);
        const mid=(a.bottomLimit+b.topLimit)/2;
        const d=adjacent?
          `M${a.x} ${a.bottom} V${a.bottomLimit} C${a.x} ${mid} ${b.x} ${mid} ${b.x} ${b.topLimit-3} V${b.y-3}`:
          `M${a.right} ${ay} H${side} V${by} H${b.right+3}`;
        next.push({d,active:points[i+1]===point,test:points[i+1].id==="test"});
      });
      setPaths(next);track();
    }
    function position(){
      const el=area;
      if(focus.keep)return;
      if(focus.scroll!==undefined){
        el.scrollTop=focus.scroll;
        track();
        return;
      }
      const item=focus.group
        ? Array.from(el.querySelectorAll<HTMLElement>("[data-group]")).find(g=>g.dataset.group===focus.group)
        : el.querySelector<HTMLElement>('[data-point="'+focus.id+'"]');
      if(!item)return;
      const slot=item.closest<HTMLElement>(".read-slot")??item;
      const rect=slot.getBoundingClientRect(), outer=el.getBoundingClientRect();
      const pad=focus.group?14:Math.max(12,(outer.height-rect.height)*.42);
      el.scrollTop+=rect.top-outer.top-pad;
      track();
    }
    const slot=canvas.querySelector<HTMLElement>('[data-point="'+point.id+'"]')?.closest<HTMLElement>(".read-slot");
    const before=previous.current;
    const changed=before && before.scene===scene && before.expanded!==expanded;
    const restore=changed && !expanded && before.id===point.id;
    const saved=expanded&&before?.expanded?before.scroll:area.scrollTop;
    let animation:Animation|undefined, camera:Animation|undefined, branches:Animation|undefined;
    if(slot){
      const width=slot.offsetWidth,height=slot.offsetHeight;
      if(changed && canAnimate(slot) && (expanded || restore)){
        const from=before.id===point.id?before:{width:Math.min(width,315),height:42};
        const timing={duration:260,easing:"cubic-bezier(.22,.74,.24,1)"};
        if(before.zoom!==zoom){
          camera=canvas.animate([{zoom:before.zoom},{zoom}],timing);
        }
        if(expanded){
          branches=slot.querySelector(".detail-fan")?.animate([
            {opacity:0,transform:"scale(.28)"},{opacity:1,transform:"scale(1)"},
          ],timing);
        }
        animation=slot.animate([
          {width:from.width+"px",height:from.height+"px",overflow:"hidden"},
          {width:width+"px",height:height+"px",overflow:"hidden"},
        ],timing);
      }
      previous.current={scene,id:point.id,expanded,width,height,scroll:saved,zoom};
    }
    function align(){
      if(restore)area.scrollTop=before.scroll;
      else position();
    }
    align();
    draw();
    const observer=window.ResizeObserver && new ResizeObserver(()=>{if(animation)align();draw();});
    const active=canvas.querySelector<HTMLElement>('.read-slot[data-expanded=true]');
    const hold=(event:WheelEvent)=>{if(!event.ctrlKey&&!event.shiftKey)event.preventDefault();};
    active?.addEventListener("wheel",hold,{passive:false});
    observer?.observe(area);observer?.observe(canvas);
    if(slot)observer?.observe(slot);
    if(animation)animation.onfinish=()=>{align();draw();animation=undefined;};
    return ()=>{observer?.disconnect();animation?.cancel();camera?.cancel();branches?.cancel();active?.removeEventListener("wheel",hold);};
  },[scene,focus,points,view,folds,point,expanded,zoom,groups]);
  return <div className="read-flow">
    <div className="read-scroll" ref={viewport} onScroll={track} aria-label="理解图" tabIndex={0}>
      <div ref={content} className="read-strip" data-expanded={expanded} data-scene={scene}
        style={{zoom}}>
        <svg className="read-wires" aria-hidden="true" width="100%" height="100%">
          <defs><marker id="read-tip" viewBox="0 0 8 8" refX="6" refY="4" markerWidth="7" markerHeight="7" orient="auto">
            <path d="M0 0L8 4L0 8Z" fill="context-stroke"/></marker></defs>
          {paths.map((line,i)=><path key={i} d={line.d} stroke={line.active?"#ac96ff":"#737882"}
            strokeDasharray={line.test?"4 4":undefined} markerEnd="url(#read-tip)"/>)}
        </svg>
        {groups.map(([name,members])=>{
          const closed=folds.includes(name);
          return <section className="read-group" key={name} data-group={name}>
            <button className="group-title" aria-label={(closed?"展开":"收起")+"分组 "+name} onClick={()=>fold(name)} aria-expanded={!closed}>
              <Icon name={closed?"next":"down"} size={14}/>{name}<span>{members.length}</span>
            </button>
            {closed?<button className="folded" onClick={()=>fold(name)}>
              {members.map(p=><span key={p.id} data-point={p.id} />)}
              <Icon name="layers"/>{members.length} 个节点 · 展开
            </button>:members.map(p=><div className="read-slot" key={p.id} data-expanded={point===p&&expanded}
                onWheel={e=>{if(point===p&&expanded&&!e.ctrlKey&&!e.shiftKey)move(step+Math.sign(e.deltaY));}}>
              {point===p&&expanded&&<div className="detail-fan" data-heading={showHeading}>
                {showHeading&&<div className="read-row detail-heading">
                  {multiple&&<button aria-label="上一篇讲解" disabled={!page} onClick={()=>turn(-1)}>‹</button>}
                  {multiple&&<span>{page+1} / {files.length}</span>}
                  <strong title={files[page].title}>{files[page].title}</strong>
                  {multiple&&<button aria-label="下一篇讲解" disabled={page+1>=files.length} onClick={()=>turn(1)}>›</button>}
                </div>}
                <div className="detail-rows" key={page} data-before={start>0} data-after={start+4<steps.length}
                  style={{minHeight:visible>1?76+62*visible:54}}>
                  {steps.length>1&&<button aria-label="上一条" disabled={!step} onClick={()=>move(step-1)}>⌃</button>}
                  {steps.slice(start,start+4).map(([line,title],offset)=>{
                    const i=start+offset, y=(Math.min(steps.length,4)/2-.5-offset)*100;
                    return <button className="detail-item" key={i} aria-current={i===step?"step":undefined}
                      onClick={()=>move(i)} title={title}>
                      <span>{title}</span><small>{steps.length>1&&`${i+1} · `}{point.file}:{line}</small>
                      <svg viewBox="0 0 100 100" preserveAspectRatio="none"><path d={"M0 50 C50 50 50 "+(50+y)+" 100 "+(50+y)}/></svg>
                    </button>
                  })}
                  {steps.length>1&&<button aria-label="下一条" disabled={step===steps.length-1} onClick={()=>move(step+1)}>⌄</button>}
                </div>
              </div>}
              <div className="read-point" data-point={p.id} data-active={point===p}>
                <div className="point-row">
                  <button className="point-name" title={p.file+":"+p.line} onClick={()=>select(p)} aria-current={point===p?"true":undefined}>
                    <i/><span>{p.title}</span>
                  </button>
                  {p.question&&<button className="ask" aria-label={"追问子图："+p.question} title={"进入追问子图 · "+p.question}
                    onClick={()=>ask(p)}><Icon name="question" size={17}/></button>}
                  {p.details&&<button className="detail-trigger" aria-label={p.title+" · 细节"} title="原位展开或收起细节"
                    aria-expanded={point===p&&step>=0} onClick={()=>reveal(p)}><Icon name="branch" size={17}/></button>}
                </div>
              </div>
            </div>)}
          </section>
        })}
      </div>
    </div>
    {map&&<div className="read-map" aria-label="小地图">
      {groups.map(([name])=><button key={name} aria-label={"跳到"+name} title={name}
        aria-current={groupOf(point,view)===name} onClick={()=>jump(name)}><span/></button>)}
      <i style={{top:bounds[0]*100+"%",height:bounds[1]*100+"%"}}/>
    </div>}
  </div>
}
