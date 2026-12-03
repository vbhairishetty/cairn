-- An extraction child that runs out of memory fails the job with decompression_limit, the
-- upload's name for the same cause (director, 2026-12-02). Not retried.
alter table jobs.job drop constraint job_last_error_code_check;

alter table jobs.job add constraint job_last_error_code_check check (last_error_code in (
  'needs_ocr', 'not_an_sbc', 'too_many_pages', 'encrypted_pdf', 'parse_timeout',
  'decompression_limit', 'internal_error'));
