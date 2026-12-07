package hyujik.concurrent.infra.support

import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections

/** 실험 결과를 마크다운 표로 모아 콘솔에 출력하고 build/reports/experiments 아래에 저장한다. */
class ExperimentReport(private val title: String, private vararg val columns: String) {

    private val rows: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    fun add(vararg cells: Any) {
        rows += cells.map { it.toString() }
    }

    fun toMarkdown(): String = buildString {
        append("### ").append(title).append("\n\n")
        appendLine(row(columns.toList()))
        appendLine(row(columns.map { "---" }))
        rows.forEach { appendLine(row(it)) }
    }

    fun writeTo(fileName: String) {
        val markdown = toMarkdown()
        println("\n$markdown")
        val directory = Files.createDirectories(Path.of("build", "reports", "experiments"))
        Files.writeString(directory.resolve("$fileName.md"), markdown)
    }

    private fun row(cells: List<String>) = cells.joinToString(" | ", "| ", " |")
}
