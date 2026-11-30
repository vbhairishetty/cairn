-- No foreign key to documents.document: modules never reference another module's tables.
create table jobs.job (
  id uuid primary key,
  type text not null check (type in ('extract')),
  document_id uuid not null,
  status text not null check (status in ('queued', 'running', 'done', 'failed')),
  attempts int not null check (attempts >= 0),
  next_run_at timestamptz not null,
  locked_at timestamptz,
  locked_by text,
  -- Codes only, never document text or exception messages (TM-08).
  last_error_code text check (last_error_code in (
    'needs_ocr', 'not_an_sbc', 'too_many_pages', 'encrypted_pdf', 'parse_timeout',
    'internal_error')),
  created_at timestamptz not null,
  updated_at timestamptz not null,
  constraint job_type_document_id_key unique (type, document_id),
  constraint job_lease_matches_status check (
    (status = 'running') = (locked_at is not null and locked_by is not null)
    and (locked_at is null) = (locked_by is null))
);

create index job_status_next_run_at_idx on jobs.job (status, next_run_at);
