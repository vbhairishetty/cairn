-- Typed plan data built from extract.raw_cell. Foreign keys stay inside this schema; every
-- *_cell_id column is a plain id into extract.raw_cell, resolved through the extract API.
-- Money is numeric(12,2), rates numeric(5,4), confidence numeric(3,2).
create table normalize.plan (
  id uuid primary key,
  -- Null for a plan entered by hand.
  document_id uuid null,
  kind text not null check (kind in ('medical', 'dental', 'vision')),
  insurer text null,
  name text null,
  plan_type text null check (plan_type in ('HMO', 'PPO', 'EPO', 'POS', 'HDHP')),
  plan_year int null,
  coverage_start date null,
  coverage_end date null,
  premium_per_paycheck numeric(12,2) null,
  paychecks_per_year smallint null check (paychecks_per_year in (12, 24, 26, 52)),
  employer_hsa_contribution numeric(12,2) not null default 0,
  copays_exempt_from_deductible boolean not null default false,
  copay_exemption_cell_id uuid null,
  constraint plan_document_id_key unique (document_id),
  constraint plan_copay_exemption_cell_check
    check (copay_exemption_cell_id is null or copays_exempt_from_deductible)
);

create table normalize.cost_rule (
  id uuid primary key,
  plan_id uuid not null references normalize.plan (id) on delete cascade,
  service text not null check (service in (
    'primary_care', 'specialist', 'preventive', 'diagnostic_test', 'imaging', 'generic_rx',
    'preferred_brand_rx', 'non_preferred_brand_rx', 'specialty_rx', 'outpatient_facility',
    'outpatient_physician', 'er_facility', 'er_physician', 'emergency_transport', 'urgent_care',
    'hospital_facility', 'hospital_physician', 'mental_health_outpatient',
    'mental_health_inpatient', 'prenatal_postnatal_office', 'childbirth_professional',
    'childbirth_facility', 'home_health', 'rehabilitation', 'habilitation', 'skilled_nursing',
    'durable_medical_equipment', 'hospice', 'child_eye_exam', 'child_glasses',
    'child_dental_checkup', 'dental_preventive', 'dental_basic', 'dental_major', 'vision_exam',
    'vision_lenses')),
  network text not null check (network in ('in_network', 'preferred', 'out_of_network')),
  type text not null check (type in (
    'copay', 'coinsurance', 'copay_plus_coinsurance', 'free', 'not_covered', 'unparsed')),
  copay numeric(12,2) null,
  coinsurance_rate numeric(5,4) null,
  deductible_applies boolean null,
  limits_note text null,
  limits_note_cell_id uuid null,
  unparsed_reason text null check (unparsed_reason in (
    'minimum_maximum', 'extra_condition', 'setting_split', 'unknown_phrase')),
  -- Null only for a value entered by hand.
  source_cell_id uuid null,
  confidence numeric(3,2) not null check (confidence between 0 and 1),
  status text not null default 'extracted'
    check (status in ('extracted', 'user_confirmed', 'user_corrected', 'user_entered')),
  constraint cost_rule_plan_service_network_key unique (plan_id, service, network)
);

-- Services the SBC says it does not print, such as the physician row when one emergency row
-- is printed.
create table normalize.plan_not_printed (
  plan_id uuid references normalize.plan (id) on delete cascade,
  service text check (service in (
    'primary_care', 'specialist', 'preventive', 'diagnostic_test', 'imaging', 'generic_rx',
    'preferred_brand_rx', 'non_preferred_brand_rx', 'specialty_rx', 'outpatient_facility',
    'outpatient_physician', 'er_facility', 'er_physician', 'emergency_transport', 'urgent_care',
    'hospital_facility', 'hospital_physician', 'mental_health_outpatient',
    'mental_health_inpatient', 'prenatal_postnatal_office', 'childbirth_professional',
    'childbirth_facility', 'home_health', 'rehabilitation', 'habilitation', 'skilled_nursing',
    'durable_medical_equipment', 'hospice', 'child_eye_exam', 'child_glasses',
    'child_dental_checkup', 'dental_preventive', 'dental_basic', 'dental_major', 'vision_exam',
    'vision_lenses')),
  source_cell_id uuid not null,
  primary key (plan_id, service)
);

-- Problems with a plan as a whole; validate turns each into a review item.
create table normalize.plan_issue (
  id uuid primary key,
  plan_id uuid not null references normalize.plan (id) on delete cascade,
  reason_code text not null check (reason_code in (
    'ambiguous_network_columns', 'duplicate_service_row', 'unmapped_service_row',
    'services_page_not_read')),
  page int not null,
  constraint plan_issue_plan_reason_page_key unique (plan_id, reason_code, page)
);
