import { Icon } from "./Icon";
import type { Props } from "./Canvas";
import type { Action, Panel, State } from "./model";

export function guideStage(s:State) {
  function hint(title:string,body:string,label:string,action:Action,target:string) {
    return {title,body,label,action,target};
  }
  const page = (panel:Panel):Action => ({type:"panel",panel});
  switch (s.step) {
    case 0:
      if(s.panel==="source" && s.graph==="messages")
        return hint("消息从哪里读出来？","这三个方框是同一张图里的三个步骤。点「读取快照」，编辑器会定位到函数，并显示关联图的数量。","定位读取快照",{type:"select",node:"load"},"load");
      return hint("为什么切换会话后，输入框还留着旧草稿？","这是同事留下的两张理解图，一张讲消息，一张讲输入框。先从图历史打开第一张，看切换会话时读了什么。","打开「历史消息如何恢复？」",{type:"graph",graph:"messages"},"messages");
    case 1:
      if(s.panel==="compare")
        return hint("两张图只在一处相交","两张原图都引用了 main 的 SnapshotStore.kt 第 16 行。把重复的「读取快照」画一次，就能看到同一份数据去了哪里。","查看组合图",{type:"graph",graph:"both"},"join");
      if(s.panel==="source" && s.graph==="draft")
        return hint("第二张图解释了输入框","旧实现会把空草稿变成空字符串。消息列表和输入框有什么关系？把两张原图放在一起看。","并排看两张原图",page("compare"),"compare");
      if(s.panel==="materials" || s.panel==="history")
        return hint("还有谁用这份快照？","这里列的是两次提问保存的完整理解图。打开第二张，沿草稿这条路径看下去。","打开「输入框如何恢复草稿？」",{type:"graph",graph:"draft"},"draft");
      if(s.file!=="load") return hint("回到共同的函数","打开读取快照的实现，查看引用它的图。","打开 SnapshotStore.kt",{type:"file",node:"load"},"");
      return hint("同一个函数出现在两张图里","点编辑器右上角的「2 张关联图」，从源码找回另一个问题。","查看 2 张关联图",page("materials"),"materials");
    case 2:
      if(s.panel==="import")
        return hint("规定写在哪里？","设计说明要求空会话清空输入框。只把文件、函数和版本都匹配的那一条关联到本次修改。","关联需求并打开 Diff",{type:"import"},"accept");
      if(!s.semantic)
        return hint("同一份快照，两种用途","左路恢复消息，右路恢复草稿。试试按功能查看项目，找到这两条路径跨了哪些目录。","项目按功能查看",{type:"semantic"},"semantic");
      return hint("确认会话切换的预期行为","项目树按功能组织了已有源码。接下来从外部设计资料里找找，空草稿应该怎么处理。","预览外部资料",page("import"),"import");
    case 3:
      if(s.panel==="old")
        return hint("旧图的哪句话过期了？","空值现在会跳过恢复函数。只更新草稿图的这条判断，消息图和旧版依据都保留。","保存局部修订",{type:"revise"},"revise");
      if(s.panel!=="diff") return hint("检查调用方","查看两个版本的条件差异。","打开 Diff",page("diff"),"diff");
      return hint("新代码多了一个判断","看编辑器绿色的三行。如果草稿是 null，原本负责清空输入框的函数还会执行吗？","对照旧图的结论",page("old"),"old");
    case 4:
      if(s.panel==="test" && !s.emptySession)
        return hint("试一次没有草稿的会话","中间是已有测试，下面是教学模拟。A 的文字还没发送，切到没有草稿的 B，看看两个版本的输入框。","切到会话 B",{type:"empty"},"empty");
      if(s.panel==="test")
        return hint("现有测试漏掉了这次切换","共用输入框时，旧版会清空，修改后可能留下 A 的文字。模拟只能解释风险，仍需用真实测试验证。","记录缺少的测试",{type:"track"},"track");
      return hint("现在有测试能证明安全吗？","需求规定空会话不能显示别人的草稿。对照已有测试，看它验证的是哪一种情况。","检查测试用例",page("test"),"test");
    default:
      if(s.panel!=="queue") return hint("还有什么没查完？","回到待核验列表，查看刚才记录的问题。","查看待核验",page("queue"),"queue");
      return hint("查到了风险，还缺一次验证","消息和草稿来自同一份快照，但只有草稿改了调用条件。下次点测试缺口，就能接着检查空会话。","完成引导",{type:"finish"},"");
  }
}

export function Guide({state,send}:Props) {
  const item=guideStage(state);
  return <section className="coach" aria-label="新手引导">
    <header><Icon name="book" size={15}/>演示引导 · {state.step+1} / 6
      <span>{["认识理解图","从源码找图","项目知识","维护旧图","分层审查","回看缺口"][state.step]}</span>
      <button aria-label="暂时关闭引导" onClick={()=>send({type:"pause"})}><Icon name="close"/></button>
    </header>
    <div aria-live="polite"><h3>{item.title}</h3><p>{item.body}</p></div>
    <footer><button onClick={()=>send({type:"pause"})}>自由探索</button>
      {state.step>0 && <button onClick={()=>send({type:"guide",step:state.step-1})}>上一步</button>}
      <button className="primary-action" onClick={()=>send(item.action)}>{item.label}<Icon name="arrow" size={14}/></button>
    </footer>
  </section>;
}
