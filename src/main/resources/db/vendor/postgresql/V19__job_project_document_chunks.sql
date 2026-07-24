CREATE TABLE IF NOT EXISTS job_project_document_chunks (
  chunk_id VARCHAR(128) PRIMARY KEY,
  tenant_id VARCHAR(128) NOT NULL,
  project_url TEXT NOT NULL,
  project_name TEXT,
  github_owner TEXT,
  github_repo TEXT,
  file_name TEXT,
  chunk_index INTEGER NOT NULL DEFAULT 0,
  content TEXT NOT NULL,
  metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
  search_vector tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('simple', coalesce(project_name, '')), 'A') ||
    setweight(to_tsvector('simple', coalesce(file_name, '')), 'A') ||
    setweight(to_tsvector('simple', coalesce(content, '')), 'B')
  ) STORED,
  updated_at TIMESTAMP NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_job_project_document_chunks_tenant_project
  ON job_project_document_chunks (tenant_id, project_url);

CREATE INDEX IF NOT EXISTS idx_job_project_document_chunks_search_vector
  ON job_project_document_chunks USING GIN (search_vector);

CREATE INDEX IF NOT EXISTS idx_job_project_document_chunks_github_repo
  ON job_project_document_chunks (tenant_id, github_owner, github_repo);
