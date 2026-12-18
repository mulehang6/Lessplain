import { useLayoutEffect, useRef, useState, type RefObject } from "react";
import { Icon } from "../project/Icon";
import { groupOf, type Point, type View } from "./model";

import { LessonOutline, type Disclosure } from "./LessonOutline";
import { capture, canAnimate, play } from "./flowMotion";
import type { Branch } from "./lesson";
import { ExplodedLesson } from "./ExplodedLesson";
import { Branches, Trail, type LessonProps } from "./Branches";

export type Focus={
  id:string;
  group?:string;
  scroll?:number;keep?:boolean;
  origin?:{x:number;y:number};
};

type Props=LessonProps & {
  scene:string;outline:boolean;tree?:Branch;opened?:Disclosure;toggle:(key:string,open:boolean)=>void;
  layers:boolean;spread:boolean;toggleSpread:()=>void;
  points:Point[];groups:[string,Point[]][];view:View;point:Point;
  viewport:RefObject<HTMLDivElement|null>;
  folds:string[];zoom:number;focus:Focus;map:boolean;
  fold:(name:string)=>void;select:(p:Point)=>void;lesson:(p:Point)=>void;
  ask:(p:Point)=>void;jump:(name:string)=>void;
};

// 布局坐标忽略章节正在播放的位移动画，避免按动画第一帧滚动。
function restingBounds(el:HTMLElement, canvas:HTMLElement, zoom:number) {
  let offset=0;
  for(let node:HTMLElement|null=el;node && node!==canvas;node=node.offsetParent as HTMLElement|null) {
    offset+=node.offsetTop+(node.offsetParent?.clientTop??0);
  }
  const top=canvas.getBoundingClientRect().top+offset*zoom;
  return {top,bottom:top+el.offsetHeight*zoom,height:el.offsetHeight*zoom};
}

// 连线始终按同一条源码流程生成。分组顺序变化时，绕到节点外侧。
export function Flow({scene,viewport,points,groups,view,point,step,path,folds,zoom,focus,map,fold,select,lesson,move,ask,jump,layers,spread,toggleSpread,outline,tree,opened,toggle}:Props){
  const content=useRef<HTMLDivElement>(null);
  const pending=useRef<ReturnType<typeof capture>|null>(null);
  const pan=useRef<Animation|null>(null);
  const [paths,setPaths]=useState<{d:string;active:boolean;test:boolean}[]>([]);
  const [bounds,setBounds]=useState([0,1]);
  function track() {
    const el=viewport.current!;
    if(el.scrollHeight) setBounds([el.scrollTop/el.scrollHeight,el.clientHeight/el.scrollHeight]);
  }
  useLayoutEffect(()=>{
    const canvas=content.current!, root=canvas.closest(".reading")!;
    function remember(event:Event){
      pending.current=outline && canAnimate(canvas) && (event.target as Element).closest("button")
        ? capture(canvas):null;
    }
    root.addEventListener("click",remember,true);
    return ()=>{root.removeEventListener("click",remember,true);pending.current=null;};
  },[outline]);
  useLayoutEffect(()=>{
    const canvas=content.current!, area=viewport.current!;
    const before=pending.current;
    pending.current=null;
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
        const vertical=slot && window.getComputedStyle(slot).flexDirection==="column";
        const bottom=vertical ? slot.getBoundingClientRect().bottom : b.bottom;
        return {node,x:(b.x+b.width/2-origin.x)/scale,y:(b.y-origin.y)/scale,
          bottom:(bottom-origin.y)/scale,left:(b.left-origin.x)/scale};
      });
      const next:typeof paths=[];
      const seen=new Set<string>();
      boxes.slice(1).forEach((b,i)=>{
        const a=boxes[i];
        if(a.node===b.node)return;
        const route=a.y+"-"+b.y;
        if(seen.has(route))return;
        seen.add(route);
        const side=Math.min(a.left,b.left)-8-4*(i%3);
        const ay=a.y+a.node.getBoundingClientRect().height/(2*zoom);
        const by=b.y+b.node.getBoundingClientRect().height/(2*zoom);
        const adjacent=b.y>a.bottom&&!boxes.some(box=>box.y>a.y&&box.y<b.y);
        const mid=(a.bottom+b.y)/2;
        const d=adjacent?
          `M${a.x} ${a.bottom} C${a.x} ${mid} ${b.x} ${mid} ${b.x} ${b.y-3}`:
          `M${a.left} ${ay} H${side} V${by} H${b.left-3}`;
        next.push({d,active:points[i+1]===point,test:points[i+1].id==="test"});
      });
      setPaths(next);track();
    }
    function position(){
      const el=area;
      pan.current?.cancel();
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
      // 书本和章节就地展开。仅当新分支放不下时才让视口跟着挪动。
      const box=(outline && !focus.group?item.querySelector(".point-row")??item:item).getBoundingClientRect();
      let pad=focus.group?14:Math.max(12,(outer.height-rect.height)*.42);
      if(focus.origin){
        const previous=focus.origin.y-outer.top-(box.top+box.height/2-rect.top);
        pad=Math.max(12,Math.min(previous,outer.height-rect.height-12));
      }
      const target=slot.querySelector<HTMLElement>("[aria-current=step]");
      const active=target && layers ? restingBounds(target,content.current!,zoom) : target?.getBoundingClientRect();
      const centerStep=active && rect.height>outer.height;
      if((layers || outline) && focus.origin && active){
        // 切章时保留标题的屏幕坐标。只有读到视野外才补滚动。
        const delta=box.top+box.height/2-focus.origin.y;
        el.scrollTop+=Math.max(active.bottom-outer.bottom+16,Math.min(delta,active.top-outer.top-16));
      } else {
        el.scrollTop+=centerStep ? active.top-outer.top-outer.height/2+active.height/2 : rect.top-outer.top-pad;
      }
      track();

      const canvas=content.current!;
      if(!outline && focus.origin && canvas.closest('[data-motion=true]') &&
          window.matchMedia?.("(prefers-reduced-motion: no-preference)").matches){
        const next=item.getBoundingClientRect();
        const dx=(focus.origin.x-next.left-next.width/2)/zoom;
        const dy=(focus.origin.y-next.top-next.height/2)/zoom;
        if(Math.hypot(dx,dy)>1){
          pan.current=canvas.animate([
            {transform:`translate(${dx}px, ${dy}px)`}, {transform:"none"},
          ],{duration:220,easing:window.getComputedStyle(canvas).getPropertyValue("--lp-ease").trim()});
        }
      }
    }
    position();
    const stop=before && outline && canAnimate(canvas) ? play(canvas,before,zoom,draw) : undefined;
    if(!stop)draw();
    const observer=window.ResizeObserver && new ResizeObserver(draw);
    observer?.observe(area);observer?.observe(canvas);
    return ()=>{stop?.();observer?.disconnect();};
  },[scene,focus,points,view,folds,point,step,zoom,groups,path.length,layers,spread,outline]);
  return <div className="read-flow">
    <div className="read-scroll" ref={viewport} onScroll={track} aria-label="理解图" tabIndex={0}>
      <div ref={content} className="read-strip" data-scene={scene}
        data-outline={outline} data-reading={!outline && path.length>0} data-layers={layers && path.length>0} style={{zoom}}>
        <svg className="read-wires" aria-hidden="true" width="100%" height="100%">
          <defs><marker id="read-tip" viewBox="0 0 8 8" refX="6" refY="4" markerWidth="7" markerHeight="7" orient="auto">
            <path d="M0 0L8 4L0 8Z" fill="context-stroke"/></marker></defs>
          {paths.map((line,i)=><path key={i} d={line.d} stroke={line.active?"#ac96ff":"#737882"}
            strokeDasharray={line.test?"4 4":undefined} markerEnd="url(#read-tip)"/>)}
        </svg>
        {groups.map(([name,members])=>{
          const closed=folds.includes(name);
          const expanded=!closed && path.length>0 && members.includes(point);
          return <section className="read-group" key={name} data-group={name} data-stack={expanded && layers} data-sprout={expanded && !layers && !outline}
            data-deep={expanded && path.length>1}>
            {outline && <div className="group-frame" aria-hidden="true"/>}
            <button className="group-title" onClick={()=>fold(name)} aria-expanded={!closed}>
              <Icon name={closed?"next":"down"} size={14}/>{name}<span>{members.length}</span>
            </button>
            {closed?<button className="folded" onClick={()=>fold(name)}>
              {members.map(p=><span key={p.id} data-point={p.id} />)}
              <Icon name="layers"/>{members.length} 个节点 · 展开
            </button>:members.map(p=><div className="read-slot" key={p.id}>
              <div className="read-point" data-point={p.id} data-active={point===p}>
              <div className="point-row">
                <button className="point-name" title={p.file+":"+p.line} onClick={()=>select(p)} aria-current={point===p?"true":undefined}>
                  <i/><span>{p.title}</span>
                </button>
                {p.question&&<button className="ask" aria-label={"追问子图："+p.question} title={"进入追问子图 · "+p.question}
                  onClick={()=>ask(p)}><Icon name="question" size={17}/></button>}
                {p.lesson&&<button className="book" aria-label={p.title+" · 教程"} title="原位展开或收起教程"
                  aria-expanded={point===p&&step>=0} onClick={()=>lesson(p)}><Icon name="book" size={17}/></button>}
              </div>
              {expanded && point===p && outline && tree && <LessonOutline root={tree} step={step} opened={opened??{}} toggle={toggle} move={move}/>}
              {expanded && point===p && !layers && !outline && <Trail path={path} step={step} move={move}/>}
              </div>
              {expanded && point===p && !outline && (layers
                ? <ExplodedLesson point={point} step={step} move={move} spread={spread} toggleSpread={toggleSpread}/>
                : <Branches path={path} step={step} move={move}/>)}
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
