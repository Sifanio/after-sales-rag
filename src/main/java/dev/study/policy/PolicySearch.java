package dev.study.policy;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

@Service
class PolicySearch {
    private final PolicyCatalog catalog;
    private final ModelAnswerer model;

    PolicySearch(PolicyCatalog catalog, ModelAnswerer model) {
        this.catalog = catalog;
        this.model = model;
    }

    List<String> sites() {
        return catalog.clauses().stream().map(Clause::site).distinct().sorted().toList();
    }

    Result find(PolicyController.Question input) {
        var applicable = catalog.clauses().stream()
                .filter(clause -> clause.site().equals(input.site()))
                .filter(clause -> !input.orderDate().isBefore(clause.validFrom()))
                .filter(clause -> input.orderDate().isBefore(clause.validUntil()))
                .toList();
        if (applicable.isEmpty()) {
            return new Result(List.of(), "NO_APPLICABLE_POLICY", "SCOPE");
        }
        if (applicable.stream().map(Clause::version).distinct().count() > 1) {
            return new Result(List.of(), "CONFLICTING_POLICY_VERSIONS", "SCOPE");
        }
        var semantic = model.search(input.question(), applicable);
        if (semantic.isPresent() && !semantic.get().isEmpty()) {
            return new Result(semantic.get(), null, "SEMANTIC");
        }
        // Score only after scope filtering, so a close match cannot cross site or date boundaries.
        var question = input.question().toLowerCase(Locale.ROOT);
        var matches = applicable.stream()
                .map(clause -> new Match(clause, clause.keywords().stream()
                        .map(keyword -> keyword.toLowerCase(Locale.ROOT))
                        .filter(question::contains).mapToInt(String::length).max().orElse(0)))
                .filter(match -> match.score() > 0)
                .sorted(Comparator.comparingInt(Match::score).reversed().thenComparing(match -> match.clause().id()))
                .limit(3)
                .map(Match::clause)
                .toList();
        return new Result(matches, matches.isEmpty() ? "NO_RELEVANT_CLAUSE" : null,
                model.embeddingsEnabled() ? "KEYWORD_FALLBACK" : "KEYWORD");
    }

    record Clause(String id, String site, String version, LocalDate validFrom, LocalDate validUntil,
                  String source, int page, String text, List<String> keywords) {}
    record Result(List<Clause> evidence, String reason, String mode) {}
    private record Match(Clause clause, int score) {}
}
