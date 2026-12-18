import { useLayoutEffect, useRef } from "react";
import { Icon } from "../project/Icon";
import { sources, type Point, type Step } from "./model";

type Props = {
  point: Point;
  step: number;
  move: (step: number) => void;
  spread: boolean;
  toggleSpread: () => void;
};

type Sheet = { title: string; first: number; steps: Step[] };
type FileLayer = { title?: string; first: number; chapters: Sheet[] };

// 用和源码气泡相同的全篇序号。没有单独文件名的教程直接使用章节标题。
export function filesFor(lesson: NonNullable<Point["lesson"]>) {
  const files: FileLayer[] = [];
  let first = 0;
  for (const {file, title, steps} of lesson.chapters) {
    let layer = files.at(-1);
    if (!layer || layer.title !== file) {
      layer = {title: file, first, chapters: []};
      files.push(layer);
    }
    layer.chapters.push({title, first, steps});
    first += steps.length;
  }
  return files;
}

// 缩影取自当前行前后三行，保留缩进和空行。让行号在窄窗口也能独立使用。
function LineMap({file, line}: {file: Point["file"]; line: number}) {
  const lines = sources[file].lines;
  return <svg className="line-map" aria-hidden="true" viewBox="0 0 66 21" width="66" height="21">
    {Array.from({length:7}, (_,i)=>{
      const source = lines[line-4+i];
      if (!source?.trim()) return null;
      const x = Math.min(32, source.search(/\S/)*1.2);
      return <rect key={i} x={x} y={i*3} rx=".7" height={i===3?2:1.4}
        width={Math.min(66-x,source.trim().length*1.1)} fill="currentColor" opacity={i===3?1:.32}/>;
    })}
  </svg>;
}

const pageSize = 5;

function Chapter({chapter, number, point, step, move, spread}: Omit<Props,"toggleSpread"> & {
  chapter: Sheet; number: number;
}) {
  const {first, title, steps} = chapter;
  const active = step>=first && step<first+steps.length;
  const open = active || spread;
  const start = active ? Math.floor((step-first)/pageSize)*pageSize : 0;
  const end = Math.min(steps.length,start+pageSize);
  return <section className="folio-sheet" data-open={open} data-chosen={active} aria-label={title}>
    <div className="sheet-face">
      <button className="sheet-name" aria-label={title} aria-current={active?"true":undefined}
        onClick={()=>move(active ? step : first)}>
        <small>{String(number).padStart(2,"0")}</small>
        <strong>{title}</strong>
        <span>{steps.length} 步</span>
        <Icon name={active?"target":"next"} size={14}/>
      </button>
      {open && <div className="sheet-body">
        {steps.slice(start,end).map(([line,label],i)=>{
          const index = first+start+i;
          return <button className="sheet-step" key={index} title={point.file+":"+line+" · "+label}
            aria-label={label} aria-current={index===step?"step":undefined} onClick={()=>move(index)}>
            <i aria-hidden="true"/><small>{start+i+1}</small><span>{label}</span>
            <LineMap file={point.file} line={line}/><code>L{line}</code>
          </button>;
        })}
        {steps.length>pageSize && <div className="sheet-pages">
          <button aria-label="上一组步骤" disabled={!start} onClick={()=>move(first+start-1)}><Icon name="back"/></button>
          {start+1}–{end} / {steps.length}
          <button aria-label="下一组步骤" disabled={end===steps.length} onClick={()=>move(first+end)}><Icon name="arrow"/></button>
        </div>}
      </div>}
    </div>
  </section>;
}

export function ExplodedLesson(props: Props) {
  const {point,step,move,spread,toggleSpread} = props;
  const lesson = point.lesson!;
  const files = filesFor(lesson);
  const deck = useRef<HTMLDivElement>(null);
  const last = useRef(new Map<HTMLElement,{x:number;y:number}>());
  // 用布局坐标记录各层的位置，缩放、画布滚动和父级平移不会被重复计入。
  useLayoutEffect(()=>{
    const root = deck.current!;
    const motion = root.closest("[data-motion=true]") &&
      window.matchMedia?.("(prefers-reduced-motion: no-preference)").matches;
    const next = new Map<HTMLElement,{x:number;y:number}>();
    for (const el of root.querySelectorAll<HTMLElement>(".folio-sheet, .folio-file")) {
      const x = el.offsetLeft, y = el.offsetTop;
      next.set(el,{x,y});
      const previous = last.current.get(el);
      if (!previous || (previous.x===x && previous.y===y)) continue;
      if (!el.animate) continue;
      const transform = getComputedStyle(el).transform;
      const shift = transform==="none" ? undefined : new DOMMatrix(transform);
      const dx = previous.x-x + (shift?.m41??0);
      const dy = previous.y-y + (shift?.m42??0);
      el.getAnimations().forEach(a=>a.cancel());
      if (motion) el.animate([{transform:"translate("+dx+"px,"+dy+"px)"},{transform:"none"}],
        {duration:250,easing:getComputedStyle(root).getPropertyValue("--lp-ease").trim()});
    }
    last.current=next;
  },[step,spread]);
  return <div className="folio" ref={deck} role="group" aria-label={lesson.folder+" · 教程"}>
    <div className="folio-tab">
      <span><Icon name="folder"/>{lesson.folder}</span>
      {lesson.chapters.length>1 && <button onClick={toggleSpread} aria-expanded={spread}
        title={spread?"只展开正在阅读的章节":"同时展开所有章节"}>
        <Icon name="layers" size={15}/>{spread?"聚焦当前章":"摊开各章"}
      </button>}
    </div>
    {files.map((file,i)=>{
      const selected = step>=file.first && step<(files[i+1]?.first??Infinity);
      return <div className="folio-section" key={file.first} data-selected={selected}
        role="group" aria-label={file.title??lesson.folder}>
        {file.title && <button className="folio-file" aria-label={file.title}
          onClick={()=>move(selected?step:file.first)}>
          <Icon name="file"/>{file.title}
          <small>{file.chapters.length} 章</small>
        </button>}
        {file.chapters.map((chapter,j)=>
          <Chapter key={chapter.first} {...props} chapter={chapter} number={j+1}/>)}
      </div>;
    })}
  </div>;
}
