import { afterEach, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { JSDOM } from "jsdom";
import { act } from "react";
import type { Root } from "react-dom/client";
import App from "./project/Project";
import { currentSources, initialFrames } from "./data";
import { resolveAnchor } from "./model";
import { updatedBranchScene } from "./scenario-model";
import { storageId } from "./project/model";

const dom = new JSDOM('<div id="root"></div>', {
  url: "https://prototype.test",
});
Object.defineProperties(globalThis, {
  window: { value: dom.window, configurable: true },
  document: { value: dom.window.document, configurable: true },
  localStorage: { value: dom.window.localStorage, configurable: true },
  navigator: { value: dom.window.navigator, configurable: true },
  IS_REACT_ACT_ENVIRONMENT: { value: true, configurable: true },
});
dom.window.HTMLElement.prototype.scrollIntoView = function () {};
dom.window.HTMLDialogElement.prototype.showModal = function () {
  this.setAttribute("open", "");
};
dom.window.HTMLDialogElement.prototype.close = function () {
  this.removeAttribute("open");
};
const { createRoot } = await import("react-dom/client");
let root: Root;
beforeEach(async () => {
  localStorage.clear();
  document.body.innerHTML = '<div id="root"></div>';
  root = createRoot(document.getElementById("root")!);
  await act(async () => {
    root.render(<App />);
  });
  await click("源码探索与回放");
});
afterEach(async () => {
  await act(async () => root.unmount());
});
function element<T extends Element = HTMLElement>(selector: string): T {
  const found = document.querySelector<T>(selector);
  assert.ok(found, `Missing ${selector}`);
  return found;
}
async function click(text: string, selector = "button") {
  const found = [
    ...document.querySelectorAll<HTMLButtonElement>(selector),
  ].find((node) => node.textContent?.includes(text));
  assert.ok(found, `Missing button ${text}`);
  assert.equal(found.disabled, false);
  await act(async () => found.click());
}
async function clickLabel(label: string) {
  await act(async () =>
    element<HTMLButtonElement>(`button[aria-label="${label}"]`).click(),
  );
}
async function scene(title: string) {
  await click("体验场景");
  await click(title, ".scene-options button");
}

async function refresh() {
  await act(async () => root.unmount());
  root = createRoot(document.getElementById("root")!);
  await act(async () => root.render(<App />));
}

test("two real history entries lead through a shared source to a reversible composition", async () => {
  await click("项目理解");
  assert.equal(document.querySelectorAll(".history .record").length,2);
  assert.doesNotMatch(element(".project-tree-ide").textContent!,/理解记录|如何恢复/);
  await click("历史消息如何恢复", ".history button");
  assert.equal(document.querySelectorAll(".vertex").length,3);
  assert.doesNotMatch(element(".map").textContent!,/草稿/);
  await click("读取快照", ".vertex");
  assert.match(element(".lp-file").textContent!,/SnapshotStore/);
  assert.match(element(".lp-lines .focus").textContent!,/16.*loadSnapshot/);
  await click("2 张关联图");
  await click("输入框如何恢复", ".history button");
  assert.doesNotMatch(element(".map").textContent!,/恢复消息/);
  await click("空草稿清空输入框",".vertex");
  assert.match(element(".lp-lines .focus").textContent!,/orEmpty/);
  await click("对照原图");
  assert.equal(document.querySelectorAll(".pair .mini.load").length,2);
  await click("查看组合图",".compare button");
  assert.equal(document.querySelectorAll(".vertex").length,5);
  assert.equal(document.querySelectorAll('[data-node="load"]').length,1);
  await click("下一步",".step-tools button");
  await click("恢复消息",".inline-note button");
  assert.match(element(".lp-file").textContent!,/Timeline/);
  await clickLabel("打开图历史");
  await click("输入框如何恢复", ".history button");
  assert.match(element('.vertex[aria-pressed="true"]').textContent!,/清空输入框/);
  await clickLabel("打开图历史");
  await click("历史消息如何恢复", ".history button");
  assert.match(element('.vertex[aria-pressed="true"]').textContent!,/读取快照/);
});

test("new user can follow the guide through both originals, diff, simulation and coverage", async () => {
  await click("项目理解");
  for (const label of ["打开「历史消息","定位读取快照","查看 2 张","打开「输入框","并排看","查看组合图","项目按功能","预览外部","关联需求"]) {
    await click(label, ".coach button");
  }
  assert.equal(document.querySelectorAll(".lp-lines .ins").length,3);
  await click("对照旧图",".coach button");
  await clickLabel("暂时关闭引导");
  await refresh();
  assert.equal(document.querySelector(".coach"),null);
  await click("继续引导");
  await click("保存局部修订",".coach button");
  await click("检查测试",".coach button");
  assert.match(element(".coach").textContent!,/切到会话 B/);
  await click("会话 B",".example button");
  assert.equal(element<HTMLInputElement>('[aria-label="原版输入框"]').value,"");
  assert.equal(element<HTMLInputElement>('[aria-label="修改后输入框"]').value,"明天十点开会");
  await click("记录缺少",".coach button");
  await click("完成引导");
  await refresh();
  assert.match(element(".lp-sheet").textContent!,/已记录 · 缺少/);
  await clickLabel("打开图历史");
  await click("输入框如何恢复", ".history button");
  assert.match(element(".revision-link").textContent!,/新版只在草稿/);
  await clickLabel("打开图历史");
  await click("草稿图修订");
  assert.match(element(".lp-info").textContent!,/原结论 · main/);
  await click("重看引导");
  assert.match(element(".coach").textContent!,/1 \/ 6/);
  assert.equal(JSON.parse(localStorage.getItem(storageId)!).tracked,true);
});

test("tutorial split, pinned source, history search and pending handoff stay in the IDE",async()=>{
  await click("项目理解");
  await click("自由探索");
  const input = element<HTMLInputElement>(".history input");
  await act(async()=>{
    Object.getOwnPropertyDescriptor(dom.window.HTMLInputElement.prototype,"value")!.set!.call(input,"输入框");
    input.dispatchEvent(new dom.window.Event("input",{bubbles:true}));
  });
  assert.equal(document.querySelectorAll(".history .record").length,1);
  await click("输入框如何恢复");
  await click("随图定位");
  await click("恢复草稿",".vertex");
  assert.match(element(".lp-file").textContent!,/SnapshotStore/);
  await click("已固定");
  assert.match(element(".lp-file").textContent!,/DraftStore/);
  await clickLabel("上下分屏");
  await click("空草稿清空输入框",".lessons button");
  assert.match(element(".inlay").textContent!,/空字符串/);
  await click("节点操作");
  await click("在此追问");
  const note=element<HTMLTextAreaElement>(".node-menu textarea");
  await act(async()=>{
    Object.getOwnPropertyDescriptor(dom.window.HTMLTextAreaElement.prototype,"value")!.set!.call(note,"谁调用了它？");
    note.dispatchEvent(new dom.window.Event("input",{bubbles:true}));
  });
  await click("加入待发清单");
  await refresh();
  assert.match(element(".record").textContent!,/DraftStore.kt:13.*\n谁调用了它/);
});

test("bad project storage starts a clean guide without affecting saved replay", async () => {
  await scene("看三次重试");
  await clickLabel("尝试保存第 2 次命中");
  localStorage.setItem(storageId, '{"step":98}');
  await refresh();
  assert.match(element(".coach").textContent!, /1 \/ 6/);
  await click("源码探索与回放");
  assert.match(element(".graph-card-node.current .node-values").textContent!, /busy/);
});

test("replay controls live inside graph and repeated hits switch values on the same node", async () => {
  await scene("看三次重试");
  assert.ok(element(".graph-workspace .graph-playback"));
  assert.match(
    element(".graph-card-node.current .node-values").textContent!,
    /timeout/,
  );
  await clickLabel("尝试保存第 3 次命中");
  assert.match(
    element(".graph-card-node.current .node-values").textContent!,
    /ok/,
  );
  await clickLabel("尝试保存第 1 次命中");
  assert.match(
    element(".graph-card-node.current .node-values").textContent!,
    /timeout/,
  );
  assert.doesNotMatch(element(".code-editor").textContent!, /busy/);
  assert.equal(document.querySelector(".trace-panel"), null);
  assert.equal(document.querySelector(".event-list"), null);
});

test("backward replay and changing questions preserve each frame's cursor", async () => {
  await scene("看三次重试");
  await clickLabel("尝试保存第 2 次命中");
  await click("从历史节点", ".question-title");
  await click("重试三次", ".question-title");
  assert.match(
    element(".graph-card-node.current .node-values").textContent!,
    /busy/,
  );
  await clickLabel("上一步");
  assert.match(
    element(".graph-card-node.current .node-title").textContent!,
    /等待后重试/,
  );
  await click("全部路径", ".graph-playback button");
  assert.equal(document.querySelector(".node-values"), null);
});

test("selecting graph and source works both ways without a duplicated inspector", async () => {
  await click("创建子会话", ".graph-node");
  assert.match(element(".code-line.selected").textContent!, /val child/);
  await act(async () =>
    element<HTMLButtonElement>('button[aria-label^="第 17 行"]').click(),
  );
  assert.match(element(".graph-card-node.selected").textContent!, /安排持久化/);
  assert.equal(document.querySelector(".node-inspector"), null);
});

test("changed code exposes a comparison and a copyable request instead of a dead-end warning", async () => {
  await scene("代码改了以后");
  assert.equal(document.querySelector(".code-line.selected"), null);
  await click("查看变化", ".node-change-action");
  assert.match(element(".old-code").textContent!, /Conversation/);
  assert.match(element(".new-code").textContent!, /buildBranch/);
  await click("复制核对问题");
  assert.match(
    element<HTMLTextAreaElement>(".copy-dialog textarea").value,
    /更新对应图节点/,
  );
  assert.equal(document.querySelector(".change-dialog"), null);
});

test("receiving prepared update changes the anchor but preserves old trace evidence", async () => {
  await scene("代码改了以后");
  await click("收到更新后的图");
  assert.match(
    element(".graph-card-node.selected .node-detail").textContent!,
    /buildBranch/,
  );
  assert.match(element(".code-line.selected").textContent!, /buildBranch/);
  assert.equal(document.querySelector(".node-change-action"), null);
  await click("回放", ".graph-playback button");
  assert.match(element(".canvas-corner").textContent!, /旧代码的回放/);
  const updated = updatedBranchScene();
  assert.equal(updated.trace!.revision, initialFrames[0].trace!.revision);
  assert.equal(updated.trace!.hits[2].observation.revision, "demo-r1");
  assert.equal(
    resolveAnchor(updated.nodes[2].anchor, currentSources("missing")[0])
      .evidenceStale,
    false,
  );
});

test("followup scene shows the actual question and returns to its originating trace step", async () => {
  await scene("继续追问草稿");
  assert.match(element(".story-question").textContent!, /草稿怎样/);
  assert.doesNotMatch(
    element(".app-shell").textContent!,
    /冻结当前上下文|显式同级|显式根问题|默认子问题/,
  );
  await click("看 Agent 的回答");
  assert.match(element(".parent-breadcrumb").textContent!, /从历史节点/);
  const saved = JSON.parse(
    localStorage.getItem("understanding-prototype-v04")!,
  );
  assert.equal(
    saved.frames.find((f: { id: string }) => f.id === "B").parentId,
    "A",
  );
  await click("回到提问处");
  assert.match(
    element(".graph-card-node.current .node-title").textContent!,
    /切换会话/,
  );
  assert.match(element(".graph-playback .mono").textContent!, /4 \/ 5/);
});

test("project map still connects evidence and source, and refresh restores selection", async () => {
  await click("查看项目关系图");
  await click("Agent Runtime", ".graph-node");
  assert.match(element(".file-tabs .active").textContent!, /AgentExample/);
  assert.match(element(".project-evidence").textContent!, /shared \/ agent/);
  await act(async () => root.unmount());
  root = createRoot(document.getElementById("root")!);
  await act(async () => root.render(<App />));
  assert.match(
    element(".graph-card-node.selected").textContent!,
    /Agent Runtime/,
  );
});

test("legacy missing and ambiguous anchors remain non-navigable after reload", async () => {
  for (const mode of ["moved", "missing", "ambiguous"]) {
    const saved = JSON.parse(
      localStorage.getItem("understanding-prototype-v04")!,
    );
    saved.mode = mode;
    saved.active = "A";
    saved.view = "question";
    saved.visits.A = { nodeId: "child", cursor: -1, file: "branch" };
    await act(async () => root.unmount());
    localStorage.setItem("understanding-prototype-v04", JSON.stringify(saved));
    root = createRoot(document.getElementById("root")!);
    await act(async () => root.render(<App />));
    if (mode === "moved")
      assert.match(
        element(".code-line.selected .line-number").textContent!,
        /10/,
      );
    else assert.equal(document.querySelector(".code-line.selected"), null);
    assert.ok(document.querySelector(".change-link"));
  }
});

test("reload recovers from a saved graph with missing edges", async () => {
  const key = "understanding-prototype-v04";
  const saved = JSON.parse(localStorage.getItem(key)!);
  const frame = saved.frames.find((item: { id: string }) => item.id === saved.active);
  delete frame.trace;
  delete frame.edges;

  await act(async () => root.unmount());
  localStorage.setItem(key, JSON.stringify(saved));
  root = createRoot(document.getElementById("root")!);
  await act(async () => root.render(<App />));
  assert.ok(element(".graph-playback"));
});
