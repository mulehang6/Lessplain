import { Icon } from "../project/Icon";
import { containsStep, type Branch } from "./lesson";

export type Disclosure = Record<string,boolean>;

type Props = {
  root: Branch;
  step: number;
  opened: Disclosure;
  toggle: (key:string, open:boolean)=>void;
  move: (step:number)=>void;
};

// 目录展开与阅读游标独立。浏览其他文件时，编辑器仍留在当前讲解点。
export function LessonOutline({root,step,opened,toggle,move}:Props) {
  function row(item:Branch,key:string,depth:number,number:number) {
    const leaf=item.kind==="step";
    const selected=containsStep(item,step);
    const expanded=opened[key]??selected;
    const icon=item.kind==="folder"?"folder":item.kind==="section"?"layers":
      item.kind==="chapter" && depth>1?"book":"file";
    return <li key={key}>
      <button className="outline-row" data-row={key} aria-label={item.title}
        style={{paddingLeft:6+Math.min(depth,4)*15}}
        aria-expanded={leaf?undefined:expanded}
        aria-current={leaf && selected?"step":undefined}
        onClick={()=>leaf?move(item.first):toggle(key,!expanded)}>
        {leaf && selected && <i aria-hidden="true" className="outline-highlight"/>}
        {leaf?<small>{number}</small>:<>
          <Icon name={expanded?"down":"next"} size={13}/><Icon name={icon} size={15}/>
        </>}
        <span>{item.title}</span>
      </button>
      {!leaf && expanded && <ul>
        {item.children.map((child,i)=>row(child,key+"."+i,depth+1,i+1))}
      </ul>}
    </li>;
  }
  return <nav className="lesson-outline" aria-label="教程目录">
    <ul>{row(root,"0",0,0)}</ul>
  </nav>;
}
