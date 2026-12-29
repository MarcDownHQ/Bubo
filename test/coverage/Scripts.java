import java.nio.file.*;
import java.util.*;
import org.jacoco.core.analysis.*;
import org.jacoco.core.tools.ExecFileLoader;

class Scripts {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        var data = new ExecFileLoader();
        data.load(dir.resolve("gradle.exec").toFile());
        Map<String, Map<Integer, Boolean>> sources = new TreeMap<>();
        var analyzer = new Analyzer(data.getExecutionDataStore(), cls -> {
            String name = cls.getSourceFileName();
            if (name == null || !name.endsWith(".gradle")) return;
            var lines = sources.computeIfAbsent(name, key -> new TreeMap<>());
            for (int n = Math.max(1, cls.getFirstLine()); n <= cls.getLastLine(); n++) {
                var instructions = cls.getLine(n).getInstructionCounter();
                if (instructions.getTotalCount() > 0) {
                    lines.merge(n, instructions.getCoveredCount() > 0, Boolean::logicalOr);
                }
            }
        });
        analyzer.analyzeAll(dir.resolve("classes").toFile());
        sources.forEach((name, lines) -> System.out.printf("%d %d %s%n",
                Collections.frequency(lines.values(), true), lines.size(), name));
    }
}
