package dev.study.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
class PolicyCatalog {
    private static final TypeReference<List<PolicySearch.Clause>> CLAUSES = new TypeReference<>() {};
    private static final Pattern TITLE = Pattern.compile("(?m)^##[ \\t]+(.+)$");
    private static final Pattern PAGE = Pattern.compile("(?m)^page:[ \\t]*([0-9]{1,4})[ \\t]*$");
    private static final Pattern KEYWORDS = Pattern.compile("(?m)^keywords:[ \\t]*(.+)$");
    private final ObjectMapper mapper;
    private final Path dataFile;
    private volatile List<PolicySearch.Clause> clauses;

    PolicyCatalog(ObjectMapper mapper, @Value("${policy.data-file}") String dataFile) throws IOException {
        this.mapper = mapper;
        this.dataFile = Path.of(dataFile).toAbsolutePath().normalize();
        var fixture = new ClassPathResource("policies.json");
        try (var input = Files.isRegularFile(this.dataFile) ? Files.newInputStream(this.dataFile) : fixture.getInputStream()) {
            clauses = List.copyOf(mapper.readValue(input, CLAUSES));
        }
        var ids = new HashSet<String>();
        for (var clause : clauses) {
            if (!ids.add(clause.id()) || !clause.validFrom().isBefore(clause.validUntil())
                    || clause.page() < 0 || clause.keywords().isEmpty()) {
                throw new IllegalStateException("政策语料中有无效条款：" + clause.id());
            }
        }
    }

    List<PolicySearch.Clause> clauses() {
        return clauses;
    }

    synchronized int importDocument(ImportDocument input) throws IOException {
        if (input.site() == null || !input.site().matches("[A-Z0-9_-]{2,12}")
                || input.version() == null || !input.version().matches("[A-Za-z0-9._-]{1,40}")
                || input.source() == null || input.source().isBlank() || input.source().length() > 120
                || input.validFrom() == null || input.validUntil() == null || !input.validFrom().isBefore(input.validUntil())
                || input.markdown() == null || input.markdown().length() > 24_000) {
            throw new IllegalArgumentException("站点、版本、标题、日期区间或 Markdown 长度不符合要求");
        }
        var imported = parse(input);
        var next = new ArrayList<>(clauses.stream()
                .filter(clause -> !clause.site().equals(input.site()) || !clause.version().equals(input.version()))
                .toList());
        if (next.stream().anyMatch(clause -> clause.site().equals(input.site())
                && input.validFrom().isBefore(clause.validUntil()) && clause.validFrom().isBefore(input.validUntil()))) {
            throw new IllegalStateException("同一站点的政策版本生效区间不能重叠");
        }
        if (next.size() + imported.size() > 500) {
            throw new IllegalArgumentException("学习版最多保存 500 条政策");
        }
        next.addAll(imported);
        persist(next);
        clauses = List.copyOf(next);
        return imported.size();
    }

    private List<PolicySearch.Clause> parse(ImportDocument input) {
        String markdown = input.markdown().replace("\r\n", "\n");
        var matcher = TITLE.matcher(markdown);
        var titles = new ArrayList<String>();
        var starts = new ArrayList<Integer>();
        var ends = new ArrayList<Integer>();
        while (matcher.find()) {
            titles.add(matcher.group(1).strip());
            starts.add(matcher.start());
            ends.add(matcher.end());
        }
        if (titles.isEmpty() || titles.size() > 30) {
            throw new IllegalArgumentException("请用 ## 标题提供 1–30 条条款");
        }
        var imported = new ArrayList<PolicySearch.Clause>();
        for (int index = 0; index < titles.size(); index++) {
            int contentEnd = index + 1 < titles.size() ? starts.get(index + 1) : markdown.length();
            String body = markdown.substring(ends.get(index), contentEnd).strip();
            var pageMatcher = PAGE.matcher(body);
            int page = pageMatcher.find() ? Integer.parseInt(pageMatcher.group(1)) : 0;
            var keywordMatcher = KEYWORDS.matcher(body);
            String rawKeywords = keywordMatcher.find() ? keywordMatcher.group(1) : titles.get(index);
            var keywords = Pattern.compile("[,，、]").splitAsStream(rawKeywords)
                    .map(String::strip).filter(word -> word.length() >= 2).distinct().limit(15).toList();
            String text = KEYWORDS.matcher(PAGE.matcher(body).replaceAll("")).replaceAll("").strip();
            if (text.isBlank() || text.length() > 2000 || keywords.isEmpty()) {
                throw new IllegalArgumentException("每条需要 1–2000 字正文和至少一个两字关键词");
            }
            String id = "%s/%s/%02d".formatted(input.site(), input.version(), index + 1);
            imported.add(new PolicySearch.Clause(id, input.site(), input.version(), input.validFrom(),
                    input.validUntil(), input.source(), page, text, keywords));
        }
        return imported;
    }

    private void persist(List<PolicySearch.Clause> data) throws IOException {
        Files.createDirectories(dataFile.getParent());
        Path temp = Files.createTempFile(dataFile.getParent(), ".policies-", ".tmp");
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), data);
            try {
                Files.move(temp, dataFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, dataFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    record ImportDocument(String site, String version, String source, LocalDate validFrom,
                          LocalDate validUntil, String markdown) {}
}
