import {test, beforeEach, afterEach} from "node:test";
import assert from "node:assert/strict";
import {JSDOM} from "jsdom";
import {act} from "react";
import type {Root} from "react-dom/client";
import Reading from "./Reading";
import {compare,flow,refs,sources,type Step} from "./model";
import {canAnimate,displacement} from "./flowMotion";
import {filesFor} from "./ExplodedLesson";
import {lessonPath,lessonTree} from "./lesson";

const dom=new JSDOM('<div id="root"></div>',{url:"https://prototype.test"});
Object.defineProperties(globalThis,{
  window:{value:dom.window,configurable:true},
  document:{value:dom.window.document,configurable:true},
  navigator:{value:dom.window.navigator,configurable:true},
  IS_REACT_ACT_ENVIRONMENT:{value:true,configurable:true},
});
const {createRoot}=await import("react-dom/client");
let root:Root;
function get<T extends HTMLElement=HTMLElement>(selector:string) {
  const el=document.querySelector<T>(selector);
  assert.ok(el,selector);
  return el;
}
async function click(label:string,scope="") {
  const button=Array.from(document.querySelectorAll<HTMLButtonElement>(scope+" button"))
    .find(b=>[b.title,b.getAttribute("aria-label"),b.textContent?.trim()].includes(label));
  assert.ok(button,label);
  assert.ok(!button.disabled);
  await act(()=>button.click());
}
beforeEach(async()=>{
  root=createRoot(get("#root"));
  await act(()=>root.render(<Reading/>));
});
afterEach(async()=>{await act(()=>root.unmount());});

test("默认显示节点内目录，目录开合不移动源码，切步双向同步",async()=>{
  const node=get('[data-point="patch"]');
  assert.match(node.textContent!,/读取 Git 变更.*一个块有多大.*拿掉相邻.*跳过没有文本/);
  assert.equal(document.querySelectorAll(".read-slot [data-point]").length,flow.length);
  assert.equal(document.querySelectorAll(".outline-row").length,4);
  await click("读取 Git 变更",".lesson-outline");
  assert.equal(document.querySelectorAll(".outline-row").length,1);
  assert.equal(get(".read-line[data-current=true] span").textContent,"91");
  await click("读取 Git 变更",".lesson-outline");
  await click("拿掉相邻的上下文");
  assert.equal(get(".read-line[data-current=true] span").textContent,"88");
  await click("下一步",".read-inlay");
  assert.match(get(".outline-row[aria-current=step]").textContent!,/跳过没有文本/);
  await click("收起教程");
  assert.equal(document.querySelector(".lesson-outline"),null);
  await click("展开教程");
  assert.equal(get(".read-line[data-current=true] span").textContent,"91");
});

test("目录跨文件自动展开，追问、分组折叠和切换视角保留阅读位置",async()=>{
  await click("把改动关联到节点 · 教程");
  await click("复用定位结果");
  await click("保留图上的原顺序");
  await click("下一步",".read-inlay");
  assert.match(get(".outline-row[aria-current=step]").textContent!,/找到补丁中的块头/);
  await click("建立源码索引");
  get(".read-scroll").scrollTop=128;
  await click("追问子图");
  assert.equal(get(".read-strip").dataset.scene,"hit");
  await click("返回提问处");
  assert.equal(get(".read-scroll").scrollTop,128);
  assert.equal(get('.outline-row[aria-label="建立源码索引"]').getAttribute("aria-expanded"),"true");
  await click("工具");await click("视角");
  await click("折叠");
  get(".folded");
  await click("展开");
  await click("流程角色");
  assert.equal(get('[data-group="匹配"] [aria-current=step]').getAttribute("aria-label"),"找到补丁中的块头");
  assert.equal(get(".read-line[data-current=true] span").textContent,"90");
});

test("位移按缩放还原，键盘与减少动态效果均跳过动画",()=>{
  const canvas=get(".read-strip");
  assert.deepEqual(displacement(new window.DOMRect(50,60,240,30),new window.DOMRect(25,100,250,50),.8),{x:25,y:-50});
  Object.defineProperty(canvas,"animate",{value:()=>{},configurable:true});
  Object.defineProperty(window,"matchMedia",{configurable:true,value:()=>({matches:false})});
  try{
    assert.equal(canAnimate(canvas),false);
    Object.defineProperty(window,"matchMedia",{configurable:true,value:()=>({matches:true})});
    assert.equal(canAnimate(canvas),true);
    get(".reading").dataset.motion="false";
    assert.equal(canAnimate(canvas),false);
  } finally {Reflect.deleteProperty(window,"matchMedia");}
});

test("连续点击会取消尚未结束的位移，折叠残影不接管点击，追问进出使用相反的缩放",async()=>{
  const proto=window.HTMLElement.prototype;
  const calls:{el:HTMLElement;frames:Keyframe[];cancelled:boolean}[]=[];
  const undo:(()=>void)[]=[];
  function fake(object:object, name:string, value:unknown) {
    const old=Object.getOwnPropertyDescriptor(object,name);
    Object.defineProperty(object,name,{configurable:true,value});
    undo.push(()=>{if(old)Object.defineProperty(object,name,old);else Reflect.deleteProperty(object,name);});
  }
  fake(window,"matchMedia",()=>({matches:true}));
  fake(window,"requestAnimationFrame",()=>1);
  fake(window,"cancelAnimationFrame",()=>{});
  fake(proto,"scrollTo",()=>{});
  fake(proto,"animate",function(this:HTMLElement,frames:Keyframe[]){
    const entry={el:this,frames,cancelled:false};
    calls.push(entry);
    return {playState:"running",cancel(){entry.cancelled=true;}};
  });
  fake(proto,"getBoundingClientRect",function(this:HTMLElement){
    const rows=this.querySelectorAll(".outline-row").length;
    return new window.DOMRect(20,this.matches(".outline-row")?this.dataset.row!.length*25:30,300,40+rows*28);
  });
  try {
    await click("拿掉相邻的上下文");
    assert.ok(calls.some(a=>a.el.classList.contains("outline-highlight")));
    await click("收起教程");
    assert.ok(calls.some(a=>a.frames[0].height==="152px" && a.frames[1].height==="40px"));
    await click("展开教程");
    assert.equal(calls[0].cancelled,true);
    await click("工具");await click("视角");
    await click("折叠");
    assert.equal(document.querySelectorAll("[data-traveler]").length,2);
    assert.ok(get("[data-traveler]").inert);
    await click("展开");
    assert.equal(document.querySelector("[data-traveler]"),null);
    await click("找出有改动的文件 · 教程");
    await click("追问子图");
    await click("返回提问处");
    const scenes=calls.filter(a=>a.el.classList.contains("read-strip"));
    assert.deepEqual(scenes.map(a=>a.frames[0].transform),["scale(.92)","scale(1.08)"]);
    await click("下一步",".read-inlay");
    await click("上一步",".read-inlay");
    assert.equal(get(".read-line[data-current=true] span").textContent,"83");
    get(".reading").dataset.motion="false";
    await click("收起教程");
    assert.ok(calls.every(a=>a.cancelled));
  } finally {undo.reverse().forEach(fn=>fn());}
});

test("拆解图直接保留文件夹、文件和全部章名，只有当前章抽出步骤",async()=>{
  await click("拆解");await click("把改动关联到节点 · 教程");await click("复用定位结果");await click("共享同一段行范围");
  assert.equal(get(".folio-tab span").textContent,"匹配源码");
  assert.equal(document.querySelectorAll(".folio-file").length,2);
  assert.equal(document.querySelectorAll(".folio-sheet").length,4);
  assert.equal(document.querySelectorAll(".sheet-body").length,1);
  assert.equal(get(".sheet-step[aria-current=step] code").textContent,"L94");
  assert.equal(document.querySelectorAll(".read-slot [data-point]").length,flow.length);
  await click("判断改动归属");
  assert.equal(get(".read-line[data-current=true] span").textContent,"90");
  await click("上一步",".read-inlay");
  assert.match(get(".folio-section[data-selected=true]").textContent!,/建立源码索引/);
  assert.match(get(".sheet-step[aria-current=step]").textContent!,/保留图上的原顺序/);
  await click("分支");
  assert.match(get(".lesson-trail strong").textContent!,/复用定位结果/);
  await click("拆解");
  assert.equal(get(".sheet-step[aria-current=step] code").textContent,"L96");
});

test("摊开全部章节可直接跨文件选步骤，追问返回恢复，Esc 先聚焦再关闭",async()=>{
  await click("拆解");await click("把改动关联到节点 · 教程");
  await click("摊开各章");
  assert.equal(document.querySelectorAll(".sheet-step").length,10);
  await click("收集命中节点");
  assert.equal(get(".read-line[data-current=true] span").textContent,"100");
  get(".read-scroll").scrollTop=146;
  await click("追问子图");
  assert.equal(document.querySelector(".folio"),null);
  await click("返回提问处");
  assert.equal(get(".read-scroll").scrollTop,146);
  assert.equal(document.querySelectorAll(".sheet-step").length,10);
  const escape=()=>act(()=>{window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"Escape"}));});
  await escape();
  assert.equal(document.querySelectorAll(".sheet-body").length,1);
  assert.equal(get(".sheet-step[aria-current=step] code").textContent,"L100");
  await escape();
  assert.equal(document.querySelector(".folio"),null);
  await click("展开教程");
  assert.equal(get(".sheet-step[aria-current=step] code").textContent,"L100");
});

test("单篇教程保留标题，多章直接切换，所有层的索引都能回到原始步骤",async()=>{
  for(const point of flow) {
    const steps=point.lesson!.chapters.flatMap(c=>c.steps);
    const files=filesFor(point.lesson!);
    for(const file of files)for(const chapter of file.chapters){
      assert.equal(chapter.steps[0],steps[chapter.first]);
    }
  }
  await click("拆解");
  assert.match(get(".folio").textContent!,/读取 Git 变更.*一个块有多大/);
  assert.equal(document.querySelectorAll(".sheet-step").length,2);
  await click("找出有改动的文件 · 教程");
  await click("为什么要分批？");
  await click("处理最后一批");
  await click("下一步",".read-inlay");
  assert.match(get(".folio-sheet[data-chosen=true] strong").textContent!,/读懂 Git 的输出/);
  assert.equal(get(".sheet-step[aria-current=step] code").textContent,"L59");
});

test("单篇两步直接展开，点分支与源码气泡双向同步",async()=>{
  await click("分支");
  await click("跳过没有文本块的差异");
  assert.equal(document.querySelector(".read-tools"),null);
  assert.equal(document.querySelectorAll(".lesson-leaf").length,2);
  assert.equal(document.querySelector(".lesson-trail"),null);
  assert.equal(get(".read-line[data-current=true] span").textContent,"91");
  await click("拿掉相邻的上下文");
  assert.equal(get(".read-line[data-current=true] span").textContent,"88");
  await click("下一步",".read-inlay");
  assert.match(get("[aria-current=step]").textContent!,/跳过没有文本块/);
});

test("长教程分章，进追问子图再返回时保留步骤和视口",async()=>{
  await click("分支");
  await click("找出有改动的文件 · 教程");
  assert.equal(document.querySelectorAll(".lesson-leaf").length,4);
  assert.equal(document.querySelector(".read-inlay"),null);
  await click("为什么要分批？");
  await click("处理最后一批");
  assert.equal(get(".read-line[data-current=true] span").textContent,"78");
  get(".read-scroll").scrollTop=123;
  await click("追问子图");
  assert.match(get(".read-subtitle").textContent!,/空格/);
  assert.equal(document.querySelector(".lesson-sprout"),null);
  await click("返回提问处");
  assert.equal(get(".read-scroll").scrollTop,123);
  assert.match(get("[aria-current=step]").textContent!,/最后一批/);
  await click("收起教程");
  assert.equal(document.querySelector(".read-inlay"),null);
  await click("展开教程");
  assert.equal(get(".read-line[data-current=true] span").textContent,"78");
  await click("下一步",".read-inlay");
  assert.match(get(".lesson-trail strong").textContent!,/读懂 Git 的输出/);
  assert.equal(get(".read-line[data-current=true] span").textContent,"59");
  await click("全部章节");
  assert.equal(document.querySelector(".lesson-trail"),null);
  await click("读懂 Git 的输出");
  assert.equal(get(".read-line[data-current=true] span").textContent,"59");
});

test("多文件先看文件再进章节，Esc 逐层返回，气泡跨文件前进",async()=>{
  await click("分支");
  await click("把改动关联到节点 · 教程");
  assert.equal(document.querySelectorAll(".lesson-leaf").length,2);
  await click("建立源码索引");
  await click("复用定位结果");
  await click("保留图上的原顺序");
  await click("下一步",".read-inlay");
  assert.match(get(".lesson-trail").textContent!,/判断改动归属.*拆解改动块/);
  assert.equal(get(".read-line[data-current=true] span").textContent,"90");
  await act(()=>{window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"Escape"}));});
  assert.equal(get(".lesson-trail strong").textContent,"判断改动归属");
  await click("全部文件");
  assert.equal(document.querySelector(".lesson-trail"),null);
  assert.equal(get(".read-point[data-active=true]").dataset.point,"hit");
});

test("80 步的单篇教程不会一次显示全部步骤，每个步骤都能从主图走到",()=>{
  const steps=Array.from({length:80},(_,i):Step=>[i+1,"步骤"+i,"内容"]);
  const root=lessonTree({folder:"目录",chapters:[{title:"文件",steps}]});
  steps.forEach(([,title],i)=>{
    const path=lessonPath(root,i);
    assert.ok(path.every(item=>item.children.length<=5));
    const page=path.at(-1)!;
    assert.equal(page.children[i-page.first].title,title);
  });
});

test("每个讲解点都能从目录走到非空源码行",()=>{
  for (const p of flow) {
    const root=lessonTree(p.lesson!);
    p.lesson!.chapters.flatMap(c=>c.steps).forEach(([line,title],i)=>{
      assert.ok(sources[p.file].lines[line-1]?.trim(),title);
      const page=lessonPath(root,i).at(-1)!;
      assert.equal(page.children[i-page.first].title,title);
    });
  }
});

test("视角保持展开，选择分组会改变焦点及源码",async()=>{
  await click("工具");
  assert.equal(document.querySelector(".read-views"),null);
  await click("视角");
  for(const view of ["目录","流程角色","原图","文件"]){
    await click(view);
    assert.equal(get(".read-views [aria-pressed=true]").textContent,view);
    assert.equal(get(".read-point[data-active=true]").dataset.point,"patch");
  }
  const select=get<HTMLSelectElement>("select");
  await act(()=>{select.value="Change.kt";select.dispatchEvent(new window.Event("change",{bubbles:true}));});
  assert.equal(get(".read-point[data-active=true]").dataset.point,"locate");
  assert.match(get(".read-tabs").textContent!,/Change.kt/);
  await click("折叠");
  get(".folded");
  await click("全部展开");
  assert.equal(document.querySelector(".folded"),null);
  await click("查找");
  const input=get<HTMLInputElement>(".read-search input");
  await act(()=>{
    Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,"value")!.set!.call(input,"回归验证");
    input.dispatchEvent(new window.Event("input",{bubbles:true}));
    input.dispatchEvent(new window.Event("keydown",{bubbles:true}));
  });
  assert.equal(document.querySelectorAll(".read-search button").length,1);
  await act(()=>get(".read-search button").click());
  assert.equal(get(".read-point[data-active=true]").dataset.point,"test");
  await click("收起工具");
  assert.equal(document.querySelector(".read-tools"),null);
});

test("选择基准和目标，切换范围并从 Diff 返回源码",async()=>{
  await click("工具");await click("变更");
  await click("基准版本 49ee722");
  await act(()=>get(".version-opt").click());
  await click("比较");
  assert.match(get(".changes").textContent!,/没有差异/);
  await click("交换版本");
  await click("收起工具");await click("工具");await click("变更");
  await click("目标版本 HEAD");
  await act(()=>get(".version-opt[data-index='5']").click());
  await click("比较");
  await act(()=>get(".change-list button").click());
  get(".read-diff");
  await click("返回图");
  assert.equal(document.querySelector(".read-diff"),null);
  await act(()=>get(".changes>.read-row button:last-child").click());
  assert.match(get(".change-list").textContent!,/仅同文件/);
});

test("真实改动块双向比较，包含新增文件与相同版本",()=>{
  const forward=compare(refs[5],refs[4]),reverse=compare(refs[4],refs[5]);
  assert.equal(forward.length,18);
  assert.deepEqual(forward.map(h=>h.before),reverse.map(h=>h.after));
  assert.deepEqual(forward.map(h=>h.after),reverse.map(h=>h.before));
  assert.deepEqual(compare(refs[0],refs[4]),[]);
  assert.deepEqual(compare(refs[3],refs[5]).map(x=>x.file),["ChangeDock.kt","RevisionDiff.kt"]);
  assert.deepEqual(forward.find(h=>h.line===100)?.points.map(p=>p.id),["hit"]);
});
