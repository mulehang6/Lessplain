import {test, beforeEach, afterEach} from "node:test";
import assert from "node:assert/strict";
import {JSDOM} from "jsdom";
import {act} from "react";
import type {Root} from "react-dom/client";
import Reading from "./Reading";
import {compare,flow,refs,sources} from "./model";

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

test("左右换讲解文件，上下换分支，气泡跟随同一原节点",async()=>{
  const viewport=get(".read-scroll");
  Object.defineProperties(viewport,{clientWidth:{value:450},clientHeight:{value:600}});
  viewport.scrollTop=135;
  const original=get('[data-point="files"]');
  const cluster=original.closest(".read-group");
  const count=document.querySelectorAll(".read-point").length;
  await click("找出有改动的文件 · 细节");
  assert.ok(original===get('[data-point="files"]'));
  assert.ok(original.parentElement===get(".detail-fan").parentElement);
  assert.equal(original.textContent,"找出有改动的文件");
  assert.ok(Number(get(".read-strip").style.zoom)<1);
  assert.ok(cluster===get(".detail-fan").closest(".read-group"));
  assert.equal(document.querySelectorAll(".read-point").length,count);
  get(".read-map");
  const wheel=new window.WheelEvent("wheel",{deltaY:1,bubbles:true,cancelable:true});
  await act(()=>{get(".detail-item").dispatchEvent(wheel);});
  assert.ok(wheel.defaultPrevented);
  assert.equal(get(".read-inlay .read-row:last-child span").textContent,"2 / 7");
  assert.equal(document.querySelectorAll(".detail-item").length,4);
  for(let i=0;i<4;i++)await act(()=>{window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"ArrowDown"}));});
  assert.match(get(".read-inlay").textContent!,/6 \/ 7/);
  assert.match(get(".read-inlay").textContent!,/只看当前项目/);
  await click("下一篇讲解");
  assert.match(get(".detail-heading").textContent!,/解析文件对象/);
  assert.match(original.textContent!,/找出有改动的文件/);
  assert.match(get(".read-inlay").textContent!,/每次读取一对字段/);
  await click("下一步");
  assert.match(get(".read-inlay").textContent!,/2 \/ 5/);
  await act(()=>{window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"ArrowLeft"}));});
  assert.match(get(".read-inlay").textContent!,/只看当前项目/);
  await act(()=>{window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"Escape"}));});
  assert.equal(document.querySelectorAll(".detail-fan").length,0);
  assert.ok(original===get('[data-point="files"]'));
  assert.equal(Number(get(".read-strip").style.zoom),1);
  assert.equal(viewport.scrollTop,135);
  assert.equal(document.querySelectorAll(".read-inlay").length,0);
});

test("单条细讲直接接在原节点旁，不显示翻页和序号",async()=>{
  const node=get('[data-point="filter"]');
  await click("区分问题内和同文件其他 · 细节");
  assert.ok(node.previousElementSibling===get(".detail-fan"));
  assert.equal(node.textContent,"区分问题内和同文件其他");
  assert.equal(get(".detail-heading").textContent,"归属判断");
  assert.equal(document.querySelectorAll(".detail-fan button").length,1);
  assert.equal(get(".detail-item small").textContent,"Change.kt:61");
  await click("区分问题内和同文件其他 · 细节");
  assert.equal(document.querySelectorAll(".detail-fan").length,0);
});

test("气泡直接提问，输入时方向键不换页，问题只属于当前条目",async()=>{
  await click("展开细节");
  await click("提问",".read-inlay");
  const input=get<HTMLTextAreaElement>(".bubble-ask textarea");
  await act(()=>{
    Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,"value")!.set!.call(input,"为什么去掉上下文？");
    input.dispatchEvent(new window.Event("input",{bubbles:true}));
    input.dispatchEvent(new window.KeyboardEvent("keydown",{bubbles:true,key:"ArrowRight"}));
  });
  assert.match(get(".detail-heading").textContent!,/一个块有多大/);
  await click("保存问题");
  assert.match(get(".read-inlay").textContent!,/待回答 · 为什么去掉上下文/);
  await click("下一条");
  assert.doesNotMatch(get(".read-inlay").textContent!,/待回答/);
  await click("上一步");
  assert.match(get(".read-inlay").textContent!,/为什么去掉上下文/);
});

test("视角保持展开，选择分组会改变焦点及源码",async()=>{
  await click("工具");
  assert.equal(document.querySelectorAll(".read-views").length,0);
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
  assert.doesNotMatch(get(".read-tools").textContent!,/查找|折叠/);
  const shortcut=new window.KeyboardEvent("keydown",{key:"f",ctrlKey:true,cancelable:true});
  await act(()=>{window.dispatchEvent(shortcut);});
  assert.equal(shortcut.defaultPrevented,false);
  await click("收起分组 Change.kt");
  assert.equal(document.querySelectorAll(".folded").length,1);
  await click("展开分组 Change.kt");
  assert.equal(document.querySelectorAll(".folded").length,0);
  await click("全部收起");
  assert.equal(document.querySelectorAll(".folded").length,select.options.length);
  await click("全部展开");
  assert.equal(document.querySelectorAll(".folded").length,0);
  await click("收起工具");
  assert.equal(document.querySelectorAll(".read-tools").length,0);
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
  assert.equal(document.querySelectorAll(".read-diff").length,0);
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
