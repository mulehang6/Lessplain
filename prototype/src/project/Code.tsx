import { useEffect, useRef, useState } from "react";
import type { Props } from "./Canvas";
import { Icon } from "./Icon";
import { nodes, originals, records, type NodeId } from "./model";

const source: Record<Exclude<NodeId,"clear">, string[]> = {
  open: [
    "suspend fun openSession(id: Id) {",
    "    val s = loadSnapshot(id)",
    "    restoreMessages(s.messages)",
    "    if (s.draft != null) {",
    "        restoreDraft(s.draft)",
    "    }",
    "    showSession()",
    "}",
  ],
  load: [
    "fun loadSnapshot(id: Id): Snapshot {",
    "    val row = db.find(id)",
    "    return Snapshot(",
    "        messages = row.messages,",
    "        draft = row.draft,",
    "    )",
    "}",
  ],
  messages: [
    "fun restoreMessages(items: List<Item>) {",
    "    timeline.clear()",
    "    timeline.addAll(items)",
    "    timeline.scrollToEnd()",
    "}",
  ],
  draft: [
    "fun restoreDraft(text: String?) {",
    "    input.text = text.orEmpty()",
    "    input.moveToEnd()",
    "}",
  ],
};
const previous = "    restoreDraft(s.draft)";
const testCode = [
  "@Test",
  "fun restoresSavedDraft() {",
  '    saveDraft(id, "hello")',
  "    openSession(id)",
  '    assertEquals("hello", input.text)',
  "}",
];

function tokens(line: string) {
  return line.split(/(".*?"|\b(?:val|fun|suspend|if|return|null)\b|\w+(?=\()|@Test)/g).map((token,i) =>
    i%2 === 0 ? token : <span key={i} className={token.startsWith('"') ? "str" : token === "@Test" ? "anno" :
      /^(val|fun|suspend|if|return|null)$/.test(token) ? "kw" : "fn"}>{token}</span>);
}

function Example({review,state,send}:Props & {review:boolean}) {
  const empty=state.emptySession;
  const section=useRef<HTMLElement>(null);
  useEffect(()=>{
    if(state.panel==="test" && empty) section.current?.scrollIntoView?.({block:"nearest"});
  },[empty,state.panel]);
  const [draft,setDraft]=useState("明天十点开会");
  return <section className="example" ref={section}>
    <header><Icon name="message"/>会话切换 · 教学模拟</header>
    <div className="example-tabs">
      <button aria-pressed={!empty} onClick={()=>send({type:"filled"})}>会话 A · 有草稿</button>
      <button aria-pressed={empty} data-target="empty" onClick={()=>send({type:"empty"})}>会话 B · 无草稿</button>
    </div>
    <p>{empty ? "B 的快照里 draft = null。假设两个会话共用输入框。" : "在 A 写一句话，不发送。再点会话 B 看输入框。"}</p>
    <label>main<input aria-label="原版输入框" placeholder="输入框为空" value={empty?"":draft} readOnly={empty} onChange={e=>setDraft(e.target.value)}/></label>
    {review && <label>修改后<input aria-label="修改后输入框" placeholder="输入框为空" value={draft} readOnly/></label>}
    {empty && <p>{review ? "修改后跳过了 restoreDraft(null)。如果没有其他清理逻辑，A 的文字就会留下。" : "原版调用 restoreDraft(null)，把输入框清空。"}</p>}
  </section>;
}

export function Code({state:s,send}:Props) {
  const diff=s.panel==="diff" || s.panel==="old";
  const test=s.panel==="test" || s.panel==="queue";
  const id=diff||test?"open":s.file==="clear"?"draft":s.file;
  const n=nodes[id];
  const lines=test?testCode:[...source[id]];
  if(diff) lines.splice(3,0,previous);
  else if(id==="open"&&!test) lines.splice(3,3,previous);
  const linked=originals.filter(g=>records[g].path.some(node=>nodes[node].file===n.file));
  const targets:Record<string,NodeId>={loadSnapshot:"load",restoreDraft:"draft",restoreMessages:"messages",openSession:"open",orEmpty:"clear"};
  const focus=s.file==="clear"?1:0;
  return <section className="lp-code">
    <div className="lp-file"><i/>{test?"SessionTest":n.file}.kt
      <span>{diff?"main → fix/restore-draft":test?"fix/restore-draft":"main"}</span>
    </div>
    <div className="lp-revision">
      <span>shared　›　{test?"test":n.dir}　›　{test?"restoresSavedDraft":n.symbol}</span>
      {!test && !diff && <button data-target="materials" onClick={()=>send({type:"panel",panel:"materials"})}><Icon name="graph"/>{linked.length} 张关联图</button>}
    </div>
    <div className="lp-lines">{lines.map((line,i)=>{
      const deleted=diff&&i===3, added=diff&&i>3&&i<=6;
      const number=(test?8:n.line)+i-(diff&&i>3?1:0);
      const target=targets[line.match(/\w+(?=\()/)?.[0]??""];
      const content=<><span>{number}</span><b>{deleted?"−":added?"+":""}</b><code>{tokens(line)}</code></>;
      const active=!diff&&!test&&i===focus;
      const tone=deleted?"del":added?"ins":active?"focus":"";
      return <div key={i} className="line-wrap">
        {target && !deleted ? <button className={tone} title={"定位到"+nodes[target].label}
          onClick={()=>send({type:"select",node:target})}>{content}</button> : <div className={tone}>{content}</div>}
      </div>;
    })}</div>
    <Example state={s} send={send} review={diff||test}/>
  </section>;
}
