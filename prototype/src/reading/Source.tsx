import { Fragment, useLayoutEffect, useRef } from "react";
import { Icon } from "../project/Icon";
import { sources, type Point, type Step } from "./model";
import { canAnimate } from "./flowMotion";
import type { Difference } from "./Changes";

function Kotlin({line}:{line:string}) {
  const tokens=line.split(/(\/\/.*|\/\*.*|"(?:[^"\\]|\\.)*"|\b(?:internal|private|class|fun|val|var|for|in|if|else|return|when|true|false|null|data|until|step|override|is|object|by|this|package|import)\b|\b\d[\d_]*\b|\b\w+(?=\())/g);
  return <>{tokens.map((token,i)=>{
    if(i%2===0) return token;
    const color=token.startsWith("/")?"comment":token.startsWith('"')?"string":/^\d/.test(token)?"number":
      /^\s*\(/.test(tokens[i+1]) && !/^(if|for|when|return)$/.test(token)?"call":"keyword";
    return <span key={i} className={"kt-"+color}>{token}</span>
  })}</>
}

export function Source({point,step,steps,move,diff,back,hide}:{
  point:Point;step:number;steps:Step[];move:(n:number)=>void;diff:Difference|null;back:()=>void;hide:()=>void;
}) {
  const line=steps[step]?.[0]??point.line;
  const scroll=useRef<HTMLDivElement>(null);
  const target=useRef<HTMLDivElement>(null);
  const previous=useRef<Point|null>(null);
  useLayoutEffect(()=>{
    const area=scroll.current;
    if(!area) return;
    const destination=diff?0:Math.max(0,(target.current?.offsetTop??0)-area.clientHeight*.30);
    const distance=Math.abs(destination-area.scrollTop);
    if (!diff && previous.current===point && steps[step] && distance<area.clientHeight && canAnimate(area)) {
      area.scrollTo({top:destination,behavior:"smooth"});
    } else area.scrollTop=destination;
    previous.current=point;
    area.scrollLeft=0;
  },[line,point,diff,step]);
  const h=diff?.hunk;
  return <section className="read-source">
    <div className="read-tabs">
      <div><span className="kt-mark"/>{h?.file??point.file}</div>
      {diff ? <><code>{diff.base.hash} → {diff.target.hash}</code><button onClick={back}><Icon name="back"/>返回图</button></>
        :<code>com.lessplain.explore</code>}
    </div>
    <div ref={scroll} className="read-code" tabIndex={0} aria-label="Kotlin 源码">
      {h?<div className="read-diff">
        <p>@@ {h.file}:{h.line} @@</p>
        {[...h.before,...h.after].map((row,i)=><div key={i} className={i<h.before.length?"del":"ins"}>
          <span>{i<h.before.length?"−":"+"}</span>{row}</div>)}
      </div>:sources[point.file].lines.map((row,i)=><Fragment key={i}>
        <div ref={i+1===line?target:null} className="read-line" data-current={i+1===line}>
          <span>{i+1}</span><code><Kotlin line={row}/></code>
        </div>
        {i+1===line && steps[step] && <article className="read-inlay">
          <div className="read-row"><Icon name="book"/><strong>{steps[step][1]}</strong>
            <button title="收起讲解" onClick={hide}><Icon name="close" size={14}/></button>
          </div>
          <p>{steps[step][2]}</p>
          <div className="read-row"><button disabled={!step} onClick={()=>move(step-1)}><Icon name="back"/>上一步</button>
            <span>{step+1} / {steps.length}</span>
            <button disabled={step===steps.length-1} onClick={()=>move(step+1)}>下一步<Icon name="arrow"/></button>
          </div>
        </article>}
      </Fragment>)}
    </div>
  </section>
}
