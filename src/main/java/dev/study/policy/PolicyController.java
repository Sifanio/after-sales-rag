package dev.study.policy;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class PolicyController {
    private final PolicySearch search;
    private final ModelAnswerer model;
    private final PolicyCatalog catalog;

    PolicyController(PolicySearch search, ModelAnswerer model, PolicyCatalog catalog) {
        this.search = search;
        this.model = model;
        this.catalog = catalog;
    }

    @PostMapping("/api/policies/import")
    Map<String, Integer> importPolicy(@RequestBody PolicyCatalog.ImportDocument document) {
        try {
            return Map.of("imported", catalog.importDocument(document));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "政策写入失败");
        }
    }

    @GetMapping("/api/sites")
    List<String> sites() {
        return search.sites();
    }

    @PostMapping("/api/ask")
    org.springframework.http.ResponseEntity<Answer> ask(@RequestBody Question input) {
        if (input.site() == null || input.orderDate() == null || input.question() == null
                || input.question().isBlank() || input.question().length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要站点、订单日期和 1–500 字的问题");
        }
        if (!search.sites().contains(input.site())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "未知站点");
        }
        PolicySearch.Result result = search.find(input);
        Answer answer;
        if (result.reason() != null) {
            answer = new Answer("REVIEW", "请人工确认", result.reason(), List.of());
        } else {
            answer = model.answer(input, result.evidence())
                    .orElseGet(() -> new Answer("EVIDENCE_ONLY", "找到相关条款，请根据原文核对。",
                            model.enabled() ? "MODEL_FAILED_VALIDATION" : "MODEL_NOT_CONFIGURED", result.evidence()));
        }
        return org.springframework.http.ResponseEntity.ok().header("X-Policy-Retrieval", result.mode()).body(answer);
    }

    record Question(String site, LocalDate orderDate, String question) {}
    record Answer(String status, String answer, String reason, List<PolicySearch.Clause> citations) {}
}
