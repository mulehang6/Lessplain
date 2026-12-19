import { useLayoutEffect, useRef, useState, type RefObject } from "react";
import { Icon } from "../project/Icon";
import { groupOf, type Point, type View } from "./model";


export type Focus={
  id:string;
  group?:string;
  scroll?:number;keep?:boolean;
};

type Props={
  scene:string;step:number;
  points:Point[];groups:[string,Point[]][];view:View;point:Point;
  viewport:RefObject<HTMLDivElement|null>;
  folds:string[];zoom:number;focus:Focus;map:boolean;
  fold:(name:string)=>void;select:(p:Point)=>void;reveal:(p:Point)=>void;
  ask:(p:Point)=>void;jump:(name:string)=>void;
};

// 连线始终按同一条源码流程生成。分组顺序变化时，绕到节点外侧。
export function Flow({scene,viewport,points,groups,view,point,step,folds,zoom,focus,map,fold,select,reveal,ask,jump}:Props){
  const content=useRef<HTMLDivElement>(null);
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
    position();
    draw();
    const observer=window.ResizeObserver && new ResizeObserver(draw);
    observer?.observe(area);observer?.observe(canvas);
    return ()=>{observer?.disconnect();};
  },[scene,focus,points,view,folds,point,step,zoom,groups]);
  return <div className="read-flow">
    <div className="read-scroll" ref={viewport} onScroll={track} aria-label="理解图" tabIndex={0}>
      <div ref={content} className="read-strip" data-scene={scene}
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
