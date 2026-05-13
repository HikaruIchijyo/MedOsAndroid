import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const defaultRealm = path.join(repoRoot, "data", "WSA", "mdcalc-live", "apk-extracted", "assets", "bundle.realm");
const defaultOut = path.join(repoRoot, "data", "WSA", "mdcalc-live", "catalog", "mdcalc-live-catalog.compact.json");
const realmPath = path.resolve(process.argv[2] || defaultRealm);
const outPath = path.resolve(process.argv[3] || defaultOut);
const version = process.env.MDCALC_APP_VERSION || "5.4.7";
const key = createHash("sha512").update(version).digest();
const tmpDir = path.join(repoRoot, ".tmp", "mdcalc-realm-reader");

function ensureRealmPackage() {
  const pkg = path.join(tmpDir, "node_modules", "realm", "package.json");
  if (existsSync(pkg)) return;
  mkdirSync(tmpDir, { recursive: true });
  if (!existsSync(path.join(tmpDir, "package.json"))) {
    execFileSync("npm", ["init", "-y"], { cwd: tmpDir, stdio: "ignore", shell: process.platform === "win32" });
  }
  execFileSync("npm", ["install", "realm@20.2.0", "--no-audit", "--no-fund"], {
    cwd: tmpDir,
    stdio: "inherit",
    shell: process.platform === "win32",
  });
}

function loadRealm() {
  ensureRealmPackage();
  const require = createRequire(path.join(tmpDir, "reader.cjs"));
  return require("realm");
}

function text(value) {
  return String(value || "").trim();
}

function list(value) {
  if (!value) return [];
  return Array.from(value).map(item => String(item || "").trim()).filter(Boolean);
}

function refList(refs) {
  if (!refs) return {};
  const out = {};
  for (const key of [
    "primary_references",
    "validation",
    "validations",
    "outcomes",
    "other_references",
    "clinical_practice_guidelines",
    "manufacturer_website",
  ]) {
    out[key] = Array.from(refs[key] || []).map(ref => ({
      text: text(ref.text),
      href: text(ref.href),
    })).filter(ref => ref.text || ref.href);
  }
  return out;
}

function inputPlain(input) {
  const measurement = input.measurement;
  return {
    name: text(input.name),
    type: text(input.type),
    dataType: text(input.data_type),
    label: text(input.label_en),
    unit: text(input.unit || measurement?.unit),
    unitSi: text(measurement?.units_si),
    unitUs: text(measurement?.units_us),
    conversion: text(measurement?.conversion),
    normalMin: measurement?.normal_min_us ?? measurement?.normal_min_si ?? undefined,
    normalMax: measurement?.normal_max_us ?? measurement?.normal_max_si ?? undefined,
    warnMin: measurement?.warn_min ?? undefined,
    warnMax: measurement?.warn_max ?? undefined,
    errorMin: measurement?.error_min ?? undefined,
    errorMax: measurement?.error_max ?? undefined,
    hint: text(input.tips_en),
    optional: !!input.optional,
    showPoints: !!input.show_points,
    conditionality: text(input.conditionality),
    default: input.default ?? undefined,
    options: Array.from(input.options || []).map(option => ({
      label: text(option.label),
      value: Number(option.value),
    })),
  };
}

function calculatorPlain(calc) {
  const systems = list(calc.system_en);
  return {
    id: calc.id,
    hash: text(calc.hash),
    title: text(calc.full_title_en || calc.short_title_en),
    shortTitle: text(calc.short_title_en),
    slug: text(calc.slug),
    system: systems.join(","),
    systems,
    disease: list(calc.disease_en).join(","),
    diseases: list(calc.disease_en),
    chiefComplaints: list(calc.chief_complaint_en),
    specialties: list(calc.specialty_en),
    type: text(calc.calc_type || "calculator"),
    cmeStatus: text(calc.cme_status),
    cmeVersion: text(calc.cmeVersion),
    searchAbbreviations: list(calc.search_abbreviation_en),
    shortDescription: text(calc.short_description_en),
    mediumDescription: text(calc.medium_description_en),
    description: text(calc.medium_description_en || calc.short_description_en || calc.purpose_en?.[0]),
    purpose: list(calc.purpose_en),
    useCase: text(calc.use_case_en),
    inputs: Array.from(calc.input_schema || []).map(inputPlain),
    formula: text(calc.formula_en),
    equationLogicText: text(calc.equation_logic_text),
    details: {
      beforeUse: text(calc.before_use),
      instructions: text(calc.instructions_en),
      whenToUse: text(calc.why_use_en),
      pearlsPitfalls: text(calc.pearls_pitfalls_en),
      advice: text(calc.advice_en),
      management: text(calc.management_en),
      criticalActions: text(calc.critical_actions_en),
      moreInfo: text(calc.more_info_en),
      evidence: text(calc.evidence_based_medicine_en),
      creators: Array.from(calc.creator || []).map(creator => ({
        name: text(creator.name),
        qa: text(creator.qa_en),
      })).filter(creator => creator.name || creator.qa),
      contributors: list(calc.contributor),
    },
    references: refList(calc.references_list),
  };
}

if (!existsSync(realmPath)) {
  throw new Error(`Realm file not found: ${realmPath}`);
}

const Realm = loadRealm();
const realm = new Realm({ path: realmPath, encryptionKey: key, readOnly: true });
const calculators = Array.from(realm.objects("Calculator")).map(calculatorPlain);
realm.close();

calculators.sort((a, b) => String(a.title).localeCompare(String(b.title)));
mkdirSync(path.dirname(outPath), { recursive: true });
writeFileSync(outPath, JSON.stringify({
  source: "mdcalc-live-realm",
  appVersion: version,
  exportedAt: new Date().toISOString(),
  count: calculators.length,
  calculators,
}, null, 2));

if (process.env.MDCALC_EXPORT_CLEAN_TMP === "1") {
  try {
    rmSync(tmpDir, { recursive: true, force: true });
  } catch {}
}

console.log(`Exported ${calculators.length} calculators to ${outPath}`);
process.exit(0);
