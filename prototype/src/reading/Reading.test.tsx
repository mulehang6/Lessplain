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

test("节点细节按窗口滚动，左右换节点，Esc 返回主图",async()=>{
  await click("展开细节");
  await click("上游节点");
  assert.equal(document.querySelectorAll(".detail-item").length,4);
  for(let i=0;i<5;i++)await act(()=>window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"ArrowDown"})) && undefined);
  assert.match(get(".detail-main").textContent!,/6 \/ 12/);
  assert.match(get(".read-inlay").textContent!,/只看当前项目/);
  await click("下游节点");
  assert.equal(document.querySelectorAll(".detail-item").length,2);
  await act(()=>{window.dispatchEvent(new window.KeyboardEvent("keydown",{key:"Escape"}));});
  assert.equal(document.querySelector(".detail-fan"),null);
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
