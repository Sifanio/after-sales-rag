package dev.study.policy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"policy.model.base-url=", "policy.model.name="})
@AutoConfigureMockMvc
class PolicyApiTest {
    @Autowired
    MockMvc mvc;

    @Test
    void selectsNewVersionOnEffectiveDate() throws Exception {
        ask("UK", "2026-07-01", "可以在多少天内退货？").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EVIDENCE_ONLY"))
                .andExpect(jsonPath("$.citations[0].id").value("uk-v2-return"));
    }

    @Test
    void selectsPreviousVersionBeforeEffectiveDate() throws Exception {
        ask("UK", "2026-06-30", "可以在多少天内退货？").andExpect(status().isOk())
                .andExpect(jsonPath("$.citations[0].id").value("uk-v1-return"));
    }

    @Test
    void restrictsResultsToRequestedSite() throws Exception {
        ask("DE", "2026-07-01", "可以在多少天内退货？").andExpect(status().isOk())
                .andExpect(jsonPath("$.citations.length()").value(1))
                .andExpect(jsonPath("$.citations[0].id").value("de-v2-return"));
    }

    @Test
    void sendsUnknownQuestionToReview() throws Exception {
        ask("UK", "2026-07-01", "保价差价怎么计算？").andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("NO_RELEVANT_CLAUSE"))
                .andExpect(jsonPath("$.citations.length()").value(0));
    }

    @Test
    void sendsExpiredPolicyToReview() throws Exception {
        ask("UK", "2027-01-01", "退货期限？").andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("NO_APPLICABLE_POLICY"));
    }

    @Test
    void rejectsUnknownSite() throws Exception {
        ask("FR", "2026-07-01", "可以退货吗？").andExpect(status().isBadRequest());
    }

    private ResultActions ask(String site, String date, String question) throws Exception {
        return mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("""
                {"site":"%s","orderDate":"%s","question":"%s"}
                """.formatted(site, date, question)));
    }
}
