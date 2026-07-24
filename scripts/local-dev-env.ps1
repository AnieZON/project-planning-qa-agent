Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")

function Add-PathOnce {
    param([Parameter(Mandatory = $true)][string]$PathToAdd)
    if (-not (Test-Path $PathToAdd)) {
        Write-Warning "Path not found: $PathToAdd"
        return
    }
    $parts = $env:Path -split ';' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    if ($parts -notcontains $PathToAdd) {
        $env:Path = "$PathToAdd;$env:Path"
    }
}

function Read-DotEnvValue {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Key
    )
    if (-not (Test-Path $Path)) {
        return $null
    }
    $escaped = [Regex]::Escape($Key)
    $line = Get-Content $Path |
        Where-Object { $_ -match "^\s*$escaped\s*=" } |
        Select-Object -First 1
    if ($null -eq $line) {
        return $null
    }
    return ($line -replace "^\s*$escaped\s*=\s*", "").Trim('"').Trim("'")
}

$Jdk17Home = "C:\Program Files\Java\jdk-17"
$DockerBin = "C:\Program Files\Docker\Docker\resources\bin"

if (Test-Path $Jdk17Home) {
    $env:JAVA_HOME = $Jdk17Home
    Add-PathOnce (Join-Path $Jdk17Home "bin")
} else {
    Write-Warning "JDK 17 was not found at $Jdk17Home. Update this script if your JDK 17 is elsewhere."
}

Add-PathOnce $DockerBin

$env:SPRING_PROFILES_ACTIVE = "dev"
$env:DB_URL = "jdbc:mysql://localhost:3307/knowledgeops_agent?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "root"
$env:OPENAI_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode"
$env:APP_MODEL_ROUTER_MODEL_ECONOMY = "qwen-turbo"
$env:APP_MODEL_ROUTER_MODEL_BALANCED = "qwen-plus"
$env:APP_MODEL_ROUTER_MODEL_QUALITY = "qwen-max"
$env:APP_JWT_SECRET = "dev-jwt-secret-not-for-production-please-change"
$env:APP_CORS_ALLOWED_ORIGINS = "http://localhost:8088,http://localhost:5173"
$env:APP_VECTOR_STORE_BACKEND = "simple"
$env:APP_REQUIRE_PGVECTOR = "false"
$env:APP_INGESTION_QUEUE_BACKEND = "redis_stream"
$env:APP_INGESTION_WORKER_ENABLED = "false"
$env:REDIS_HOST = "localhost"
$env:REDIS_PORT = "6379"
$env:RABBITMQ_HOST = "localhost"
$env:RABBITMQ_PORT = "5672"
$env:RABBITMQ_USERNAME = "knowledgeops"
$env:RABBITMQ_PASSWORD = "knowledgeops-demo-rabbit"
$env:OTEL_SAMPLING_PROBABILITY = "0.0"

$localEnvFile = Join-Path $RepoRoot ".env.local"
$localApiKey = Read-DotEnvValue -Path $localEnvFile -Key "OPENAI_API_KEY"
if (-not [string]::IsNullOrWhiteSpace($localApiKey)) {
    $env:OPENAI_API_KEY = $localApiKey
} elseif ([string]::IsNullOrWhiteSpace($env:OPENAI_API_KEY)) {
    $env:OPENAI_API_KEY = "local_dev_placeholder"
}

$localBaseUrl = Read-DotEnvValue -Path $localEnvFile -Key "OPENAI_BASE_URL"
if (-not [string]::IsNullOrWhiteSpace($localBaseUrl)) {
    $env:OPENAI_BASE_URL = $localBaseUrl
}

$localDbUrl = Read-DotEnvValue -Path $localEnvFile -Key "DB_URL"
if (-not [string]::IsNullOrWhiteSpace($localDbUrl)) {
    $env:DB_URL = $localDbUrl
}

foreach ($key in @(
    "APP_MODEL_ROUTER_MODEL_ECONOMY",
    "APP_MODEL_ROUTER_MODEL_BALANCED",
    "APP_MODEL_ROUTER_MODEL_QUALITY"
)) {
    $value = Read-DotEnvValue -Path $localEnvFile -Key $key
    if (-not [string]::IsNullOrWhiteSpace($value)) {
        Set-Item -Path "Env:$key" -Value $value
    }
}

Set-Location $RepoRoot

Write-Host "Project Planning QA Agent local dev environment loaded for this PowerShell session." -ForegroundColor Green
Write-Host "Repo:        $RepoRoot"
Write-Host "JAVA_HOME:   $env:JAVA_HOME"
Write-Host "Docker bin:  $DockerBin"
Write-Host "Spring:      $env:SPRING_PROFILES_ACTIVE"
Write-Host "DB URL:      $env:DB_URL"
Write-Host ""
Write-Host "Next commands:" -ForegroundColor Cyan
Write-Host "  java -version"
Write-Host "  docker --version"
Write-Host "  mvn spring-boot:run `"-Dspring-boot.run.profiles=dev`""
Write-Host "  cd frontend; npm.cmd install; npm.cmd run dev"
Write-Host ""
Write-Host "Optional secret file, ignored by git: .env.local"
Write-Host "  OPENAI_API_KEY=your_real_key"
