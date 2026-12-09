import en from "./en.js";
import nl from "./nl.js";

export const DICTIONARIES = { en, nl };

export const SUPPORTED_LANGUAGES = [
  { code: "en", label: "English", short: "EN" },
  { code: "nl", label: "Nederlands", short: "NL" },
];

const DEFAULT_LOCALES = {
  en: "en-US",
  nl: "nl-NL",
};

const STORAGE_KEY = "facetdash.lang";

export function normalizeLangCode(raw) {
  if (!raw || typeof raw !== "string") return null;
  const primary = raw.trim().toLowerCase().split(/[-_]/)[0];
  return DICTIONARIES[primary] ? primary : null;
}

export function readStoredLanguage() {
  try {
    return normalizeLangCode(globalThis.localStorage?.getItem(STORAGE_KEY));
  } catch {
    return null;
  }
}

export function writeStoredLanguage(lang) {
  try {
    if (!lang) {
      globalThis.localStorage?.removeItem(STORAGE_KEY);
    } else {
      const code = normalizeLangCode(lang);
      if (code) globalThis.localStorage?.setItem(STORAGE_KEY, code);
    }
  } catch {
    // Ignore storage errors (private mode / non-browser test environments)
  }
}

export function resolveLanguage(dashboard = null, engineConfig = null, userOverride = null) {
  return (
    normalizeLangCode(userOverride) ||
    normalizeLangCode(dashboard?.language) ||
    normalizeLangCode(dashboard?.lang) ||
    normalizeLangCode(dashboard?.locale) ||
    normalizeLangCode(engineConfig?.language) ||
    normalizeLangCode(engineConfig?.lang) ||
    normalizeLangCode(engineConfig?.locale) ||
    "en"
  );
}

export function getDefaultLocaleForLang(lang) {
  const code = normalizeLangCode(lang) || "en";
  return DEFAULT_LOCALES[code] || "en-US";
}

export function createTranslator(lang = "en") {
  const code = normalizeLangCode(lang) || "en";
  const dict = DICTIONARIES[code] || en;

  return function t(key, vars = null) {
    let str = dict[key] ?? en[key] ?? key;
    if (vars && typeof vars === "object") {
      for (const [k, v] of Object.entries(vars)) {
        str = str.replaceAll(`{${k}}`, String(v ?? ""));
      }
    }
    return str;
  };
}

/**
 * Resolves a YAML text field that may be either a plain string or a per-language map
 * (e.g. { en: "Roll up by SKU", nl: "Groeperen op product" }).
 */
export function localizeText(value, lang = "en", fallback = "") {
  if (value === null || value === undefined) return fallback;
  if (typeof value === "string") return value || fallback;
  if (typeof value === "object" && !Array.isArray(value)) {
    const code = normalizeLangCode(lang) || "en";
    const match = value[code] ?? value.en ?? Object.values(value).find((v) => typeof v === "string" && v.trim());
    return match || fallback;
  }
  return String(value) || fallback;
}
