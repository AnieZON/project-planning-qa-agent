package com.enterprise.iqk.job.agent.steps;

import com.enterprise.iqk.domain.vo.JobPlanRequestVO;
import com.enterprise.iqk.job.JobProjectDocumentIngestionService;
import com.enterprise.iqk.job.JobProjectHotCacheService;
import com.enterprise.iqk.job.JobProjectHybridRetrievalService;
import com.enterprise.iqk.job.JobProjectRepository;
import com.enterprise.iqk.job.agent.JobAgentContext;
import com.enterprise.iqk.job.agent.JobAgentLlmJsonService;
import com.enterprise.iqk.job.agent.JobAgentStepResult;
import com.enterprise.iqk.job.github.GitHubProjectAnalyzer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProjectSearchReaderReactTraceTest {

    @Test
    void projectSearchShouldExposeReactTrace() {
        JobProjectRepository repository = mock(JobProjectRepository.class);
        JobProjectHotCacheService hotCacheService = mock(JobProjectHotCacheService.class);
        GitHubProjectAnalyzer analyzer = mock(GitHubProjectAnalyzer.class);
        JobProjectHybridRetrievalService hybrid = mock(JobProjectHybridRetrievalService.class);
        when(hotCacheService.hotUrls(anyString(), anyInt())).thenReturn(List.of());
        when(repository.latest(anyString(), anyInt())).thenReturn(List.of());
        when(analyzer.searchProjectUrls(anyString(), anyInt())).thenReturn(List.of("https://github.com/acme/demo"));
        when(hybrid.retrieve(anyString(), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new JobProjectHybridRetrievalService.ProjectHybridRetrievalResult(
                        "spring ai rag",
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of("https://github.com/acme/demo")
                ));
        ProjectSearchAgent agent = new ProjectSearchAgent(repository, hotCacheService, analyzer,
                new JobAgentLlmJsonService(null, null, null, new ObjectMapper()), hybrid);

        JobAgentStepResult result = agent.execute(new JobAgentContext("task-1", "public", new JobPlanRequestVO()));

        assertTrue(result.getOutput().containsKey("reactTrace"));
    }

    @Test
    void projectReaderShouldExposeReactTrace() {
        GitHubProjectAnalyzer analyzer = mock(GitHubProjectAnalyzer.class);
        JobProjectRepository repository = mock(JobProjectRepository.class);
        JobProjectHotCacheService hotCacheService = mock(JobProjectHotCacheService.class);
        JobProjectDocumentIngestionService ingestionService = mock(JobProjectDocumentIngestionService.class);
        when(analyzer.analyzeUrls(any())).thenReturn(List.of());
        ProjectReaderAgent agent = new ProjectReaderAgent(analyzer, repository, hotCacheService,
                ingestionService, new JobAgentLlmJsonService(null, null, null, new ObjectMapper()));
        JobAgentContext context = new JobAgentContext("task-1", "public", new JobPlanRequestVO());
        context.putOutput("ProjectSearchAgent", Map.of(
                "candidateProjectUrls", List.of("https://github.com/acme/demo"),
                "candidateProjects", List.of()
        ));

        JobAgentStepResult result = agent.execute(context);

        assertTrue(result.getOutput().containsKey("reactTrace"));
    }
}
