import { Fragment, useLayoutEffect, useRef, useState } from "react";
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
  const [questions,setQuestions]=useState<Record<string,string[]>>({});
  const key=JSON.stringify([point.id,point.details?.findIndex(file=>file.steps===steps),step]);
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
  },[line,point,diff,step,steps]);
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
          <BubbleQuestion key={key} saved={questions[key]??[]} save={q=>setQuestions({...questions,[key]:[...questions[key]??[],q]})}
            step={step} count={steps.length} move={move}/>
        </article>}
      </Fragment>)}
    </div>
  </section>
}

function BubbleQuestion({saved,save,step,count,move}:{
  saved:string[];save:(question:string)=>void;step:number;count:number;move:(n:number)=>void;
}){
  const [editing,edit]=useState(false);
  const [draft,set]=useState("");
  if(!editing)return <>
    {saved.map((text,i)=><p className="bubble-pending" key={i}>待回答 · {text}</p>)}
    <div className="read-row">
      <button disabled={!step} onClick={()=>move(step-1)}><Icon name="back"/>上一步</button>
      <span>{step+1} / {count}</span>
      <button className="bubble-question" onClick={()=>edit(true)}><Icon name="question"/>提问</button>
      <button disabled={step===count-1} onClick={()=>move(step+1)}>下一步<Icon name="arrow"/></button>
    </div>
  </>;
  return <form className="bubble-ask" onSubmit={e=>{
    e.preventDefault();
    if(draft.trim()){save(draft.trim());set("");edit(false);}
  }}>
    <textarea autoFocus aria-label="输入问题" value={draft} onChange={e=>set(e.target.value)}
      placeholder="关于这条讲解，你想问什么？" onKeyDown={e=>{
        if(e.key==="Escape")edit(false);
        if(e.key==="Enter"&&!e.shiftKey&&!e.nativeEvent.isComposing){e.preventDefault();e.currentTarget.form?.requestSubmit();}
      }}/>
    <button type="button" onClick={()=>{set("");edit(false);}}>取消</button>
    <button disabled={!draft.trim()}>保存问题</button>
  </form>
}
