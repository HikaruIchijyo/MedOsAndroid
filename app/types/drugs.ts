export interface DrugQuickInfo {
  drug_id: number;
  generic_name: string;
  brand_names: string;
  drug_class: string;
  dose_snippet: string;
  bbw_snippet: string | null;
  regulatory_status: string;
  has_black_box: boolean;
  href: string;
}

export interface DrugClassSummary {
  class_name: string;
  count: number;
}

export interface DrugSection {
  html: string;
  text: string;
  source: "mm" | "utd";
}

export interface DrugProfile {
  drug_id: number;
  generic_name: string;
  brand_names: string[];
  drug_class: string[];
  has_black_box: boolean;
  regulatory_status: string;
  is_generic_available: boolean;
  utd_topic_id: number | null;
  quick_info: { dose_snippet: string; bbw_snippet: string | null };
  sections: {
    adult_dosing?: DrugSection;
    adult_dosing_elderly?: DrugSection;
    pediatric_dosing?: DrugSection;
    renal_dosing?: DrugSection;
    hepatic_dosing?: DrugSection;
    renal_dosing_pediatric?: DrugSection;
    black_box_warning?: DrugSection;
    adverse_effects?: DrugSection;
    adverse_effects_significant?: DrugSection;
    interactions_contraindicated?: DrugSection;
    interactions_major?: DrugSection;
    interactions_moderate?: DrugSection;
    contraindications?: DrugSection;
    precautions?: DrugSection;
    mechanism?: DrugSection;
    pharmacokinetics?: DrugSection;
    absorption?: DrugSection;
    distribution?: DrugSection;
    metabolism?: DrugSection;
    excretion?: DrugSection;
    half_life?: DrugSection;
    administration?: DrugSection;
    monitoring?: DrugSection;
    how_supplied?: DrugSection;
    indications?: DrugSection;
    pregnancy?: DrugSection;
    breast_feeding?: DrugSection;
    toxicology_effects?: DrugSection;
    toxicology_treatment?: DrugSection;
  };
  icd_codes: Array<{ icd9: string; icd10: string; description: string }>;
  related_links: Array<{ source: string; href: string; title: string }>;
}

export interface DoseCalculation {
  drug_id: number;
  generic_name: string;
  weight_kg: number;
  crcl: number | null;
  indication: string | null;
  source_section: string;
  source: string;
  calculated: {
    base_dose_text: string;
    weight_adjusted: string | null;
    renal_note: string | null;
    frequency: string | null;
    route: string | null;
    confidence: "high" | "medium" | "low";
  };
  disclaimer: string;
}

export interface DrugHealth {
  configured: boolean;
  exists: boolean;
  drug_count?: number;
  built_at?: string;
  mm_version?: string;
  section_count?: string;
  utd_used?: string;
}
