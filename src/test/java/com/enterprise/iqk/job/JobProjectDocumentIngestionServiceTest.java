package com.enterprise.iqk.job;

import com.enterprise.iqk.config.properties.RagProperties;
import com.enterprise.iqk.config.properties.VectorStoreProperties;
import com.enterprise.iqk.job.github.GitHubProjectAnalyzer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobProjectDocumentIngestionServiceTest {

    @Test
    void shouldSplitAndAddProjectDocumentsToSharedVectorStore() {
        VectorStore vectorStore = mock(VectorStore.class);
        RagProperties ragProperties = new RagProperties();
        ragProperties.getSplit().setChunkSize(120);
        ragProperties.getSplit().setMinChunkSize(20);
        ragProperties.getSplit().setMaxNumChunks(20);
        VectorStoreProperties vectorStoreProperties = new VectorStoreProperties();
        vectorStoreProperties.setBackend("pgvector");
        JobProjectChunkStore chunkStore = mock(JobProjectChunkStore.class);
        when(chunkStore.chunkId(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("chunk-1");
        JobProjectDocumentIngestionService service =
                new JobProjectDocumentIngestionService(vectorStore, ragProperties, vectorStoreProperties,
                        chunkStore, new ObjectMapper());
        GitHubProjectAnalyzer.ProjectAnalysis analysis = GitHubProjectAnalyzer.ProjectAnalysis.builder()
                .projectName("demo")
                .projectUrl("https://github.com/acme/demo")
                .owner("acme")
                .repo("demo")
                .files(Map.of(
                        "README.md", "This project uses Spring AI, Redis, MySQL and RAG for job planning.",
                        "Dockerfile", "FROM eclipse-temurin:17"
                ))
                .build();

        int count = service.ingestAnalysis("tenant-a", analysis);

        assertThat(count).isGreaterThan(0);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Document>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(vectorStore).add(captor.capture());
        Document first = captor.getValue().get(0);
        assertThat(first.getMetadata())
                .containsEntry("tenant_id", "tenant-a")
                .containsEntry("project_url", "https://github.com/acme/demo")
                .containsEntry("source_type", "GITHUB_PROJECT")
                .containsEntry("embedding_scope", "job_project_document");
        assertThat(first.getMetadata()).containsKey("chunk_index");
        assertThat(first.getMetadata()).containsKey("project_chunk_id");
        verify(chunkStore).replaceProjectChunks(org.mockito.ArgumentMatchers.eq("tenant-a"),
                org.mockito.ArgumentMatchers.eq("https://github.com/acme/demo"),
                org.mockito.ArgumentMatchers.anyList());
    }
}
