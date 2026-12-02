-- One set of cells per document, replaced as a whole on each successful extraction and never
-- updated. raw_text is document text: personal data under data-and-privacy.md, never logged.
-- No foreign key to documents.document: modules never reference another module's tables.
create table extract.raw_cell (
  id uuid primary key,
  document_id uuid not null,
  -- 50 is the upload page limit (cairn.documents.max-pages).
  page int not null check (page between 1 and 50),
  section text not null check (section in (
    'header', 'important_questions', 'services', 'excluded_services', 'coverage_examples',
    'other')),
  row_idx int not null check (row_idx between 0 and 9999),
  col_idx int not null check (col_idx between 0 and 99),
  raw_text text not null,
  -- [x0, y0, x1, y1] in PDF points, or null when the extractor does not know.
  bbox jsonb null,
  constraint raw_cell_position_key unique (document_id, page, section, row_idx, col_idx)
);

create index raw_cell_document_id_idx on extract.raw_cell (document_id);
