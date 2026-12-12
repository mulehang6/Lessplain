import { useEffect, useRef } from "react";
import type { Props } from "./Canvas";
import { Icon, type Glyph } from "./Icon";
import { type Panel } from "./model";

const previous = "    restoreDraft(s.draft)";
const oldClaim = "每次打开会话都会恢复草稿，空值会清空输入框。";
const newClaim = "仅当 draft 不为 null 时才调用 restoreDraft。空字符串仍会传入。";
function Evidence({state,send}: Props) {
  const row = (panel: Panel, icon: Glyph, title: string, description: string, status: string, ok: boolean) =>
    <button className="lp-evidence" data-target={panel==="old"?"implementation":panel} onClick={() => send({type:"panel",panel})}>
      <Icon name={icon} size={17} /><span>{title}<small>{description}</small></span>
      <em className={ok ? "lp-ok" : "lp-warn"}><Icon name={ok ? "check" : "clock"} size={13} />{status}</em>
    </button>;
  return <div className="lp-info">
    <h3>审查依据</h3>
    {row("spec","book","需求 · REQ-17","恢复会话时保留各自的草稿",state.imported ? "已关联" : "待映射",state.imported)}
    {row("old","code","实现","SessionService.kt:41",state.revised ? "已核对" : "待核验",state.revised)}
    {row("test","test","测试","快照中没有草稿",state.tracked ? "已记录缺口" : "缺少用例",false)}
  </div>;
}

export function Inspector({state,send}: Props) {
  const {panel, imported, revised, tracked} = state;
  const ref = useRef<HTMLElement>(null);
  useEffect(() => { if (ref.current) ref.current.scrollTop = 0; }, [panel,state.node]);
  const go = (panel: Panel) => send({type:"panel",panel});
  function link(title:string, detail:string, panel:Panel, icon:Glyph, tone = "") {
    return <button className="lp-record" onClick={() => go(panel)}>
      <Icon name={icon}/><span>{title}<small className={tone}>{detail}</small></span><Icon name="next" size={14}/>
    </button>;
  }
  const back = <button className="lp-return" onClick={() => go("diff")}><Icon name="back"/>返回变更审查</button>;
  const old = <><h4>原结论 · main</h4><p>{oldClaim}</p><pre>{previous.trim()}</pre></>;
  const version = <><h4>当前版本 · fix/restore-draft</h4><p>{newClaim}</p></>;
  return <aside className="lp-inspector" aria-label="代码与依据" ref={ref}>
    {panel === "diff" && <>
      <section className="lp-info lp-origin">
        <h3><Icon name="diff"/>调用条件变了</h3><p>{revised ? newClaim : "这次改动影响了「输入框如何恢复草稿？」中的一条结论。"}</p>
        <button data-target="old" onClick={() => go("old")}>对照旧结论 <Icon name="arrow" size={14}/></button>
      </section>
      <Evidence state={state} send={send}/>
    </>}
    {panel === "import" && <div className="lp-info lp-sheet">
      <h3><Icon name="import"/>导入资料</h3>
      <p>Understand Anything · 示例包</p>
      <h4>REQ-17 · 会话隔离</h4>
      <p>每个会话只显示自己的草稿。没有草稿时，输入框应为空。</p>
      <h4>匹配结果 · 1 / 2</h4>
      <article><strong className="lp-ok"><Icon name="check"/>路径、符号和版本吻合</strong>
        <pre>session/SessionService.kt:38{"\n"}openSession · fix/restore-draft</pre>
        <p>将 REQ-17 关联到打开会话的入口。</p></article>
      <article><strong className="lp-warn"><Icon name="alert"/>同名函数 · 暂不导入</strong>
        <pre>legacy/SessionService.kt:19{"\n"}openSession · v0.3</pre>
        <p>路径和版本不同，无法确认是同一处实现。</p></article>
      <button className="lp-cta" data-target="accept" onClick={() => send({type:"import"})}>
        {imported ? "已导入 · 查看变更" : "导入匹配项"}<Icon name="arrow"/></button>
      <button className="lp-return" onClick={() => go("source")}>返回源码</button>
    </div>}
    {panel === "old" && <div className="lp-info">
      <h3>输入框如何恢复草稿？ · 版本对照</h3>{old}{version}
      <button className="lp-cta" data-target="revise" onClick={() => send({type:"revise"})}>{revised ? "已保存 · 继续审查" : "保存局部修订"}</button>
      {back}
    </div>}
    {panel === "spec" && <div className="lp-info lp-sheet">
      <h3><Icon name="book"/>需求 · REQ-17</h3>
      <p>Understand Anything · {imported ? "已关联" : "导入预览"}</p>
      <h4>切换会话时隔离草稿</h4><p>每个会话只显示自己的草稿。没有草稿时，输入框应为空。</p>
      {link("查看映射","SessionService.kt:38","import","link")}
      {link("核对实现","调用方的空值判断","diff","code")}
      {link("检查测试","已有 1 个示例用例","test","test")}
      {back}
    </div>}
    {panel === "test" && <div className="lp-info">
      <h3>测试覆盖 · REQ-17</h3>
      <h4 className="lp-ok">已有用例</h4><p>快照有草稿，打开后显示保存的文本。</p>
      <h4 className="lp-warn">缺少用例</h4>
      <p>从有草稿的会话 A 切到空会话 B，输入框是否清空？</p>
      <p>根据调用条件推断，可能保留 A 的文本。还没有运行证据。</p>
      <button className="lp-cta" data-target="track" onClick={() => send({type:"track"})}>{tracked ? "查看已记录的缺口" : "记录测试缺口"}</button>
      {back}
    </div>}
    {panel === "queue" && <div className="lp-info lp-sheet">
      <h3><Icon name="clock"/>待核验</h3>
      <p>来自版本差异、测试和探索历史</p>
      <h4>需要回看</h4>
      {!revised && link("草稿恢复条件已变","main → fix/restore-draft","old","diff","lp-warn")}
      {link("空会话会留下旧草稿吗？",tracked ? "已记录 · 缺少空快照用例" : "测试对照 · 尚未记录","test","test","lp-warn")}
      <h4>暂无探索记录</h4>
      <p>plugins/ · infra/</p>
      <h4>已核对</h4>
      {revised ? link("只在草稿非空时调用","查看修订前后的依据","old","history","lp-ok") : <p>暂未核对本次修改。</p>}
      {back}
    </div>}
  </aside>;
}
