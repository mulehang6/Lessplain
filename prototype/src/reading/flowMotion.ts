// 用流程 ID 关联重排前后的节点。记录屏幕坐标，视口为了定位而发生的滚动也算入位移。
type Sample = {rect:DOMRect; el:HTMLElement};
type Frame = {
  nodes:Map<string,Sample>;
  groups:Map<string,Sample>;
  scene:string;
  selected?:Sample;
  outline?:HTMLElement;
  reader?:string;
};

export function canAnimate(el:HTMLElement) {
  return !!el.closest('[data-motion=true]') && !!el.animate &&
    !!window.matchMedia?.("(prefers-reduced-motion: no-preference)").matches;
}

export function capture(canvas:HTMLElement):Frame {
  const nodes=new Map<string,Sample>(), groups=new Map<string,Sample>();
  for(const el of canvas.querySelectorAll<HTMLElement>("[data-point]")){
    const visible=el.closest<HTMLElement>(".folded")??el;
    nodes.set(el.dataset.point!,{el:visible,rect:visible.getBoundingClientRect()});
  }
  for(const el of canvas.querySelectorAll<HTMLElement>("[data-group]")){
    const frame=el.querySelector<HTMLElement>(".group-frame")!;
    groups.set(el.dataset.group!,{el,rect:frame.getBoundingClientRect()});
  }
  const current=canvas.querySelector<HTMLElement>(".outline-row[aria-current=step]");
  const outline=canvas.querySelector<HTMLElement>("[data-point] > .lesson-outline:not([inert])")??undefined;
  return {
    nodes,groups,scene:canvas.dataset.scene!,
    selected:current?{el:current,rect:current.getBoundingClientRect()}:undefined,
    outline,reader:outline?.parentElement?.dataset.point,
  };
}

export function displacement(before:DOMRect,after:DOMRect,zoom:number){
  return {x:(before.left-after.left+(before.width-after.width)/2)/zoom,y:(before.top-after.top)/zoom};
}

const shift=(x:number,y:number)=>"translate("+x+"px,"+y+"px)";

// 清理函数在连续点击、切换布局或卸载时立即执行。克隆只用作折叠时的残影。
export function play(canvas:HTMLElement,before:Frame,zoom:number,draw:()=>void){
  const after=capture(canvas);
  const animations:Animation[]=[];
  const copies:HTMLElement[]=[];
  const easing=window.getComputedStyle(canvas).getPropertyValue("--lp-ease").trim()||"ease-out";
  function run(el:HTMLElement,from:Keyframe,to:Keyframe,duration=250){
    animations.push(el.animate([from,to],{duration,easing}));
  }
  function ghost(source:HTMLElement){
    const copy=source.cloneNode(true) as HTMLElement;
    copy.inert=true;
    copy.setAttribute("aria-hidden","true");
    copy.removeAttribute("data-point");
    copy.querySelectorAll("[aria-current]").forEach(el=>el.removeAttribute("aria-current"));
    copies.push(copy);
    return copy;
  }
  if(before.scene!==after.scene){
    // 推进和退出使用同一个提问节点作为镜头原点。
    const entering=after.scene!=="main";
    const anchor=(entering?before:after).nodes.get(entering?after.scene:before.scene)?.rect;
    if(!anchor)return;
    const bounds=canvas.getBoundingClientRect();
    const transformOrigin=(anchor.left+anchor.width/2-bounds.left)/zoom+"px "+
      (anchor.top+20*zoom-bounds.top)/zoom+"px";
    run(canvas,{transformOrigin,transform:entering?"scale(.92)":"scale(1.08)",opacity:.12},
      {transformOrigin,transform:"scale(1)",opacity:1});
  } else {
    for(const [key,{el,rect}] of after.groups){
      const old=before.groups.get(key);
      const frame=el.querySelector<HTMLElement>(".group-frame")!;
      const label=el.querySelector<HTMLElement>(".group-title")!;
      if(!old){
        run(frame,{opacity:0},{opacity:1});
        run(label,{opacity:0},{opacity:1});
        continue;
      }
      const {x,y}=displacement(old.rect,rect,zoom);
      if(Math.abs(y)+Math.abs(x)+Math.abs(old.rect.height-rect.height)<1)continue;
      run(frame,{transform:shift(x,y)+" scaleY("+old.rect.height/rect.height+")"},{transform:"none"});
      run(label,{transform:shift(x,y)},{transform:"none"});
    }
    const folded=new Set<HTMLElement>();
    for(const [id,{el,rect}] of after.nodes){
      const old=before.nodes.get(id);
      if(!old)continue;
      const {x,y}=displacement(old.rect,rect,zoom);
      const wasFolded=old.el.classList.contains("folded");
      if(el.classList.contains("folded")){
        if(!wasFolded){
          const copy=ghost(old.el);
          const bounds=canvas.getBoundingClientRect();
          Object.assign(copy.style,{position:"absolute",pointerEvents:"none",zIndex:"2",
            left:(old.rect.left-bounds.left)/zoom+"px",top:(old.rect.top-bounds.top)/zoom+"px",
            width:old.rect.width/zoom+"px",height:old.rect.height/zoom+"px",overflow:"hidden"});
          copy.dataset.traveler=id;
          canvas.append(copy);
          run(copy,{transform:"none",opacity:1},{transform:shift(-x,-y+(rect.height-old.rect.height)/(2*zoom))+" scale(.92)",opacity:0});
        }
        if(!folded.has(el)){
          folded.add(el);
          run(el,wasFolded?{transform:shift(x,y)}:{opacity:0},{transform:"none",opacity:1});
        }
        continue;
      }
      const resizes=!wasFolded && Math.abs(old.rect.height-rect.height)>1;
      if(!resizes && !wasFolded && Math.abs(x)+Math.abs(y)<1)continue;
      const from:Keyframe={transform:shift(x,y)}, to:Keyframe={transform:"none"};
      if(wasFolded){
        from.opacity=0;
        from.transform=shift(x,y+(old.rect.height-rect.height)/(2*zoom))+" scale(.94)";
        to.opacity=1;
      }
      if(resizes){
        // 槽位先占住终态的空间，邻居只平移一次。卡片自身裁切真实目录，文字不缩放。
        const height=rect.height/zoom+"px";
        run(el.parentElement!,{height},{height});
        from.height=old.rect.height/zoom+"px";
        to.height=height;
        if(before.reader===id && before.outline && after.reader!==id){
          const copy=ghost(before.outline);
          el.append(copy);
          run(copy,{opacity:1},{opacity:0},150);
        }
      }
      run(el,from,to);
    }
    const start=before.selected, end=after.selected;
    if(start && end && before.reader===after.reader && start.el!==end.el && start.el.isConnected){
      const highlight=end.el.querySelector<HTMLElement>(".outline-highlight")!;
      const parent=displacement(before.nodes.get(before.reader!)!.rect,after.nodes.get(after.reader!)!.rect,zoom);
      const delta=displacement(start.rect,end.rect,zoom);
      const x=delta.x-parent.x, y=delta.y-parent.y;
      run(highlight,{transform:shift(x,y)},{transform:"none"},150);
    }
  }
  if(!animations.length)return;
  let frame=0,stopped=false;
  function clear(){
    stopped=true;
    window.cancelAnimationFrame(frame);
    animations.forEach(a=>a.cancel());
    copies.forEach(el=>el.remove());
  }
  function tick(){
    if(stopped)return;
    if(animations.every(a=>a.playState==="finished"||a.playState==="idle"))clear();
    draw();
    if(!stopped)frame=window.requestAnimationFrame(tick);
  }
  tick();
  return clear;
}
