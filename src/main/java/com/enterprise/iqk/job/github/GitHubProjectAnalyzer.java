package com.enterprise.iqk.job.github;

import lombok.Builder;
import lombok.Data;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class GitHubProjectAnalyzer {
    private static final List<String> CANDIDATE_FILES = List.of(
            "README.md",
            "pom.xml",
            "build.gradle",
            "requirements.txt",
            "pyproject.toml",
            "package.json",
            "docker-compose.yml",
            "Dockerfile"
    );

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public List<String> searchProjectUrls(String query, int limit) {
        if (!StringUtils.hasText(query)) {
            return List.of();
        }
        String encoded = URLEncoder.encode(query + " in:name,description,readme", StandardCharsets.UTF_8);
        String url = "https://api.github.com/search/repositories?q=" + encoded
                + "&sort=stars&order=desc&per_page=" + Math.max(1, Math.min(limit, 10));
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "project-planning-qa-agent-job-planner")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return List.of();
            }
            JsonNode items = objectMapper.readTree(response.body()).path("items");
            if (!items.isArray()) {
                return List.of();
            }
            List<String> urls = new ArrayList<>();
            for (JsonNode item : items) {
                String htmlUrl = item.path("html_url").asText("");
                if (StringUtils.hasText(htmlUrl)) {
                    urls.add(htmlUrl);
                }
            }
            return urls.stream().distinct().limit(Math.max(1, limit)).toList();
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        }
    }

    public List<ProjectAnalysis> analyzeUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return List.of();
        }
        List<ProjectAnalysis> results = new ArrayList<>();
        for (String url : urls.stream().filter(StringUtils::hasText).limit(10).toList()) {
            results.add(analyzeUrl(url.trim()));
        }
        return results;
    }

    public ProjectAnalysis analyzeUrl(String rawUrl) {
        GitHubRepo repo = parseRepo(rawUrl);
        if (repo == null) {
            return ProjectAnalysis.builder()
                    .projectUrl(rawUrl)
                    .status("INVALID_URL")
                    .errorMessage("Only github.com/{owner}/{repo} URLs are supported.")
                    .techStack(List.of())
                    .availableFiles(List.of())
                    .build();
        }

        Map<String, String> files = new LinkedHashMap<>();
        for (String file : CANDIDATE_FILES) {
            String content = fetchRaw(repo, file);
            if (StringUtils.hasText(content)) {
                files.put(file, content);
            }
        }

        String readme = files.getOrDefault("README.md", "");
        return ProjectAnalysis.builder()
                .projectName(repo.repo())
                .projectUrl("https://github.com/" + repo.owner() + "/" + repo.repo())
                .owner(repo.owner())
                .repo(repo.repo())
                .status(files.isEmpty() ? "NO_FILES_READ" : "ANALYZED")
                .summary(buildSummary(readme, repo.repo()))
                .techStack(detectTechStack(files))
                .availableFiles(new ArrayList<>(files.keySet()))
                .fileSignals(buildFileSignals(files))
                .files(files)
                .errorMessage(files.isEmpty() ? "README and common config files were not found or not readable." : "")
                .build();
    }

    private GitHubRepo parseRepo(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl.trim());
            String host = uri.getHost();
            if (host == null || !host.toLowerCase(Locale.ROOT).endsWith("github.com")) {
                return null;
            }
            String[] parts = uri.getPath().replaceFirst("^/", "").split("/");
            if (parts.length < 2 || !StringUtils.hasText(parts[0]) || !StringUtils.hasText(parts[1])) {
                return null;
            }
            return new GitHubRepo(parts[0], parts[1].replace(".git", ""));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private String fetchRaw(GitHubRepo repo, String path) {
        for (String branch : List.of("main", "master")) {
            String rawUrl = "https://raw.githubusercontent.com/"
                    + repo.owner() + "/" + repo.repo() + "/" + branch + "/" + path;
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(rawUrl))
                        .timeout(Duration.ofSeconds(2))
                        .header("User-Agent", "project-planning-qa-agent-job-planner")
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300
                        && StringUtils.hasText(response.body())) {
                    return response.body();
                }
            } catch (IOException | InterruptedException ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                return "";
            }
        }
        return "";
    }

    private List<String> detectTechStack(Map<String, String> files) {
        String joined = String.join("\n", files.values()).toLowerCase(Locale.ROOT);
        Set<String> tech = new LinkedHashSet<>();
        detect(joined, tech, "spring-ai", "Spring AI");
        detect(joined, tech, "spring boot", "Spring Boot");
        detect(joined, tech, "spring-cloud", "Spring Cloud");
        detect(joined, tech, "mybatis", "MyBatis");
        detect(joined, tech, "mysql", "MySQL");
        detect(joined, tech, "postgres", "PostgreSQL");
        detect(joined, tech, "redis", "Redis");
        detect(joined, tech, "mongodb", "MongoDB");
        detect(joined, tech, "kafka", "Kafka");
        detect(joined, tech, "rabbitmq", "RabbitMQ");
        detect(joined, tech, "rocketmq", "RocketMQ");
        detect(joined, tech, "elasticsearch", "Elasticsearch");
        detect(joined, tech, "docker", "Docker");
        detect(joined, tech, "kubernetes", "Kubernetes");
        detect(joined, tech, "langchain", "LangChain");
        detect(joined, tech, "langgraph", "LangGraph");
        detect(joined, tech, "rag", "RAG");
        detect(joined, tech, "agent", "Agent");
        detect(joined, tech, "mcp", "MCP");
        detect(joined, tech, "fastapi", "FastAPI");
        detect(joined, tech, "vue", "Vue");
        detect(joined, tech, "react", "React");
        detect(joined, tech, "cuda", "CUDA");
        detect(joined, tech, "gpu", "GPU");
        detect(joined, tech, "nccl", "NCCL");
        detect(joined, tech, "deepspeed", "DeepSpeed");
        detect(joined, tech, "megatron", "Megatron-LM");
        detect(joined, tech, "vllm", "vLLM");
        detect(joined, tech, "tensorrt", "TensorRT");
        detect(joined, tech, "triton inference", "Triton Inference Server");
        detect(joined, tech, "ray", "Ray");
        detect(joined, tech, "slurm", "Slurm");
        detect(joined, tech, "kserve", "KServe");
        detect(joined, tech, "kubeflow", "Kubeflow");
        detect(joined, tech, "distributed training", "Distributed Training");
        detect(joined, tech, "inference serving", "Inference Serving");
        detect(joined, tech, "quantization", "Quantization");
        detect(joined, tech, "moe", "MoE");
        detect(joined, tech, "rlhf", "RLHF");
        detect(joined, tech, "sft", "SFT");
        detect(joined, tech, "pretrain", "Pretrain");
        if (files.containsKey("pom.xml") || files.containsKey("build.gradle")) {
            tech.add("Java");
        }
        if (files.containsKey("requirements.txt") || files.containsKey("pyproject.toml")) {
            tech.add("Python");
        }
        if (files.containsKey("package.json")) {
            tech.add("Node.js");
        }
        return List.copyOf(tech);
    }

    private void detect(String corpus, Set<String> tech, String needle, String label) {
        if (corpus.contains(needle)) {
            tech.add(label);
        }
    }

    private String buildSummary(String readme, String fallbackName) {
        if (!StringUtils.hasText(readme)) {
            return fallbackName + " 项目。README 暂不可用，无法生成更完整的项目摘要。";
        }
        return readme.lines()
                .map(String::trim)
                .filter(line -> StringUtils.hasText(line) && !line.startsWith("!")
                        && !line.startsWith("[!") && !line.startsWith("<"))
                .limit(5)
                .reduce((a, b) -> a + " " + b)
                .map(summary -> summary.length() > 500 ? summary.substring(0, 500) + "..." : summary)
                .orElse(fallbackName + " project.");
    }

    private Map<String, Object> buildFileSignals(Map<String, String> files) {
        Map<String, Object> signals = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            signals.put(entry.getKey(), Map.of(
                    "chars", entry.getValue().length(),
                    "lines", entry.getValue().lines().count()
            ));
        }
        return signals;
    }

    private record GitHubRepo(String owner, String repo) {
    }

    @Data
    @Builder
    public static class ProjectAnalysis {
        private String projectName;
        private String projectUrl;
        private String owner;
        private String repo;
        private String status;
        private String summary;
        private List<String> techStack;
        private List<String> availableFiles;
        private Map<String, Object> fileSignals;
        private Map<String, String> files;
        private String errorMessage;
    }
}
