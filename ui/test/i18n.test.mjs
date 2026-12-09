import test from "node:test";
import assert from "node:assert/strict";
import {
  DICTIONARIES,
  SUPPORTED_LANGUAGES,
  normalizeLangCode,
  resolveLanguage,
  getDefaultLocaleForLang,
  createTranslator,
  localizeText,
} from "../js/i18n/index.js";
import { getFormatOptions } from "../js/metrics.js";

test("all supported language dictionaries have 100% key and placeholder parity with English", () => {
  const en = DICTIONARIES.en;
  const enKeys = Object.keys(en).sort();
  assert.ok(enKeys.length >= 60, "Expected full UI translation dictionary");

  const extractPlaceholders = (s) =>
    Array.from(String(s).matchAll(/\{([a-zA-Z0-9_]+)\}/g), (m) => m[1]).sort();

  for (const { code } of SUPPORTED_LANGUAGES) {
    const dict = DICTIONARIES[code];
    assert.ok(dict, `Missing dictionary for ${code}`);
    const keys = Object.keys(dict).sort();
    assert.deepEqual(keys, enKeys, `Key mismatch in language '${code}'`);

    for (const k of enKeys) {
      assert.ok(typeof dict[k] === "string" && dict[k].trim().length > 0, `Empty translation for ${code}.${k}`);
      assert.deepEqual(
        extractPlaceholders(dict[k]),
        extractPlaceholders(en[k]),
        `Placeholder mismatch for ${code}.${k}`
      );
    }
  }
});

test("resolveLanguage follows userOverride > dashboard > engineConfig > en precedence", () => {
  assert.equal(resolveLanguage({}, {}, null), "en");
  assert.equal(resolveLanguage({}, { language: "nl" }, null), "nl");
  assert.equal(resolveLanguage({}, { locale: "nl-NL" }, null), "nl");
  assert.equal(resolveLanguage({ language: "nl" }, { language: "en" }, null), "nl");
  assert.equal(resolveLanguage({ locale: "nl-BE" }, { language: "en" }, null), "nl");
  assert.equal(resolveLanguage({ language: "en" }, { language: "en" }, "nl"), "nl");
  assert.equal(normalizeLangCode("fr-FR"), null);
  assert.equal(resolveLanguage({ language: "fr" }, { language: "nl" }, null), "nl");
});

test("createTranslator interpolates variables and falls back safely", () => {
  const tNl = createTranslator("nl");
  assert.equal(tNl("filters.active"), "Actieve filters:");
  assert.equal(tNl("filters.clearAll"), "Alles wissen");
  assert.equal(tNl("facet.showMore", { n: 12 }), "Toon meer (12 over)");
  assert.equal(tNl("table.pageOf", { page: 2, total: 10 }), "Pagina 2 van 10");
  assert.equal(tNl("unknown.key"), "unknown.key");

  const tEn = createTranslator("unknown_lang");
  assert.equal(tEn("filters.clearAll"), "Clear All");
});

test("Dutch language defaults number/currency locale to nl-NL when locale is omitted", () => {
  assert.equal(getDefaultLocaleForLang("nl"), "nl-NL");
  assert.equal(getDefaultLocaleForLang("en"), "en-US");
  const nlOpts = getFormatOptions({ currency: "EUR" }, {}, "nl");
  assert.equal(nlOpts.locale, "nl-NL");
  assert.equal(nlOpts.currencySymbol, "€");
  // Explicit locale still wins over language default
  const explicit = getFormatOptions({ currency: "EUR", locale: "en-US" }, {}, "nl");
  assert.equal(explicit.locale, "en-US");
});

test("localizeText handles plain strings, language maps, and fallbacks", () => {
  assert.equal(localizeText("Plain label", "nl"), "Plain label");
  assert.equal(localizeText({ en: "Roll up by SKU", nl: "Groeperen op product" }, "nl"), "Groeperen op product");
  assert.equal(localizeText({ en: "Roll up by SKU", nl: "Groeperen op product" }, "en"), "Roll up by SKU");
  assert.equal(localizeText({ en: "English only" }, "nl"), "English only");
  assert.equal(localizeText(null, "nl", "Fallback"), "Fallback");
});
