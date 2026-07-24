package com.enterprise.iqk.retrieval;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QueryRewriteServiceTest {

    @Test
    void shouldFallbackToOriginalQueryWhenModelUnavailable() {
        QueryRewriteService service = new QueryRewriteService(null, null, null);

        String rewritten = service.rewrite("  它的缓存在哪里用的？  ", "tenant", "chat", null);

        assertThat(rewritten).isEqualTo("它的缓存在哪里用的？");
    }
}
