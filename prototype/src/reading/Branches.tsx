import { Icon } from "../project/Icon";
import { containsStep, type Branch } from "./lesson";

export type LessonProps = {
  path: Branch[];
  step: number;
  move: (step: number, depth?: number) => void;
};

export function Trail({path, step, move}: LessonProps) {
  if (path.length < 2) return null;
  return <nav className="lesson-trail" aria-label="教程路径">
    {path.map((part, i) => i === path.length - 1
      ? <strong key={i} title={part.title}>{part.title}</strong>
      : <button key={i} title={part.title} onClick={()=>move(step, i)}>
          <Icon name={i===0?"back":"next"} size={13}/>
          <span>{i===0 ? (part.children[0].kind==="file"?"全部文件":"全部章节") : part.title}</span>
        </button>)}
  </nav>;
}

// 各行等高，曲线和文字共享同一组中心点。步骤切换只移动高亮，不重新展开整棵树。
export function Branches({path, step, move}: LessonProps) {
  const branch = path[path.length-1];
  const count = branch.children.length;
  const reading = branch.children[0].kind==="step";
  const rows = branch.children.map((item,i) => ({
    item,
    y: (i + .5) * 100 / count,
    active: containsStep(item,step),
  }));
  return <section className="lesson-sprout" aria-label={branch.title} key={path.map(p=>p.title).join("/")}>
    <svg className="lesson-curves" aria-hidden="true" viewBox="0 0 100 100" preserveAspectRatio="none">
      {rows.map(({item,y,active})=>
        <g key={item.first} data-lit={active && reading}>
          <path className="across" vectorEffect="non-scaling-stroke" d={`M0 50 C46 50 46 ${y} 100 ${y}`}/>
          <path className="below" vectorEffect="non-scaling-stroke" d={`M0 0 V${y-8} Q0 ${y} 36 ${y} H100`}/>
        </g>)}
    </svg>
    {reading && <div aria-hidden="true" className="leaf-focus"
      style={{height:100/count+"%",transform:"translateY("+100*(step-branch.first)+"%)"}}/>}
    {rows.map(({item,active},i) => {
      const leaf=item.kind==="step";
      return <button key={item.first} className="lesson-leaf"
        aria-current={leaf && active?"step":undefined}
        aria-label={item.title} title={item.title}
        style={{animationDelay:30*i+"ms"}}
        onClick={()=>move(active ? step : item.first, leaf ? path.length-1 : path.length)}>
        <i/>
        {leaf?<small>{i+1}</small>:<Icon name={item.kind==="file"?"file":"book"} size={15}/>}
        <span>{item.title}</span>
        {!leaf && <><small>{item.count} 步</small><Icon name="next" size={13}/></>}
      </button>;
    })}
  </section>;
}
