package com.lessplain.tutorial

import com.lessplain.storage.questionsPage
import com.intellij.mcpserver.*
import com.intellij.mcpserver.impl.McpServerService
import com.intellij.mcpserver.impl.util.asTools
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.lessplain.storage.sha256
import com.lessplain.storage.graphMaterialReferences
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.uiRead
import com.lessplain.mcp.LessplainQueryTools
import com.lessplain.mcp.LessplainGraphTools
import com.lessplain.mcp.LessplainTutorialTools
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** 使用平台真实工具反射器生成 schema 并执行全部 11 个工具，不启动 MCP 服务。 */
class TutorialMcpTest {
    @Test fun `all structured schemas and complete create edit answer feedback workflows execute`() {
        Class.forName("org.eclipse.emf.common.util.CommonUtil")
        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createFixtureBuilder("LessplainTutorialMcp", true).fixture
        fixture.setUp()
        try {
            val project = fixture.project
            lateinit var tutorials: TutorialService
            lateinit var graphs: UnderstandingService
            onEdt { tutorials = project.getService(TutorialService::class.java); graphs = project.getService(UnderstandingService::class.java) }
            val loaded = CountDownLatch(1)
            graphs.readBackground({ graphs.repository }) { loaded.countDown() }
            assertTrue(loaded.await(10, TimeUnit.SECONDS))
            val path = Path.of(requireNotNull(project.basePath)).resolve("Flow.txt")
            Files.createDirectories(path.parent)
            Files.writeString(path, "fun run(): Flow<Event> = TODO()")
            onEdt { uiRead {
                val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path))
                FileEditorManager.getInstance(project).openTextEditor(OpenFileDescriptor(project, file, 0), true)!!.selectionModel.setSelection(11, 22)
            } }
            val tools = listOf(LessplainQueryTools(), LessplainGraphTools(), LessplainTutorialTools()).flatMap { it.asTools() }.associateBy { it.descriptor.name }
            assertEquals(11, tools.size)
            assertTrue(tools.keys.all { it.startsWith("lessplain_") })
            assertTrue(tools.getValue("lessplain_tutorial_create").descriptor.inputSchema.prettyPrint().contains("\"diagrams\""))
            assertContains(tools.getValue("lessplain_source_resolve").descriptor.inputSchema.prettyPrint(), "相对于项目根目录的源码文件路径")
            val seen = mutableSetOf<String>()
            fun invoke(name: String, args: String): McpToolCallResult = runBlocking {
                seen += name
                val tool = tools.getValue(name)
                val json = Json.parseToJsonElement(args).jsonObject
                val info = McpCallInfo(1, ClientInfo("test", "1"), project, tool.descriptor, json, buildJsonObject {}, McpServerService.McpSessionOptions(McpServerService.AskCommandExecutionMode.ASK))
                withContext(McpCallAdditionalDataElement(info)) {
                    tool.call(json)
                }
            }
            fun call(name: String, args: String): JsonObject {
                val response = invoke(name, args)
                assertFalse(response.isError, response.toString())
                val value = assertNotNull(response.structuredContent, "需要真实 structuredContent")
                assertEquals(true, value["ok"]?.jsonPrimitive?.boolean, value.toString())
                return value["data"]!!.jsonObject
            }
            val source = call("lessplain_source_resolve", """{"path":"Flow.txt","context":"fun run(): Flow<Event> = TODO()","focus":"Flow<Event>"}""")
            val sourceId = source["sourceId"]!!.jsonPrimitive.content
            val captured = call("lessplain_context", """{"question":"何时执行？"}""")
            val contextId = captured["contextId"]!!.jsonPrimitive.content
            call("lessplain_context", """{"contextId":"$contextId"}""")
            val simulation = """{"id":"cold","language":"kotlin","code":"println(1)","scenarios":[{"id":"on","label":"执行","steps":[{"highlightLines":[1],"caption":"打印","stdout":"1\n"}]}]}"""
            val diagram = """{"id":"delivery","graph":{"nodes":[{"id":"flow","label":"Flow"}],"edges":[]}}"""
            val created = call("lessplain_tutorial_create", """{"contextId":"$contextId","title":"Flow","markdown":"# Flow\n\n旧的说明\n\n![图](lessplain://diagram/delivery)\n\n![模拟](lessplain://simulation/cold)\n\n<!-- lessplain:step start -->\n\n## 开始","diagrams":[$diagram],"simulations":[$simulation]}""")
            val tutorialId = created["tutorial"]!!.jsonObject["id"]!!.jsonPrimitive.content
            assertEquals(tutorialId, call("lessplain_tutorial_create", """{"contextId":"$contextId","title":"Flow","markdown":"# Flow\n\n旧的说明\n\n![图](lessplain://diagram/delivery)\n\n![模拟](lessplain://simulation/cold)\n\n<!-- lessplain:step start -->\n\n## 开始","diagrams":[$diagram],"simulations":[$simulation]}""")["tutorial"]!!.jsonObject["id"]!!.jsonPrimitive.content)
            call("lessplain_tutorial_read", """{"query":"说明"}""")
            call("lessplain_tutorial_read", """{"id":"$tutorialId"}""")
            val edited = call("lessplain_tutorial_update", """{"id":"$tutorialId","expectedRevision":1,"edits":[{"find":"# Flow\r\n\r\n旧的说明","replace":"# Flow\r\n\r\n收集时执行"}]}""")
            assertTrue(edited["markdown"]!!.jsonPrimitive.content.startsWith("# Flow\n\n收集时执行"))
            call("lessplain_tutorial_update", """{"id":"$tutorialId","expectedRevision":1,"diagram":{"id":"delivery","graph":{"nodes":[{"id":"flow","label":"新的 Flow"}],"edges":[]}}}""")
            call("lessplain_tutorial_update", """{"id":"$tutorialId","expectedRevision":1,"simulation":{"id":"cold","language":"kotlin","code":"println(2)","scenarios":[{"id":"on","label":"执行","steps":[{"highlightLines":[1],"caption":"打印","stdout":"2\n"}]}]}}""")
            val wholeFunction = call("lessplain_source_resolve",
                """{"path":"Flow.txt","context":"fun run(): Flow<Event> = TODO()","focus":"fun run(): Flow<Event> = TODO()"}""")
            val fullSourceId = wholeFunction["sourceId"]!!.jsonPrimitive.content
            assertEquals("Flow<Event>", tutorials.store.source(sourceId).focus)
            val createdGraph = call("lessplain_graph_create", """{"contextId":"$contextId","title":"运行入口","graph":{"nodes":[{"id":"flow","label":"返回事件流","sourceId":"$fullSourceId"}],"edges":[]}}""")
            val graphId = createdGraph["id"]!!.jsonPrimitive.content
            val complete = """{"graphId":"$graphId","tutorialId":"$tutorialId"}"""
            val nodeStep = """{"graphId":"$graphId","nodeId":"flow","tutorialId":"$tutorialId","stepId":"start"}"""
            assertEquals(call("lessplain_link", complete), call("lessplain_link", complete))
            call("lessplain_link", nodeStep)
            val links = graphs.repository.graphMaterialReferences(graphId)
            assertEquals(setOf(null, "flow"), links.map { it.graph.nodeId }.toSet())
            assertTrue(invoke("lessplain_link", nodeStep.replace("\"start\"", "\"missing\"")).isError)
            assertTrue(invoke("lessplain_link", nodeStep.replace("\"flow\"", "\"missing\"")).isError)
            onEdt { tutorials.catalog.placeNew(tutorialId, "Flow", listOf("课程", "运行节点")) }
            val folderLink = """{"graphId":"$graphId","nodeId":"flow","folderPath":["课程","运行节点"]}"""
            val folder = call("lessplain_link", folderLink)
            assertNotNull(folder["folderId"])
            assertEquals(folder, call("lessplain_link", folderLink))
            assertTrue(invoke("lessplain_link", folderLink.replace("运行节点", "不存在")).isError)
            assertTrue(invoke("lessplain_link", folderLink.dropLast(1) + ""","stepId":"start"}""").isError)
            val focusedAnchor = graphs.repository.getRecord(graphId).graph.nodes.single().anchor!!
            assertEquals("fun run(): Flow<Event> = TODO()", focusedAnchor.focusedText)
            assertEquals("fun run(): Flow<Event> = TODO()", focusedAnchor.text)
            val restoredSourceId = createdGraph["graph"]!!.jsonObject["nodes"]!!.jsonArray.single().jsonObject["sourceId"]!!.jsonPrimitive.content
            assertEquals("fun run(): Flow<Event> = TODO()", tutorials.store.source(restoredSourceId).focus)
            assertEquals(0, tutorials.store.source(restoredSourceId).start)
            onEdt { uiRead {
                val animation = com.lessplain.ide.source.SourceScrollAnimation()
                try {
                    com.lessplain.ide.source.navigateToSource(project, focusedAnchor, animation)
                    assertNull(FileEditorManager.getInstance(project).selectedTextEditor!!.selectionModel.selectedText)
                } finally { animation.dispose() }
            } }
            call("lessplain_graph_update", """{"id":"$graphId","expectedRevision":1,"graph":{"nodes":[{"id":"flow","label":"准备事件流","sourceId":"$fullSourceId"}],"edges":[]}}""")
            val revisedGraph = graphs.repository.getRecord(graphId)
            onEdt { uiRead {
                val manager = FileEditorManager.getInstance(project)
                manager.openFiles.forEach(manager::closeFile)
                graphs.select(revisedGraph, "flow", navigateSource = false)
            } }
            Files.writeString(path, "fun run() = Unit")
            onEdt { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) }
            val nodeCapture = call("lessplain_context", """{"question":"图节点冻结了什么？"}""")
            val frozenSource = nodeCapture["sources"]!!.jsonArray.single().jsonObject
            assertEquals("fun run(): Flow<Event> = TODO()", frozenSource["focus"]!!.jsonPrimitive.content)
            assertEquals(0, frozenSource["start"]!!.jsonPrimitive.int)
            assertEquals(focusedAnchor.version, frozenSource["version"]!!.jsonPrimitive.content)
            lateinit var annotation: TutorialAnnotation
            onEdt { annotation = tutorials.annotationDraft(tutorialId, 0, 6, "question"); tutorials.store.createAnnotation(annotation.copy(text = "为什么？")); tutorials.submitQuestion(annotation.id) }
            val pending = call("lessplain_tutorial_read", """{"view":"annotations","id":"$tutorialId","kind":"question","status":"pending"}""")
            val questionId = pending["items"]!!.jsonArray.single().jsonObject["questionId"]!!.jsonPrimitive.content
            assertTrue(pending["sources"]!!.jsonArray.isNotEmpty())
            call("lessplain_tutorial_update", """{"answer":{"questionId":"$questionId","markdown":"因为开始收集了。","materialId":"$graphId"}}""")
            assertEquals("answered", tutorials.store.annotation(annotation.id).status)
            val replayArgs = buildJsonObject {
                putJsonObject("answer") { put("questionId", questionId); put("markdown", tutorials.store.annotation(annotation.id).answer); put("materialId", graphId) }
            }.toString()
            call("lessplain_tutorial_update", replayArgs)
            onEdt { tutorials.deleteAnnotation(annotation.id) }
            val deletionDeadline = System.nanoTime() + 5_000_000_000L
            while (tutorials.store.annotations(tutorialId).isNotEmpty() && System.nanoTime() < deletionDeadline) Thread.sleep(10)
            assertTrue(tutorials.store.annotations(tutorialId).isEmpty(), "确认删除必须完成持久化后才发布")
            val deletedAnswer = invoke("lessplain_tutorial_update", replayArgs)
            assertTrue(deletedAnswer.isError)
            assertEquals("NOT_FOUND", deletedAnswer.structuredContent?.get("error")?.jsonObject?.get("code")?.jsonPrimitive?.content)
            assertTrue(tutorials.store.annotations(tutorialId).isEmpty())
            assertEquals(graphId, graphs.repository.getRecord(graphId).id)
            val frozen = graphs.core.captureContext(graphId, "flow", graphs.repository.getRecord(graphId).graph.nodes.single().anchor)
            val feedback = graphs.core.prepareQuestion("这是测试缺陷反馈", frozen.token).question
            call("lessplain_graph_update", """{"feedbackIds":["${feedback.id}"]}""")
            call("lessplain_graph_update", """{"feedbackIds":["${feedback.id}"]}""")
            assertTrue(graphs.repository.questionsPage(null, "", false, 0, 100).items.none { it.id == feedback.id })
            call("lessplain_graph_read", """{"id":"$graphId"}""")

            val transactionalContext = graphs.core.captureContext(graphId, "flow", graphs.repository.getRecord(graphId).graph.nodes.single().anchor)
            val transactional = graphs.core.prepareQuestion("回执写入失败时不能丢失反馈", transactionalContext.token).question
            val feedbackArgs = """{"feedbackIds":["${transactional.id}"]}"""
            graphs.repository.connect().use { db -> db.createStatement().use {
                it.execute("CREATE TRIGGER fail_feedback_receipt BEFORE INSERT ON requests WHEN NEW.operation='feedback_consume' BEGIN SELECT RAISE(ABORT, '模拟回执写入失败'); END")
            } }
            assertTrue(invoke("lessplain_graph_update", feedbackArgs).isError)
            assertEquals(transactional, graphs.repository.getQuestion(transactional.id))
            assertEquals(transactionalContext, graphs.repository.getContext(transactionalContext.token))
            graphs.repository.connect().use { db -> db.createStatement().use { it.execute("DROP TRIGGER fail_feedback_receipt") } }

            tutorials.store.flush()
            val blocked = PathManager.getConfigDir().resolve("lessplain/tutorials").resolve(sha256(project.locationHash))
                .resolve(tutorialId).resolve("reading.json.tmp")
            Files.createDirectory(blocked)
            try {
                tutorials.store.saveReading(tutorialId, TutorialReadingState())
                assertEquals("PERSISTENCE_FAILED", assertFailsWith<TutorialProblem> { tutorials.store.flush() }.code)
                val graphQuestion = graphs.core.prepareQuestion("图问题的答复独立保存", transactionalContext.token).question
                val answerArgs = """{"answer":{"questionId":"${graphQuestion.id}","markdown":"答复已保存"}}"""
                val graphAnswer = call("lessplain_graph_update", answerArgs)
                assertEquals(graphAnswer, call("lessplain_graph_update", answerArgs))
                assertEquals("答复已保存", graphs.repository.answersForQuestion(graphQuestion.id).single().answer)
                val consumed = call("lessplain_graph_update", feedbackArgs)
                assertEquals(transactional.text, consumed["feedback"]!!.jsonArray.single().jsonObject["question"]!!.jsonPrimitive.content)
                assertEquals(consumed, call("lessplain_graph_update", feedbackArgs))
                assertEquals(consumed, call("lessplain_graph_update", """{"feedbackIds":["${transactional.id}","${transactional.id}"]}"""))
                com.lessplain.storage.UnderstandingRepository(Path.of(requireNotNull(project.basePath))).use { reopened ->
                    val payload = com.google.gson.Gson().toJson(listOf(transactional.id))
                    val replay = reopened.request("feedback:${sha256(payload)}", "feedback_consume", payload) { error("回执必须可从磁盘重放") }
                    assertEquals(consumed, Json.parseToJsonElement(replay))
                }
            } finally { Files.delete(blocked) }
            val stale = invoke("lessplain_graph_delete", """{"id":"$graphId","expectedRevision":1}""")
            assertEquals("REVISION_CONFLICT", stale.structuredContent?.get("error")?.jsonObject?.get("code")?.jsonPrimitive?.content)
            val deleteGraph = """{"id":"$graphId","expectedRevision":2}"""
            assertEquals(call("lessplain_graph_delete", deleteGraph), call("lessplain_graph_delete", deleteGraph))
            call("lessplain_tutorial_delete", """{"id":"$tutorialId","expectedRevision":2}""")
            assertEquals(tools.keys, seen)
        } finally { onEdt { uiRead { FileEditorManager.getInstance(fixture.project).openFiles.forEach { FileEditorManager.getInstance(fixture.project).closeFile(it) } }; fixture.tearDown() } }
    }
    private fun onEdt(action: () -> Unit) = ApplicationManager.getApplication().invokeAndWait(action)
}
