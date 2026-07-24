CREATE TABLE IF NOT EXISTS knowledge_document_chunks (
  chunk_id VARCHAR(128) PRIMARY KEY,
  tenant_id VARCHAR(128) NOT NULL,
  chat_id VARCHAR(128) NOT NULL,
  source_id VARCHAR(128) NOT NULL,
  source_type VARCHAR(64) NOT NULL DEFAULT 'PDF',
  file_name TEXT,
  chunk_index INTEGER NOT NULL DEFAULT 0,
  content TEXT NOT NULL,
  metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
  search_vector tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('simple', coalesce(file_name, '')), 'A') ||
    setweight(to_tsvector('simple', coalesce(content, '')), 'B')
  ) STORED,
  updated_at TIMESTAMP NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_knowledge_document_chunks_tenant_chat
  ON knowledge_document_chunks (tenant_id, chat_id);

CREATE INDEX IF NOT EXISTS idx_knowledge_document_chunks_source
  ON knowledge_document_chunks (tenant_id, source_id);

CREATE INDEX IF NOT EXISTS idx_knowledge_document_chunks_search_vector
  ON knowledge_document_chunks USING GIN (search_vector);
