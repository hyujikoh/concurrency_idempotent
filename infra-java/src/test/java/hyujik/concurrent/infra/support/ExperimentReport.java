package hyujik.concurrent.infra.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 실험 결과를 마크다운 표로 모아 콘솔에 출력하고 build/reports/experiments 아래에 저장한다.
 */
public final class ExperimentReport {

    private final String title;
    private final List<String> columns;
    private final List<List<String>> rows = Collections.synchronizedList(new ArrayList<>());

    public ExperimentReport(String title, String... columns) {
        this.title = title;
        this.columns = List.of(columns);
    }

    public void add(Object... cells) {
        rows.add(Arrays.stream(cells).map(String::valueOf).toList());
    }

    public String toMarkdown() {
        StringBuilder markdown = new StringBuilder("### ").append(title).append("\n\n");
        markdown.append(row(columns)).append('\n');
        markdown.append(row(columns.stream().map(column -> "---").toList())).append('\n');
        rows.forEach(cells -> markdown.append(row(cells)).append('\n'));
        return markdown.toString();
    }

    public void writeTo(String fileName) {
        String markdown = toMarkdown();
        System.out.println("\n" + markdown);
        try {
            Path directory = Path.of("build", "reports", "experiments");
            Files.createDirectories(directory);
            Files.writeString(directory.resolve(fileName + ".md"), markdown);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String row(List<String> cells) {
        return cells.stream().collect(Collectors.joining(" | ", "| ", " |"));
    }
}
