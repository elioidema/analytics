package com.facetdash.flow.demo

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.Locale
import java.util.SplittableRandom

internal object WebsiteGenerator {

    private data class TrafficSourceSpec(
        val group: String,
        val source: String,
        val medium: String,
        val campaign: String,
        val weight: Int,
        val convBias: Double
    )

    private val sourcesEn = arrayOf(
        TrafficSourceSpec("Organic Search", "Google", "organic", "(none)", 34, 0.045),
        TrafficSourceSpec("Organic Search", "Bing", "organic", "(none)", 6, 0.035),
        TrafficSourceSpec("Organic Search", "DuckDuckGo", "organic", "(none)", 3, 0.040),
        TrafficSourceSpec("Direct", "(direct)", "none", "(none)", 18, 0.055),
        TrafficSourceSpec("Paid Search", "Google Ads", "cpc", "brand_exact", 9, 0.075),
        TrafficSourceSpec("Paid Search", "Google Ads", "cpc", "analytics_nonbrand", 7, 0.040),
        TrafficSourceSpec("Social", "LinkedIn", "social", "b2b_webinar", 6, 0.030),
        TrafficSourceSpec("Social", "YouTube", "social", "product_demo", 5, 0.025),
        TrafficSourceSpec("Social", "X / Twitter", "social", "release_thread", 3, 0.020),
        TrafficSourceSpec("Referral", "GitHub", "referral", "readme_link", 4, 0.065),
        TrafficSourceSpec("Referral", "Hacker News", "referral", "show_hn", 2, 0.030),
        TrafficSourceSpec("Email", "Newsletter", "email", "monthly_digest", 3, 0.080)
    )

    private val sourcesNl = arrayOf(
        TrafficSourceSpec("Organisch zoeken", "Google", "organic", "(geen)", 34, 0.045),
        TrafficSourceSpec("Organisch zoeken", "Bing", "organic", "(geen)", 6, 0.035),
        TrafficSourceSpec("Organisch zoeken", "DuckDuckGo", "organic", "(geen)", 3, 0.040),
        TrafficSourceSpec("Direct verkeer", "(direct)", "none", "(geen)", 18, 0.055),
        TrafficSourceSpec("Betaald zoeken", "Google Ads", "cpc", "merknaam_exact", 9, 0.075),
        TrafficSourceSpec("Betaald zoeken", "Google Ads", "cpc", "analytics_campagne", 7, 0.040),
        TrafficSourceSpec("Social media", "LinkedIn", "social", "b2b_webinar", 6, 0.030),
        TrafficSourceSpec("Social media", "YouTube", "social", "productdemo", 5, 0.025),
        TrafficSourceSpec("Social media", "Instagram", "social", "voorjaar_actie", 3, 0.022),
        TrafficSourceSpec("Verwijzingen", "GitHub", "referral", "readme_link", 4, 0.065),
        TrafficSourceSpec("Verwijzingen", "Tweakers", "referral", "community_post", 2, 0.040),
        TrafficSourceSpec("E-mail", "Nieuwsbrief", "email", "maandoverzicht", 3, 0.080)
    )

    private val pagesEn = arrayOf(
        Pair("Home", "/"),
        Pair("Product", "/features"),
        Pair("Product", "/pricing"),
        Pair("Product", "/benchmarks"),
        Pair("Docs", "/docs/quickstart"),
        Pair("Docs", "/docs/yaml-reference"),
        Pair("Docs", "/docs/jdbc-ingestion"),
        Pair("Blog", "/blog/faceted-search-at-scale"),
        Pair("Blog", "/blog/zero-build-dashboards"),
        Pair("Blog", "/blog/solr-json-facets"),
        Pair("Company", "/about"),
        Pair("Company", "/contact")
    )

    private val pagesNl = arrayOf(
        Pair("Home", "/"),
        Pair("Product", "/functies"),
        Pair("Product", "/prijzen"),
        Pair("Product", "/benchmarks"),
        Pair("Documentatie", "/docs/snelstart"),
        Pair("Documentatie", "/docs/yaml-referentie"),
        Pair("Documentatie", "/docs/sql-koppeling"),
        Pair("Blog", "/blog/faceted-search-op-schaal"),
        Pair("Blog", "/blog/dashboards-zonder-buildstap"),
        Pair("Blog", "/blog/solr-json-facets"),
        Pair("Over ons", "/over-ons"),
        Pair("Over ons", "/contact")
    )

    private val countriesEn = arrayOf(
        "United States", "Netherlands", "Germany", "United Kingdom",
        "France", "Canada", "Belgium", "Sweden", "Australia", "India"
    )
    private val countriesNl = arrayOf(
        "Nederland", "België", "Duitsland", "Verenigd Koninkrijk",
        "Frankrijk", "Verenigde Staten", "Zweden", "Zwitserland", "Spanje", "Overig"
    )
    private val devicesEn = arrayOf("Desktop", "Mobile", "Tablet")
    private val devicesNl = arrayOf("Desktop", "Mobiel", "Tablet")
    private val browsers = arrayOf("Chrome", "Safari", "Edge", "Firefox")

    fun generate(
        outputCsv: Path,
        rows: Long,
        language: SyntheticLanguage,
        seed: Long,
        startNs: Long
    ) {
        val rng = SplittableRandom(seed)
        val baseDate = LocalDate.of(2025, 1, 1)
        val dateStrings = Array(730) { baseDate.plusDays(it.toLong()).toString() }

        val sources = if (language == SyntheticLanguage.NL) sourcesNl else sourcesEn
        val pages = if (language == SyntheticLanguage.NL) pagesNl else pagesEn
        val countries = if (language == SyntheticLanguage.NL) countriesNl else countriesEn
        val devices = if (language == SyntheticLanguage.NL) devicesNl else devicesEn
        val yesVal = if (language == SyntheticLanguage.NL) "Ja" else "Yes"
        val noVal = if (language == SyntheticLanguage.NL) "Nee" else "No"

        val sourcePicker = ArrayList<TrafficSourceSpec>(100)
        for (src in sources) {
            repeat(src.weight) { sourcePicker.add(src) }
        }

        val sb = StringBuilder(256)
        Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8).buffered(1024 * 1024).use { writer ->
            writer.write("session_id,visitor_id,source_group,source,medium,campaign,landing_section,landing_page,country,device,browser,pageviews,duration_sec,bounced,converted,revenue,visit_date\n")
            for (i in 1L..rows) {
                val src = sourcePicker[rng.nextInt(sourcePicker.size)]
                val page = pages[rng.nextInt(pages.size)]
                val country = countries[if (rng.nextInt(100) < 62) rng.nextInt(3) else rng.nextInt(countries.size)]
                val dRoll = rng.nextInt(100)
                val device = when {
                    dRoll < 54 -> devices[0]
                    dRoll < 92 -> devices[1]
                    else -> devices[2]
                }
                val bRoll = rng.nextInt(100)
                val browser = when {
                    bRoll < 60 -> browsers[0]
                    bRoll < 82 -> browsers[1]
                    bRoll < 93 -> browsers[2]
                    else -> browsers[3]
                }
                val visitorId = "VIS-${1 + rng.nextInt(200_000)}"
                val bounced = rng.nextInt(100) < (if (device == devices[1]) 46 else 34)
                val pageviews = if (bounced) 1 else 2 + rng.nextInt(11)
                val durationSec = if (bounced) {
                    5 + rng.nextInt(25)
                } else {
                    pageviews * (22 + rng.nextInt(55))
                }
                val converted = !bounced && rng.nextDouble() < src.convBias
                val revenue = if (converted) 29.0 + rng.nextDouble() * 420.0 else 0.0
                val dateStr = dateStrings[rng.nextInt(dateStrings.size)]

                sb.setLength(0)
                sb.append("SES-").append(i).append(',')
                sb.append(visitorId).append(',')
                SyntheticDataGenerator.appendCsv(sb, src.group).append(',')
                SyntheticDataGenerator.appendCsv(sb, src.source).append(',')
                SyntheticDataGenerator.appendCsv(sb, src.medium).append(',')
                SyntheticDataGenerator.appendCsv(sb, src.campaign).append(',')
                SyntheticDataGenerator.appendCsv(sb, page.first).append(',')
                SyntheticDataGenerator.appendCsv(sb, page.second).append(',')
                SyntheticDataGenerator.appendCsv(sb, country).append(',')
                SyntheticDataGenerator.appendCsv(sb, device).append(',')
                SyntheticDataGenerator.appendCsv(sb, browser).append(',')
                sb.append(pageviews).append(',')
                sb.append(durationSec).append(',')
                sb.append(if (bounced) yesVal else noVal).append(',')
                sb.append(if (converted) 1 else 0).append(',')
                sb.append(String.format(Locale.US, "%.2f", revenue)).append(',')
                sb.append(dateStr).append('\n')
                writer.write(sb.toString())

                SyntheticDataGenerator.logProgress(i, startNs)
            }
        }
    }
}
