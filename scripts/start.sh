#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

echo "[project-planning-qa-agent] building..."
mvn -B -ntp -DskipTests clean package

echo "[project-planning-qa-agent] starting..."
java -jar target/project-planning-qa-agent-1.0-SNAPSHOT.jar
