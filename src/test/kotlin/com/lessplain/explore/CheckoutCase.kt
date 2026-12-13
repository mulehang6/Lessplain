package com.lessplain.explore

import com.lessplain.model.*
import com.lessplain.storage.sha256
import java.nio.file.Path
import kotlin.io.path.*

/** 两个本地提交，两个文件，循环走完阈值的两边。只在测试临时目录创建。 */
internal class CheckoutCase(val dir: Path) {
    private val cart = """
        from pricing import discount

        def checkout(amounts):
            total = 0
            for amount in amounts:
                rate = discount(amount)
                paid = round(amount * rate)
                total += paid
            return total

        print(checkout([80, 100, 120]))
    """.trimIndent() + "\n"
    private val rule = """
        def discount(amount):
            if amount >= 100:
                return 0.9
            return 1.0

        RECEIPT_WIDTH = 48
    """.trimIndent() + "\n"

    private fun run(vararg args: String): String {
        val process = ProcessBuilder(*args).directory(dir.toFile()).redirectErrorStream(true).apply {
            environment()["GIT_AUTHOR_DATE"] = "2026-01-01T00:00:00Z"
            environment()["GIT_COMMITTER_DATE"] = "2026-01-01T00:00:00Z"
        }.start()
        val value = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { value }
        return value
    }

    fun prepare() {
        dir.createDirectories()
        run("git", "init", "-q")
        for (current in listOf(false, true)) {
            dir.resolve("cart.py").writeText(if (current) cart else cart.replace("round(", "int("))
            dir.resolve("pricing.py").writeText(if (current) rule else rule.replace(">=", ">").replace("48", "32"))
            run("git", "add", "cart.py", "pricing.py")
            run("git", "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
                "-c", "commit.gpgsign=false", "commit", "-qm", if (current) "include threshold" else "initial")
            val expected = if (current) "278" else "288"
            check(run("python3", "-B", "cart.py").trim() == expected)
        }
    }

    private fun n(id: String, label: String, line: Int, price: Boolean = false): GraphNode {
        val text = if (price) rule else cart
        return GraphNode(id, label, anchor = SourceAnchor(if (price) "pricing.py" else "cart.py", null,
            text.lines()[line - 1], sha256(text), line), flowRoles = when (id) {
            "start" -> listOf("start")
            "total" -> listOf("end")
            else -> emptyList()
        })
    }

    private fun edge(a: String, b: String, condition: String? = null) =
        GraphEdge("$a-$b", a, b, "control_flow", condition)

    val graph = UnderstandingGraph(
        listOf(n("start", "初始化总额", 4), n("item", "取下一件商品", 5), n("price", "查询折扣", 6),
            n("gate", "金额达到 100 元？", 2, true), n("yes", "按九折计价", 3, true),
            n("no", "保留原价", 4, true), n("paid", "金额取整", 7), n("add", "累计实付", 8), n("total", "返回总额", 9)),
        listOf(edge("start", "item"), edge("item", "price", "还有商品"), edge("price", "gate"),
            edge("gate", "yes", "是"), edge("gate", "no", "否"), edge("yes", "paid"), edge("no", "paid"),
            edge("paid", "add"), edge("add", "item"), edge("item", "total", "已结算")),
        clusters = listOf(GraphCluster("cart", "购物车", listOf("start", "item", "price")),
            GraphCluster("rule", "优惠规则", listOf("gate", "yes", "no")),
            GraphCluster("pay", "结算", listOf("paid", "add", "total"))),
    )
    val record = UnderstandingRecord("checkout", 1, null, null, "满 100 元会打折吗？", "", null, graph, 1L)
    fun compare() = RevisionDiff(dir).compare(graph, "HEAD~1", "HEAD")
    fun trace(): String {
        dir.resolve("record.py").writeText(record.recorder())
        run("python3", "-B", "record.py", "--watch", "amount,rate,paid,total", "--", "cart.py")
        return dir.resolve("lessplain-run.json").readText()
    }
}
