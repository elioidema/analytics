package com.facetdash.flow

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.Locale
import java.util.SplittableRandom

enum class SyntheticIndustry(val cliName: String, val defaultCsvName: String) {
    RETAIL("retail", "sales.csv"),
    HELPDESK("helpdesk", "tickets.csv"),
    WEBSITE("website", "traffic.csv"),
    FINANCE("finance", "actuals.csv");

    companion object {
        fun parse(raw: String): SyntheticIndustry =
            entries.firstOrNull { it.cliName.equals(raw.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "Invalid --industry '$raw'. Supported values: ${entries.joinToString(", ") { it.cliName }}"
                )
    }
}

enum class SyntheticLanguage(val cliName: String) {
    EN("en"),
    NL("nl");

    companion object {
        fun parse(raw: String): SyntheticLanguage =
            entries.firstOrNull { it.cliName.equals(raw.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "Invalid --language '$raw'. Supported values: ${entries.joinToString(", ") { it.cliName }}"
                )
    }
}

object SyntheticDataGenerator {

    // ---- Retail datasets (EN / NL) ----
    private val retailBrands = arrayOf(
        "Sony", "Bose", "Apple", "Samsung", "LG", "Dell", "Lenovo", "Dyson",
        "Philips", "Nike", "Adidas", "Garmin", "Canon", "Nikon", "Asus", "Acer",
        "Logitech", "Anker", "Sonos", "Sennheiser", "Bosch", "KitchenAid", "Breville", "Ninja",
        "HP", "Microsoft", "Google", "JBL", "Beats", "Shure", "Razer", "Corsair",
        "Puma", "UnderArmour", "Fitbit", "Polar", "Fujifilm", "GoPro", "TP-Link", "Netgear"
    )

    private val retailTaxonomyEn = arrayOf(
        Triple("Electronics", "Audio", "Headphones"),
        Triple("Electronics", "Audio", "Speakers"),
        Triple("Electronics", "Audio", "Earbuds"),
        Triple("Electronics", "Cameras", "Mirrorless"),
        Triple("Electronics", "Cameras", "Action Cams"),
        Triple("Electronics", "TV & Video", "OLED TVs"),
        Triple("Electronics", "TV & Video", "Projectors"),
        Triple("Computing", "Laptops", "Ultrabooks"),
        Triple("Computing", "Laptops", "Gaming Laptops"),
        Triple("Computing", "Peripherals", "Keyboards"),
        Triple("Computing", "Peripherals", "Mice"),
        Triple("Computing", "Networking", "Mesh Routers"),
        Triple("Home", "Kitchen", "Espresso Machines"),
        Triple("Home", "Kitchen", "Air Fryers"),
        Triple("Home", "Kitchen", "Blenders"),
        Triple("Home", "Cleaning", "Cordless Vacuums"),
        Triple("Home", "Cleaning", "Robot Vacuums"),
        Triple("Sports", "Fitness", "Smartwatches"),
        Triple("Sports", "Fitness", "Running Shoes"),
        Triple("Sports", "Outdoor", "GPS Trackers"),
        Triple("Mobile", "Smartphones", "Flagship"),
        Triple("Mobile", "Accessories", "Power Banks"),
        Triple("Mobile", "Accessories", "Chargers"),
        Triple("Gaming", "Consoles", "Controllers")
    )

    private val retailTaxonomyNl = arrayOf(
        Triple("Elektronica", "Audio", "Koptelefoons"),
        Triple("Elektronica", "Audio", "Speakers"),
        Triple("Elektronica", "Audio", "Oordopjes"),
        Triple("Elektronica", "Camera's", "Systeemcamera's"),
        Triple("Elektronica", "Camera's", "Actioncams"),
        Triple("Elektronica", "Beeld & Geluid", "OLED-tv's"),
        Triple("Elektronica", "Beeld & Geluid", "Beamers"),
        Triple("Computers", "Laptops", "Ultrabooks"),
        Triple("Computers", "Laptops", "Gaming-laptops"),
        Triple("Computers", "Randapparatuur", "Toetsenborden"),
        Triple("Computers", "Randapparatuur", "Muizen"),
        Triple("Computers", "Netwerk", "Mesh-routers"),
        Triple("Huishouden", "Keuken", "Espressomachines"),
        Triple("Huishouden", "Keuken", "Airfryers"),
        Triple("Huishouden", "Keuken", "Blenders"),
        Triple("Huishouden", "Schoonmaak", "Steelstofzuigers"),
        Triple("Huishouden", "Schoonmaak", "Robotstofzuigers"),
        Triple("Sport", "Fitness", "Smartwatches"),
        Triple("Sport", "Fitness", "Hardloopschoenen"),
        Triple("Sport", "Outdoor", "GPS-trackers"),
        Triple("Mobiel", "Smartphones", "Topmodellen"),
        Triple("Mobiel", "Accessoires", "Powerbanks"),
        Triple("Mobiel", "Accessoires", "Opladers"),
        Triple("Gaming", "Consoles", "Controllers")
    )

    private val retailAdjectivesEn = arrayOf(
        "Pro", "Ultra", "Wireless", "Noise Cancelling", "Compact", "Studio",
        "Smart", "Ergonomic", "Series X", "Max", "Lite", "Edition 2026",
        "Carbon", "Precision", "Turbo", "Eco"
    )

    private val retailAdjectivesNl = arrayOf(
        "Pro", "Ultra", "Draadloos", "Noise Cancelling", "Compact", "Studio",
        "Slim", "Ergonomisch", "Serie X", "Max", "Stil", "Editie 2026",
        "Carbon", "Precisie", "Turbo", "Duurzaam"
    )

    private val retailRegionsEn = arrayOf(
        "North America", "Western Europe", "Northern Europe", "Southern Europe",
        "Asia Pacific", "Latin America", "Middle East", "Africa"
    )

    private val retailRegionsNl = arrayOf(
        "Nederland", "BelgiÃ«", "Duitsland", "Frankrijk",
        "ScandinaviÃ«", "Verenigd Koninkrijk", "Zuid-Europa", "Overig"
    )

    private val retailChannelsEn = arrayOf("Online", "Retail Store", "Marketplace", "B2B Direct")
    private val retailChannelsNl = arrayOf("Webshop", "Winkel", "Marktplaats", "Zakelijk (B2B)")

    // ---- Helpdesk datasets (EN / NL) ----
    private data class TicketTemplate(
        val category: String,
        val subcategory: String,
        val team: String,
        val subject: String,
        val description: String
    )

    private val helpdeskTemplatesEn = arrayOf(
        TicketTemplate(
            "Access & Auth", "SSO / SAML", "Identity Team",
            "SSO login failing with HTTP 403 after IdP certificate rotation",
            "Users cannot sign in through SAML single sign-on since this morning. Browser stops at callback with HTTP 403; clearing cookies and incognito mode did not help. Please check IdP metadata and assertion signing."
        ),
        TicketTemplate(
            "Access & Auth", "2FA & MFA", "Identity Team",
            "Two-factor authentication code rejected on authenticator app",
            "Customer reset their mobile phone and can no longer generate valid 2FA TOTP codes. Backup recovery codes were not saved. Requesting verified identity check and MFA reset."
        ),
        TicketTemplate(
            "Access & Auth", "Permissions", "Identity Team",
            "Unable to grant read-only dashboard access to new analyst role",
            "Admin assigned the Analyst role in workspace settings, yet the user still receives an unauthorized banner when opening shared dashboards and CSV exports."
        ),
        TicketTemplate(
            "Access & Auth", "Password Reset", "Service Desk",
            "Password reset email never arrives on corporate domain",
            "Multiple team members triggered password reset links over the last hour but nothing arrived in inbox or spam. Suspecting SPF or mail relay throttling on outbound notifications."
        ),
        TicketTemplate(
            "Billing & Account", "Invoices", "Billing Team",
            "Missing VAT number and PO reference on monthly invoice PDF",
            "Finance team requires our EU VAT ID and purchase order number printed on the invoice PDF before approving payment. Please regenerate the invoice for this billing cycle."
        ),
        TicketTemplate(
            "Billing & Account", "Subscriptions", "Billing Team",
            "Seat count upgrade billed twice after card verification retry",
            "Added 15 seats to the annual plan and retried 3DS card confirmation after a timeout. Two pending charges now appear on the company statement; requesting refund of duplicate charge."
        ),
        TicketTemplate(
            "Billing & Account", "Plan Limits", "Billing Team",
            "Workspace hit API rate limit quota ahead of scheduled sync",
            "Nightly data pipeline received HTTP 429 Too Many Requests at 02:00 UTC. Usage chart shows half the monthly allowance used; please clarify burst limits and upgrade options."
        ),
        TicketTemplate(
            "Platform & Bugs", "Performance", "Core Engineering",
            "Dashboard facet query timeout on 5M row dataset after filter change",
            "Applying three multi-select filters together with a 24-month date histogram takes over 15 seconds and occasionally times out in Chrome. Needs query profiling and index tuning."
        ),
        TicketTemplate(
            "Platform & Bugs", "Exports & Reports", "Core Engineering",
            "CSV export truncates UTF-8 accented characters in Excel",
            "Exported customer reports show broken encoding for accented names like Muller and Cote d'Azur when opened directly in Microsoft Excel. Requesting UTF-8 BOM option."
        ),
        TicketTemplate(
            "Platform & Bugs", "UI & Charts", "Frontend Team",
            "Stacked bar chart tooltip clipped on narrow laptop viewport",
            "When hovering over the rightmost month bar on a 13-inch screen, the chart tooltip extends past the viewport edge and hides the revenue figure."
        ),
        TicketTemplate(
            "Platform & Bugs", "Search", "Core Engineering",
            "Full-text search does not match hyphenated SKU codes",
            "Searching for SKU-4021 returns zero hits unless wrapped in quotes, whereas partial brand keywords work fine. Customer expects exact SKU lookup in the top search bar."
        ),
        TicketTemplate(
            "Integrations", "Webhooks", "Integrations Team",
            "Webhook delivery failing with TLS handshake timeout",
            "Outbound webhook events to our internal gateway fail after 3 retries with TLS handshake timeout. Endpoint uses a newly issued wildcard SSL certificate; please verify CA trust store."
        ),
        TicketTemplate(
            "Integrations", "Database Sync", "Integrations Team",
            "PostgreSQL incremental watermark sync skipped late-arriving rows",
            "Hourly JDBC upsert job missed orders updated during the previous minute because updated_at uses server local time instead of UTC. Seeking guidance on watermark overlap."
        ),
        TicketTemplate(
            "Integrations", "API & SDK", "Integrations Team",
            "Pagination cursor returns duplicate records on page 4",
            "Calling the v2 REST export endpoint with cursor pagination returns overlapping order IDs whenever concurrent writes happen during extraction."
        ),
        TicketTemplate(
            "Infrastructure", "VPN & Network", "Infra & Security",
            "Corporate VPN blocks WebSocket live stream connection",
            "Users connected via split-tunnel VPN see live feed disconnect every 60 seconds with status 1006. Direct office network works smoothly; firewall idle timeout suspected."
        ),
        TicketTemplate(
            "Infrastructure", "Storage & Backup", "Infra & Security",
            "Disk space warning during zero-downtime index swap",
            "Nightly full rebuild ran out of temporary disk space while building slot_b next to the active index. Requesting segment optimization and retention guidance."
        )
    )

    private val helpdeskTemplatesNl = arrayOf(
        TicketTemplate(
            "Toegang & Beveiliging", "SSO / SAML", "Team Identiteit",
            "Inloggen via SSO mislukt met foutmelding 403 na certificaatvernieuwing",
            "Medewerkers kunnen sinds vanochtend niet meer inloggen via SAML single sign-on. De browser stopt bij de doorverwijzing met HTTP 403; cookies wissen en incognito hielpen niet. Graag de IdP-metadata controleren."
        ),
        TicketTemplate(
            "Toegang & Beveiliging", "2FA & MFA", "Team Identiteit",
            "Tweefactorauthenticatie-code wordt geweigerd in authenticator-app",
            "Gebruiker heeft een nieuwe telefoon en kan geen geldige 2FA-codes meer genereren. Herstelcodes zijn niet bewaard. Verzoek om identiteitscontrole en reset van MFA."
        ),
        TicketTemplate(
            "Toegang & Beveiliging", "Machtigingen", "Team Identiteit",
            "Alleen-lezen rechten voor nieuw analistenaccount werken niet",
            "Beheerder heeft de rol Analist toegekend, maar de gebruiker krijgt nog steeds een toegang geweigerd melding bij gedeelde dashboards en CSV-exports."
        ),
        TicketTemplate(
            "Toegang & Beveiliging", "Wachtwoord resetten", "Servicedesk",
            "E-mail voor wachtwoordherstel komt niet aan op bedrijfsdomein",
            "Meerdere collega's hebben het afgelopen uur een wachtwoordreset aangevraagd maar ontvangen niets in inbox of spam. Vermoeden van SPF- of mailrelay-vertraging."
        ),
        TicketTemplate(
            "Facturatie & Account", "Facturen", "Team Facturatie",
            "BTW-nummer en inkooporder ontbreken op maandfactuur PDF",
            "Onze financiele administratie heeft het BTW-nummer en referentienummer op de factuur-PDF nodig voordat betaling wordt goedgekeurd. Graag de factuur opnieuw aanmaken."
        ),
        TicketTemplate(
            "Facturatie & Account", "Abonnementen", "Team Facturatie",
            "Uitbreiding van gebruikerslicenties dubbel afgeschreven",
            "15 extra licenties toegevoegd aan het jaarabonnement en na een time-out opnieuw bevestigd. Nu staan er twee reserveringen op het rekeningoverzicht; verzoek om creditering."
        ),
        TicketTemplate(
            "Facturatie & Account", "Limieten", "Team Facturatie",
            "API-limiet bereikt tijdens nachtelijke synchronisatie",
            "De nachtelijke koppeling kreeg om 02:00 HTTP 429 meldingen terug. Het verbruiksoverzicht toont nog voldoende ruimte; graag toelichting op pieklimieten en bundeluitbreiding."
        ),
        TicketTemplate(
            "Platform & Bugs", "Prestaties", "Team Engineering",
            "Trage laadtijd en time-out bij filteren op grote dataset",
            "Het combineren van drie filters met een 24-maands grafiek duurt ruim 15 seconden en loopt soms vast in Chrome. Graag query-analyse en indexoptimalisatie."
        ),
        TicketTemplate(
            "Platform & Bugs", "Exports & Rapporten", "Team Engineering",
            "CSV-export toont vreemde tekens bij trema's en accenten in Excel",
            "Geexporteerde rapporten geven leesfouten bij namen met accenten en trema's wanneer ze direct in Microsoft Excel worden geopend. Verzoek om UTF-8 BOM ondersteuning."
        ),
        TicketTemplate(
            "Platform & Bugs", "Interface & Grafieken", "Team Frontend",
            "Tooltip van gestapelde grafiek valt buiten beeld op kleine laptop",
            "Bij het aanwijzen van de meest rechtse maand op een 13-inch scherm valt de tooltip gedeeltelijk buiten het venster waardoor de omzet onleesbaar is."
        ),
        TicketTemplate(
            "Platform & Bugs", "Zoeken", "Team Engineering",
            "Zoekbalk vindt artikelcodes met koppelteken niet zonder aanhalingstekens",
            "Zoeken op SKU-4021 levert nul resultaten op tenzij tussen aanhalingstekens geplaatst, terwijl merkwoorden wel direct werken. Klant verwacht directe treffer op artikelcode."
        ),
        TicketTemplate(
            "Koppelingen", "Webhooks", "Team Integraties",
            "Webhook-aflevering mislukt door TLS handshake time-out",
            "Uitgaande webhooks naar onze interne gateway falen na 3 pogingen met een TLS time-out. Het endpoint gebruikt een nieuw wildcard SSL-certificaat; graag vertrouwde CA's controleren."
        ),
        TicketTemplate(
            "Koppelingen", "Databasesync", "Team Integraties",
            "PostgreSQL watermark-synchronisatie mist laat bijgewerkte orders",
            "De uurlijkse JDBC-sync miste bestellingen die tijdens de vorige minuut zijn gewijzigd door tijdzoneverschil tussen lokale tijd en UTC. Graag advies voor watermark-overlap."
        ),
        TicketTemplate(
            "Koppelingen", "API & SDK", "Team Integraties",
            "Paginering met cursor levert dubbele records op vanaf pagina 4",
            "Bij het ophalen van data via het v2 REST-endpoint ontstaan dubbele order-ID's zodra er gelijktijdig nieuwe mutaties worden weggeschreven."
        ),
        TicketTemplate(
            "Infrastructuur", "VPN & Netwerk", "Team Infra",
            "Bedrijfs-VPN verbreekt live streamingverbinding na 60 seconden",
            "Gebruikers op de VPN zien de live gegevensstroom elke minuut wegvallen met foutcode 1006. Op kantoor werkt het stabiel; vermoeden van firewall idle-timeout."
        ),
        TicketTemplate(
            "Infrastructuur", "Opslag & Back-up", "Team Infra",
            "Schijfruimtewaarschuwing tijdens index-swap in de nacht",
            "De nachtelijke herbouw liep tegen een schijflimiet aan toen slot_b naast de actieve index werd opgebouwd. Graag advies voor segmentoptimalisatie en retentie."
        )
    )

    private val helpdeskPrioritiesEn = arrayOf("Critical", "High", "Medium", "Low")
    private val helpdeskPrioritiesNl = arrayOf("Kritiek", "Hoog", "Normaal", "Laag")
    private val helpdeskStatusesEn = arrayOf("Resolved", "Closed", "In Progress", "Waiting on Customer", "Open")
    private val helpdeskStatusesNl = arrayOf("Opgelost", "Gesloten", "In behandeling", "Wacht op klant", "Open")
    private val helpdeskChannelsEn = arrayOf("Web Portal", "Email", "Live Chat", "Phone", "Slack")
    private val helpdeskChannelsNl = arrayOf("Klantportaal", "E-mail", "Livechat", "Telefoon", "Slack")
    private val helpdeskAgentsEn = arrayOf(
        "Emma Carter", "Liam Brooks", "Noah Patel", "Sofia Morales",
        "Lucas Meyer", "Maya Chen", "Oliver Grant", "Hannah Kim",
        "Ethan Reed", "Chloe Bennett", "Daniel Park", "Zoe Turner"
    )
    private val helpdeskAgentsNl = arrayOf(
        "Sanne de Vries", "Daan Bakker", "Lotte Jansen", "Bram Visser",
        "Eva Smit", "Sem Meijer", "Noor Mulder", "Milan de Boer",
        "Julia Bos", "Luuk Vos", "Tess Peters", "Timo Hendriks"
    )
    private val helpdeskContextEn = arrayOf(
        "Affecting 12 users in the EU region.",
        "Reproduced on Chrome 131 and Edge.",
        "Customer escalated ahead of Friday release.",
        "Logs and HAR trace attached by reporter.",
        "Workaround temporarily applied; root fix needed.",
        "First noticed after last night's deployment."
    )
    private val helpdeskContextNl = arrayOf(
        "Treft 12 gebruikers op de locatie Utrecht.",
        "Gereproduceerd in Chrome 131 en Edge.",
        "Klant heeft geescaleerd voor de release van vrijdag.",
        "Logbestanden en HAR-trace zijn meegestuurd.",
        "Tijdelijke workaround actief; structurele oplossing gewenst.",
        "Voor het eerst gemeld na de update van gisteravond."
    )

    // ---- Website Traffic datasets (EN / NL) ----
    private data class TrafficSourceSpec(
        val group: String,
        val source: String,
        val medium: String,
        val campaign: String,
        val weight: Int,
        val convBias: Double
    )

    private val websiteSourcesEn = arrayOf(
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

    private val websiteSourcesNl = arrayOf(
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

    private val websitePagesEn = arrayOf(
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

    private val websitePagesNl = arrayOf(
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

    private val websiteCountriesEn = arrayOf(
        "United States", "Netherlands", "Germany", "United Kingdom",
        "France", "Canada", "Belgium", "Sweden", "Australia", "India"
    )
    private val websiteCountriesNl = arrayOf(
        "Nederland", "BelgiÃ«", "Duitsland", "Verenigd Koninkrijk",
        "Frankrijk", "Verenigde Staten", "Zweden", "Zwitserland", "Spanje", "Overig"
    )
    private val websiteDevicesEn = arrayOf("Desktop", "Mobile", "Tablet")
    private val websiteDevicesNl = arrayOf("Desktop", "Mobiel", "Tablet")
    private val websiteBrowsers = arrayOf("Chrome", "Safari", "Edge", "Firefox")

    fun generate(
        outputCsv: Path,
        rows: Long,
        industry: SyntheticIndustry = SyntheticIndustry.RETAIL,
        language: SyntheticLanguage = SyntheticLanguage.EN,
        seed: Long = 42L
    ) {
        require(rows > 0) { "--rows must be a positive integer (got $rows)" }
        Files.createDirectories(outputCsv.parent)
        val startNs = System.nanoTime()
        println(
            String.format(
                Locale.US,
                "== Generating %,d synthetic %s rows (lang=%s) -> %s ==",
                rows, industry.cliName, language.cliName, outputCsv
            )
        )

        when (industry) {
            SyntheticIndustry.RETAIL -> generateRetail(outputCsv, rows, language, seed, startNs)
            SyntheticIndustry.HELPDESK -> generateHelpdesk(outputCsv, rows, language, seed, startNs)
            SyntheticIndustry.WEBSITE -> generateWebsite(outputCsv, rows, language, seed, startNs)
            SyntheticIndustry.FINANCE -> generateFinance(outputCsv, rows, language, seed, startNs)
        }

        val elapsed = (System.nanoTime() - startNs) / 1_000_000_000.0
        val sizeMb = Files.size(outputCsv) / (1024.0 * 1024.0)
        println(String.format(Locale.US, "== Done: %,d rows (%.1f MB) in %.2fs ==", rows, sizeMb, elapsed))
    }

    /**
     * Scaffolds project folders, flow.yaml, and a ready-to-explore localized dashboard
     * if they do not already exist in [projectDir]. Existing user configs are preserved.
     */
    fun scaffoldProjectIfMissing(
        projectDir: Path,
        projectName: String,
        industry: SyntheticIndustry,
        language: SyntheticLanguage,
        csvFileName: String = industry.defaultCsvName
    ) {
        val slotADir = projectDir.resolve("data/slot_a")
        val flowDir = projectDir.resolve("flow")
        val dashDir = projectDir.resolve("dashboards")
        Files.createDirectories(slotADir)
        Files.createDirectories(flowDir.resolve("sources"))
        Files.createDirectories(dashDir)

        val coreProps = slotADir.resolve("core.properties")
        if (!Files.exists(coreProps)) {
            Files.writeString(coreProps, "name=$projectName\nconfigSet=facetdash_default\ndataDir=index\n", StandardCharsets.UTF_8)
        }

        val gitIgnore = projectDir.resolve(".gitignore")
        if (!Files.exists(gitIgnore)) {
            Files.writeString(
                gitIgnore,
                "# Keep dashboards/ and flow/ in Git; exclude transient locks, logs, and local binary indexes\n**/write.lock\n**/tlog/\ndata/\n",
                StandardCharsets.UTF_8
            )
        }

        if (industry == SyntheticIndustry.FINANCE) {
            val hierYaml = flowDir.resolve("hierarchies.yaml")
            if (!Files.exists(hierYaml)) {
                Files.writeString(hierYaml, buildFinanceHierarchiesYaml(), StandardCharsets.UTF_8)
                println("   Created hierarchies: $hierYaml")
            }
            val actualsYaml = flowDir.resolve("actuals.yaml")
            if (!Files.exists(actualsYaml)) {
                Files.writeString(actualsYaml, buildFinanceActualsFlowYaml(csvFileName), StandardCharsets.UTF_8)
                println("   Created flow config: $actualsYaml")
            }
            val budgetYaml = flowDir.resolve("budget.yaml")
            if (!Files.exists(budgetYaml)) {
                Files.writeString(budgetYaml, buildFinanceBudgetFlowYaml(), StandardCharsets.UTF_8)
                println("   Created flow config: $budgetYaml")
            }
        } else {
            val flowYaml = flowDir.resolve("flow.yaml")
            if (!Files.exists(flowYaml)) {
                Files.writeString(flowYaml, buildFlowYaml(industry, csvFileName), StandardCharsets.UTF_8)
                println("   Created flow config: $flowYaml")
            }
        }

        val existingDashboards = Files.list(dashDir).use { s ->
            s.anyMatch { Files.isRegularFile(it) && it.fileName.toString().matches(Regex(".*\\.(ya?ml|json)$", RegexOption.IGNORE_CASE)) }
        }
        if (!existingDashboards) {
            val dashFile = dashDir.resolve(
                when (industry) {
                    SyntheticIndustry.RETAIL -> "sales_explorer.yaml"
                    SyntheticIndustry.HELPDESK -> "helpdesk_explorer.yaml"
                    SyntheticIndustry.WEBSITE -> "website_traffic.yaml"
                    SyntheticIndustry.FINANCE -> "actuals_vs_budget.yaml"
                }
            )
            Files.writeString(dashFile, buildDashboardYaml(industry, language), StandardCharsets.UTF_8)
            println("   Created dashboard:   $dashFile")
        }
    }

    private fun generateRetail(
        outputCsv: Path,
        rows: Long,
        language: SyntheticLanguage,
        seed: Long,
        startNs: Long
    ) {
        val rng = SplittableRandom(seed)
        val baseDate = LocalDate.of(2025, 1, 1)
        val dateStrings = Array(730) { baseDate.plusDays(it.toLong()).toString() }

        val taxonomy = if (language == SyntheticLanguage.NL) retailTaxonomyNl else retailTaxonomyEn
        val adjectives = if (language == SyntheticLanguage.NL) retailAdjectivesNl else retailAdjectivesEn
        val regions = if (language == SyntheticLanguage.NL) retailRegionsNl else retailRegionsEn
        val channels = if (language == SyntheticLanguage.NL) retailChannelsNl else retailChannelsEn

        val skuCount = 25_000
        val skuBrandIdx = IntArray(skuCount) {
            if (rng.nextInt(100) < 55) rng.nextInt(10) else rng.nextInt(retailBrands.size)
        }
        val skuTaxIdx = IntArray(skuCount) { rng.nextInt(taxonomy.size) }
        val skuBasePrice = DoubleArray(skuCount) {
            val tier = rng.nextInt(100)
            when {
                tier < 45 -> 19.0 + rng.nextInt(130)
                tier < 80 -> 150.0 + rng.nextInt(450)
                else -> 600.0 + rng.nextInt(1900)
            }
        }
        val skuNames = Array(skuCount) { i ->
            val b = retailBrands[skuBrandIdx[i]]
            val seg = taxonomy[skuTaxIdx[i]].third
            val adj1 = adjectives[rng.nextInt(adjectives.size)]
            val adj2 = adjectives[rng.nextInt(adjectives.size)]
            "$b $adj1 $adj2 $seg M${100 + (i % 900)}"
        }

        val sb = StringBuilder(256)
        Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8).buffered(1024 * 1024).use { writer ->
            writer.write("order_id,product_id,brand,category,subcategory,segment,region,channel,customer_id,product_name,unit_price,quantity,profit,order_date\n")
            for (i in 1L..rows) {
                val sku = rng.nextInt(skuCount)
                val brand = retailBrands[skuBrandIdx[sku]]
                val tax = taxonomy[skuTaxIdx[sku]]
                val region = regions[if (rng.nextInt(100) < 60) rng.nextInt(3) else rng.nextInt(regions.size)]
                val channel = channels[rng.nextInt(channels.size)]
                val custId = 1 + rng.nextInt(250_000)
                val unitPrice = skuBasePrice[sku] * (0.90 + rng.nextDouble() * 0.20)
                val qty = 1 + (if (rng.nextInt(100) < 75) rng.nextInt(2) else rng.nextInt(7))
                val marginRate = 0.15 + rng.nextDouble() * 0.30
                val profit = unitPrice * qty * marginRate
                val dateStr = dateStrings[rng.nextInt(dateStrings.size)]

                sb.setLength(0)
                sb.append("ORD-").append(i).append(',')
                sb.append("SKU-").append(sku + 1).append(',')
                sb.append(brand).append(',')
                sb.append(tax.first).append(',')
                sb.append(tax.second).append(',')
                sb.append(tax.third).append(',')
                sb.append(region).append(',')
                sb.append(channel).append(',')
                sb.append("CUST-").append(custId).append(',')
                sb.append(skuNames[sku]).append(',')
                sb.append(String.format(Locale.US, "%.2f", unitPrice)).append(',')
                sb.append(qty).append(',')
                sb.append(String.format(Locale.US, "%.2f", profit)).append(',')
                sb.append(dateStr).append('\n')
                writer.write(sb.toString())

                logProgress(i, startNs)
            }
        }
    }
    private fun generateHelpdesk(
        outputCsv: Path,
        rows: Long,
        language: SyntheticLanguage,
        seed: Long,
        startNs: Long
    ) {
        val rng = SplittableRandom(seed)
        val baseDate = LocalDate.of(2025, 1, 1)
        val dateStrings = Array(730) { baseDate.plusDays(it.toLong()).toString() }

        val templates = if (language == SyntheticLanguage.NL) helpdeskTemplatesNl else helpdeskTemplatesEn
        val priorities = if (language == SyntheticLanguage.NL) helpdeskPrioritiesNl else helpdeskPrioritiesEn
        val statuses = if (language == SyntheticLanguage.NL) helpdeskStatusesNl else helpdeskStatusesEn
        val channels = if (language == SyntheticLanguage.NL) helpdeskChannelsNl else helpdeskChannelsEn
        val agents = if (language == SyntheticLanguage.NL) helpdeskAgentsNl else helpdeskAgentsEn
        val contexts = if (language == SyntheticLanguage.NL) helpdeskContextNl else helpdeskContextEn
        val yesVal = if (language == SyntheticLanguage.NL) "Ja" else "Yes"
        val noVal = if (language == SyntheticLanguage.NL) "Nee" else "No"

        val sb = StringBuilder(512)
        Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8).buffered(1024 * 1024).use { writer ->
            writer.write("ticket_id,account_id,category,subcategory,priority,status,channel,team,assignee,subject,description,first_response_hours,resolution_hours,csat_score,sla_breached,created_date\n")
            for (i in 1L..rows) {
                val tpl = templates[rng.nextInt(templates.size)]
                val pRoll = rng.nextInt(100)
                val pIdx = when {
                    pRoll < 8 -> 0   // Critical
                    pRoll < 30 -> 1  // High
                    pRoll < 78 -> 2  // Medium
                    else -> 3        // Low
                }
                val sRoll = rng.nextInt(100)
                val status = when {
                    sRoll < 52 -> statuses[0] // Resolved
                    sRoll < 78 -> statuses[1] // Closed
                    sRoll < 90 -> statuses[2] // In Progress
                    sRoll < 96 -> statuses[3] // Waiting on Customer
                    else -> statuses[4]       // Open
                }
                val channel = channels[rng.nextInt(channels.size)]
                val agent = agents[rng.nextInt(agents.size)]
                val accountId = "ACC-${1 + rng.nextInt(4_000)}"
                val ctx = contexts[rng.nextInt(contexts.size)]

                val firstResponse = when (pIdx) {
                    0 -> 0.2 + rng.nextDouble() * 1.5
                    1 -> 0.5 + rng.nextDouble() * 4.5
                    2 -> 1.0 + rng.nextDouble() * 10.0
                    else -> 2.0 + rng.nextDouble() * 20.0
                }
                val resolutionHours = firstResponse + when (pIdx) {
                    0 -> 0.5 + rng.nextDouble() * 6.0
                    1 -> 2.0 + rng.nextDouble() * 22.0
                    2 -> 4.0 + rng.nextDouble() * 56.0
                    else -> 8.0 + rng.nextDouble() * 110.0
                }
                val slaLimit = when (pIdx) {
                    0 -> 4.0
                    1 -> 16.0
                    2 -> 48.0
                    else -> 96.0
                }
                val breached = resolutionHours > slaLimit
                val csat = if (breached) {
                    (2.2 + rng.nextDouble() * 2.0).coerceAtMost(5.0)
                } else {
                    (3.6 + rng.nextDouble() * 1.4).coerceAtMost(5.0)
                }
                val dateStr = dateStrings[rng.nextInt(dateStrings.size)]

                val subject = "${tpl.subject} (#${1000 + (i % 9000)})"
                val description = "${tpl.description} $ctx"

                sb.setLength(0)
                sb.append("TCK-").append(i).append(',')
                sb.append(accountId).append(',')
                appendCsv(sb, tpl.category).append(',')
                appendCsv(sb, tpl.subcategory).append(',')
                appendCsv(sb, priorities[pIdx]).append(',')
                appendCsv(sb, status).append(',')
                appendCsv(sb, channel).append(',')
                appendCsv(sb, tpl.team).append(',')
                appendCsv(sb, agent).append(',')
                appendCsv(sb, subject).append(',')
                appendCsv(sb, description).append(',')
                sb.append(String.format(Locale.US, "%.2f", firstResponse)).append(',')
                sb.append(String.format(Locale.US, "%.2f", resolutionHours)).append(',')
                sb.append(String.format(Locale.US, "%.1f", csat)).append(',')
                sb.append(if (breached) yesVal else noVal).append(',')
                sb.append(dateStr).append('\n')
                writer.write(sb.toString())

                logProgress(i, startNs)
            }
        }
    }
    private fun generateWebsite(
        outputCsv: Path,
        rows: Long,
        language: SyntheticLanguage,
        seed: Long,
        startNs: Long
    ) {
        val rng = SplittableRandom(seed)
        val baseDate = LocalDate.of(2025, 1, 1)
        val dateStrings = Array(730) { baseDate.plusDays(it.toLong()).toString() }

        val sources = if (language == SyntheticLanguage.NL) websiteSourcesNl else websiteSourcesEn
        val pages = if (language == SyntheticLanguage.NL) websitePagesNl else websitePagesEn
        val countries = if (language == SyntheticLanguage.NL) websiteCountriesNl else websiteCountriesEn
        val devices = if (language == SyntheticLanguage.NL) websiteDevicesNl else websiteDevicesEn
        val yesVal = if (language == SyntheticLanguage.NL) "Ja" else "Yes"
        val noVal = if (language == SyntheticLanguage.NL) "Nee" else "No"

        // Pre-build weighted source lookup table (length = sum of weights = 100)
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
                    dRoll < 54 -> devices[0] // Desktop
                    dRoll < 92 -> devices[1] // Mobile
                    else -> devices[2]       // Tablet
                }
                val bRoll = rng.nextInt(100)
                val browser = when {
                    bRoll < 60 -> websiteBrowsers[0] // Chrome
                    bRoll < 82 -> websiteBrowsers[1] // Safari
                    bRoll < 93 -> websiteBrowsers[2] // Edge
                    else -> websiteBrowsers[3]       // Firefox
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
                appendCsv(sb, src.group).append(',')
                appendCsv(sb, src.source).append(',')
                appendCsv(sb, src.medium).append(',')
                appendCsv(sb, src.campaign).append(',')
                appendCsv(sb, page.first).append(',')
                appendCsv(sb, page.second).append(',')
                appendCsv(sb, country).append(',')
                appendCsv(sb, device).append(',')
                appendCsv(sb, browser).append(',')
                sb.append(pageviews).append(',')
                sb.append(durationSec).append(',')
                sb.append(if (bounced) yesVal else noVal).append(',')
                sb.append(if (converted) 1 else 0).append(',')
                sb.append(String.format(Locale.US, "%.2f", revenue)).append(',')
                sb.append(dateStr).append('\n')
                writer.write(sb.toString())

                logProgress(i, startNs)
            }
        }
    }

    private data class FinanceOrgSpec(val division: String, val department: String, val team: String, val owner: String)
    private data class FinanceAccountSpec(
        val group: String,
        val account: String,
        val glCode: String,
        val vendors: Array<String>,
        val memos: Array<String>,
        val baseAmount: Double
    )

    private fun generateFinance(
        actualsCsv: Path,
        rows: Long,
        language: SyntheticLanguage,
        seed: Long,
        startNs: Long
    ) {
        val isNl = language == SyntheticLanguage.NL
        val sourcesDir = actualsCsv.parent
        Files.createDirectories(sourcesDir)

        val orgSpecs = if (isNl) arrayOf(
            FinanceOrgSpec("Technologie", "Engineering", "Platform", "Hoofd Engineering"),
            FinanceOrgSpec("Technologie", "Engineering", "Data & Zoeken", "Hoofd Engineering"),
            FinanceOrgSpec("Technologie", "Engineering", "Frontend", "Hoofd Engineering"),
            FinanceOrgSpec("Commercie", "Verkoop", "Enterprise Verkoop", "Hoofd Verkoop"),
            FinanceOrgSpec("Commercie", "Verkoop", "Mid-Market Verkoop", "Hoofd Verkoop"),
            FinanceOrgSpec("Commercie", "Marketing", "Performance Marketing", "Hoofd Marketing"),
            FinanceOrgSpec("Commercie", "Marketing", "Merk & Content", "Hoofd Marketing"),
            FinanceOrgSpec("Operatie", "Operatie", "Klantsucces", "Hoofd Operatie"),
            FinanceOrgSpec("Operatie", "Operatie", "Financien & HR", "CFO")
        ) else arrayOf(
            FinanceOrgSpec("Technology", "Engineering", "Platform", "VP Engineering"),
            FinanceOrgSpec("Technology", "Engineering", "Data & Search", "VP Engineering"),
            FinanceOrgSpec("Technology", "Engineering", "Frontend", "VP Engineering"),
            FinanceOrgSpec("Commercial", "Sales", "Enterprise Sales", "VP Sales"),
            FinanceOrgSpec("Commercial", "Sales", "Mid-Market Sales", "VP Sales"),
            FinanceOrgSpec("Commercial", "Marketing", "Performance Marketing", "VP Marketing"),
            FinanceOrgSpec("Commercial", "Marketing", "Brand & Content", "VP Marketing"),
            FinanceOrgSpec("Operations", "Operations", "Customer Success", "VP Operations"),
            FinanceOrgSpec("Operations", "Operations", "Finance & People", "CFO")
        )

        val accountSpecs = if (isNl) arrayOf(
            FinanceAccountSpec(
                "Bedrijfskosten", "Cloud & Infra", "6100 AWS Compute",
                arrayOf("AWS", "Cloudflare"),
                arrayOf("AWS productiecluster maandfactuur", "EC2 en RDS productiecapaciteit", "Cloudflare Enterprise CDN en WAF"),
                850.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Cloud & Infra", "6110 Observability",
                arrayOf("Datadog", "Sentry", "Grafana Labs"),
                arrayOf("Datadog APM en logretentie", "Sentry foutmonitoring licentie", "Grafana Cloud metingen"),
                420.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Software & SaaS", "6200 Ontwikkeltools",
                arrayOf("GitHub", "JetBrains", "Linear"),
                arrayOf("GitHub Enterprise seat-verlenging", "JetBrains All Products Pack", "Linear teamlicenties"),
                310.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Software & SaaS", "6210 CRM & Kantoor",
                arrayOf("HubSpot", "Slack", "Notion"),
                arrayOf("HubSpot CRM abonnement kwartaal", "Slack Business+ werkruimte", "Notion kennisbank licentie"),
                460.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Marketingcampagnes", "6300 Betaald Zoeken",
                arrayOf("Google Ads", "LinkedIn Ads"),
                arrayOf("Google Ads zoekcampagne B2B", "LinkedIn gesponsorde campagne"),
                680.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Marketingcampagnes", "6310 Evenementen",
                arrayOf("RAI Amsterdam", "Eventbrite", "Studio Noord"),
                arrayOf("Beursstand Data Expo Utrecht", "Klantdag catering en locatie", "Productvideo en ontwerp"),
                740.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Personeel & Extern", "6400 Salaris & Bonus",
                arrayOf("Salarisadministratie", "Deel"),
                arrayOf("Maandelijkse loonrun team", "Kwartaalbonus en pensioenafdracht"),
                2100.0
            ),
            FinanceAccountSpec(
                "Bedrijfskosten", "Personeel & Extern", "6410 Externe Inhuur",
                arrayOf("TechConsult BV", "UX Studio NL", "AuditPartners"),
                arrayOf("Externe architectuurbegeleiding", "UX-onderzoek en ontwerp", "Financiele controle en advies"),
                1150.0
            )
        ) else arrayOf(
            FinanceAccountSpec(
                "Operating Expenses", "Cloud & Infra", "6100 AWS Compute",
                arrayOf("AWS", "Cloudflare"),
                arrayOf("AWS production Kubernetes cluster", "EC2 and RDS production compute", "Cloudflare Enterprise CDN and WAF"),
                850.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Cloud & Infra", "6110 Observability",
                arrayOf("Datadog", "Sentry", "Grafana Labs"),
                arrayOf("Datadog APM and log retention", "Sentry error tracking seats", "Grafana Cloud metrics tier"),
                420.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Software & SaaS", "6200 Developer Tools",
                arrayOf("GitHub", "JetBrains", "Linear"),
                arrayOf("GitHub Enterprise seat renewal", "JetBrains All Products Pack", "Linear workspace seats"),
                310.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Software & SaaS", "6210 CRM & Workplace",
                arrayOf("HubSpot", "Slack", "Notion"),
                arrayOf("HubSpot CRM quarterly license", "Slack Business+ workspace", "Notion enterprise knowledge base"),
                460.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Marketing Spend", "6300 Paid Acquisition",
                arrayOf("Google Ads", "LinkedIn Ads"),
                arrayOf("Google Ads B2B search campaign", "LinkedIn sponsored demand gen"),
                680.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Marketing Spend", "6310 Events & Brand",
                arrayOf("ExpoCenter", "Eventbrite", "Studio North"),
                arrayOf("Trade show booth sponsorship", "Customer summit venue and catering", "Brand design and product video"),
                740.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Payroll & Contractors", "6400 Salaries & Benefits",
                arrayOf("Payroll Run", "Deel"),
                arrayOf("Monthly engineering and GTM payroll", "Quarterly bonus and benefits accrual"),
                2100.0
            ),
            FinanceAccountSpec(
                "Operating Expenses", "Payroll & Contractors", "6410 External Advisory",
                arrayOf("TechConsult LLC", "UX Studio", "AuditPartners"),
                arrayOf("External architecture consulting", "UX research and design sprint", "Annual tax and audit advisory"),
                1150.0
            )
        )

        val entities = arrayOf("EU BV", "US Inc")
        val costTypes = if (isNl) arrayOf("Factuur", "Contract", "Salaris") else arrayOf("Invoice", "Contract", "Payroll")

        // 1. Write lookup hierarchy CSVs (org_hierarchy.csv & account_hierarchy.csv)
        val orgHierCsv = sourcesDir.resolve("org_hierarchy.csv")
        Files.newBufferedWriter(orgHierCsv, StandardCharsets.UTF_8).use { w ->
            w.write("division,department,team\n")
            for (o in orgSpecs) {
                w.write("${o.division},${o.department},${o.team}\n")
            }
        }
        val acctHierCsv = sourcesDir.resolve("account_hierarchy.csv")
        Files.newBufferedWriter(acctHierCsv, StandardCharsets.UTF_8).use { w ->
            w.write("account_group,account,gl_code\n")
            for (a in accountSpecs) {
                w.write("${a.group},${a.account},${a.glCode}\n")
            }
        }

        // 2. Write actuals.csv at leaf grain (posting_date = day, team, gl_code â€” NO month/department/account!)
        val rng = SplittableRandom(seed)
        val baseDate = LocalDate.of(2025, 1, 1)
        val dateStrings = Array(730) { baseDate.plusDays(it.toLong()).toString() }
        val monthStrings = Array(730) { dateStrings[it].substring(0, 7) }

        val actualSums = LinkedHashMap<String, Double>()
        val deptOwner = LinkedHashMap<String, String>()
        for (o in orgSpecs) deptOwner.putIfAbsent(o.department, o.owner)

        val sb = StringBuilder(256)
        Files.newBufferedWriter(actualsCsv, StandardCharsets.UTF_8).buffered(1024 * 1024).use { writer ->
            writer.write("tx_id,posting_date,team,gl_code,entity,vendor,cost_type,description,amount\n")
            for (i in 1L..rows) {
                val dayIdx = rng.nextInt(dateStrings.size)
                val dateStr = dateStrings[dayIdx]
                val monthStr = monthStrings[dayIdx]
                val org = orgSpecs[rng.nextInt(orgSpecs.size)]
                val acct = accountSpecs[rng.nextInt(accountSpecs.size)]
                val entity = entities[if (rng.nextInt(100) < 62) 0 else 1]
                val vendor = acct.vendors[rng.nextInt(acct.vendors.size)]
                val costType = if (acct.glCode.startsWith("6400")) costTypes[2] else costTypes[rng.nextInt(2)]
                val memo = "${acct.memos[rng.nextInt(acct.memos.size)]} (#${1000 + (i % 9000)})"
                val seasonMult = if (monthStr >= "2026-07") 1.08 else 1.0
                val amount = kotlin.math.round(acct.baseAmount * seasonMult * (0.45 + rng.nextDouble() * 1.15) * 100.0) / 100.0

                val bucketKey = "$monthStr|${org.department}|$entity|${acct.account}"
                actualSums[bucketKey] = (actualSums[bucketKey] ?: 0.0) + amount

                sb.setLength(0)
                sb.append("TX-").append(i).append(',')
                sb.append(dateStr).append(',')
                appendCsv(sb, org.team).append(',')
                appendCsv(sb, acct.glCode).append(',')
                appendCsv(sb, entity).append(',')
                appendCsv(sb, vendor).append(',')
                appendCsv(sb, costType).append(',')
                appendCsv(sb, memo).append(',')
                sb.append(String.format(Locale.US, "%.2f", amount)).append('\n')
                writer.write(sb.toString())

                logProgress(i, startNs)
            }
        }

        // 3. Write budget.csv at coarse monthly grain (month, department, account â€” NO day/team/gl_code!)
        val budgetCsv = sourcesDir.resolve("budget.csv")
        var budgetCount = 0L
        Files.newBufferedWriter(budgetCsv, StandardCharsets.UTF_8).use { writer ->
            writer.write("budget_id,month,department,account,entity,budget_version,owner,budget_amount\n")
            for ((key, actualTotal) in actualSums.entries.sortedBy { it.key }) {
                val parts = key.split('|')
                val monthStr = parts[0]
                val dept = parts[1]
                val entity = parts[2]
                val account = parts[3]
                val version = when {
                    monthStr < "2026-01" -> if (isNl) "Jaarplan 2025" else "FY25 Final"
                    monthStr < "2026-07" -> if (isNl) "Plan 2026 H1" else "FY26 H1 Plan"
                    else -> if (isNl) "Prognose 2026 H2" else "FY26 H2 Forecast"
                }
                val owner = deptOwner[dept] ?: "CFO"
                val varianceFactor = 0.90 + rng.nextDouble() * 0.22
                val budgetAmount = kotlin.math.round((actualTotal * varianceFactor) / 100.0) * 100.0
                budgetCount++

                sb.setLength(0)
                sb.append("BUD-").append(budgetCount).append(',')
                sb.append(monthStr).append(',')
                appendCsv(sb, dept).append(',')
                appendCsv(sb, account).append(',')
                appendCsv(sb, entity).append(',')
                appendCsv(sb, version).append(',')
                appendCsv(sb, owner).append(',')
                sb.append(String.format(Locale.US, "%.2f", budgetAmount)).append('\n')
                writer.write(sb.toString())
            }
        }
        println(
            String.format(
                Locale.US,
                "   Generated %,d monthly budget rows -> %s (+ org_hierarchy.csv, account_hierarchy.csv)",
                budgetCount, budgetCsv
            )
        )
    }

    internal fun buildFinanceHierarchiesYaml(): String = """
        hierarchies:
          # Automatic calendar rollup: dt_day -> dt_month -> dim_quarter -> dim_year + hier_period
          period:
            type: calendar
            levels:
              - { field: dim_year,    grain: year }
              - { field: dim_quarter, grain: quarter }
              - { field: dt_month,    grain: month }
              - { field: dt_day,      grain: day }
            path_field: hier_period

          # Organization hierarchy: dim_team (actuals) -> dim_department (budget) -> dim_division
          org:
            type: lookup
            file: "sources/org_hierarchy.csv"
            levels:
              - { field: dim_division,   column: division }
              - { field: dim_department, column: department }
              - { field: dim_team,       column: team }
            path_field: hier_org

          # Chart of accounts: dim_gl_code (actuals) -> dim_account (budget) -> dim_account_group
          account:
            type: lookup
            file: "sources/account_hierarchy.csv"
            levels:
              - { field: dim_account_group, column: account_group }
              - { field: dim_account,       column: account }
              - { field: dim_gl_code,       column: gl_code }
            path_field: hier_account
    """.trimIndent() + "\n"

    internal fun buildFinanceActualsFlowYaml(csvFileName: String = "actuals.csv"): String = """
        fact: actuals
        mode: replace_fact
        batch_size: 5000
        threads: 6
        csv:
          file: "sources/$csvFileName"
          delimiter: ","
          has_header: true
          charset: "UTF-8"
        mapping:
          id: "${'$'}{tx_id}"
          dt_day: "isoDate(posting_date, 'yyyy-MM-dd')"
          dim_team: "${'$'}{team}"
          dim_gl_code: "${'$'}{gl_code}"
          dim_entity: "${'$'}{entity}"
          dim_vendor: "${'$'}{vendor}"
          dim_cost_type: "${'$'}{cost_type}"
          txt_description: "${'$'}{description}"
          num_actual: "double(amount)"
    """.trimIndent() + "\n"

    internal fun buildFinanceBudgetFlowYaml(): String = """
        fact: budget
        mode: replace_fact
        batch_size: 5000
        threads: 4
        csv:
          file: "sources/budget.csv"
          delimiter: ","
          has_header: true
          charset: "UTF-8"
        mapping:
          id: "${'$'}{budget_id}"
          dt_month: "isoDate(month, 'yyyy-MM')"
          dim_department: "${'$'}{department}"
          dim_account: "${'$'}{account}"
          dim_entity: "${'$'}{entity}"
          dim_budget_version: "${'$'}{budget_version}"
          dim_owner: "${'$'}{owner}"
          num_budget: "double(budget_amount)"
    """.trimIndent() + "\n"

    private fun appendCsv(sb: StringBuilder, value: String): StringBuilder {
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0 || value.indexOf('\n') >= 0) {
            sb.append('"')
            for (ch in value) {
                if (ch == '"') sb.append("\"\"") else sb.append(ch)
            }
            sb.append('"')
        } else {
            sb.append(value)
        }
        return sb
    }

    private fun logProgress(i: Long, startNs: Long) {
        if (i % 1_000_000L == 0L) {
            val elapsed = (System.nanoTime() - startNs) / 1_000_000_000.0
            println(String.format(Locale.US, "   Generated %,d rows (%.1fs)", i, elapsed))
        }
    }

    private fun buildFlowYaml(industry: SyntheticIndustry, csvFileName: String): String = when (industry) {
        SyntheticIndustry.RETAIL -> """
            mode: swap
            batch_size: 5000
            threads: 6
            csv:
              file: "sources/$csvFileName"
              delimiter: ","
              has_header: true
              charset: "UTF-8"
            mapping:
              id: "${'$'}{order_id}"
              rollup_id: "${'$'}{product_id}"
              dim_brand: "${'$'}{brand}"
              dim_region: "${'$'}{region}"
              dim_channel: "${'$'}{channel}"
              dim_customer_id: "${'$'}{customer_id}"
              hier_category: "hierarchy(category, subcategory, segment)"
              txt_title: "${'$'}{product_name}"
              num_price: "double(unit_price)"
              int_qty: "long(quantity)"
              num_revenue: "double(unit_price) * long(quantity)"
              num_profit: "double(profit)"
              dt_order_date: "isoDate(order_date, 'yyyy-MM-dd')"
        """.trimIndent() + "\n"

        SyntheticIndustry.HELPDESK -> """
            mode: swap
            batch_size: 5000
            threads: 6
            csv:
              file: "sources/$csvFileName"
              delimiter: ","
              has_header: true
              charset: "UTF-8"
            mapping:
              id: "${'$'}{ticket_id}"
              rollup_id: "${'$'}{account_id}"
              hier_category: "hierarchy(category, subcategory)"
              dim_priority: "${'$'}{priority}"
              dim_status: "${'$'}{status}"
              dim_channel: "${'$'}{channel}"
              dim_team: "${'$'}{team}"
              dim_assignee: "${'$'}{assignee}"
              dim_sla_breached: "${'$'}{sla_breached}"
              txt_subject: "${'$'}{subject}"
              txt_description: "${'$'}{description}"
              num_first_response_hours: "double(first_response_hours)"
              num_resolution_hours: "double(resolution_hours)"
              num_csat: "double(csat_score)"
              dt_created_date: "isoDate(created_date, 'yyyy-MM-dd')"
        """.trimIndent() + "\n"

        SyntheticIndustry.WEBSITE -> """
            mode: swap
            batch_size: 5000
            threads: 6
            csv:
              file: "sources/$csvFileName"
              delimiter: ","
              has_header: true
              charset: "UTF-8"
            mapping:
              id: "${'$'}{session_id}"
              rollup_id: "${'$'}{visitor_id}"
              hier_source: "hierarchy(source_group, source, campaign)"
              hier_page: "hierarchy(landing_section, landing_page)"
              dim_source_group: "${'$'}{source_group}"
              dim_source: "${'$'}{source}"
              dim_medium: "${'$'}{medium}"
              dim_country: "${'$'}{country}"
              dim_device: "${'$'}{device}"
              dim_browser: "${'$'}{browser}"
              dim_bounced: "${'$'}{bounced}"
              txt_landing_page: "${'$'}{landing_page}"
              int_pageviews: "long(pageviews)"
              num_duration_sec: "double(duration_sec)"
              int_converted: "long(converted)"
              num_revenue: "double(revenue)"
              dt_visit_date: "isoDate(visit_date, 'yyyy-MM-dd')"
        """.trimIndent() + "\n"

        SyntheticIndustry.FINANCE -> buildFinanceActualsFlowYaml(csvFileName)
    }

    private fun buildDashboardYaml(industry: SyntheticIndustry, language: SyntheticLanguage): String {
        val nl = language == SyntheticLanguage.NL
        val langCode = language.cliName
        val currency = if (nl) "EUR" else "USD"

        return when (industry) {
            SyntheticIndustry.RETAIL -> if (nl) """
                id: sales_explorer
                title: Verkoopoverzicht
                description: Interactieve verkoopanalyse over bestellingen
                language: nl
                currency: EUR
                default_search:
                  fields: ["txt_title^3", "_text_"]
                  placeholder: "Zoek producten of merken (bijv. draadloos, espressomachine)..."
                default_rollup:
                  enabled: false
                  field: rollup_id
                  sort: "num_revenue desc"
                  label: "Groeperen op product (SKU)"
                kpis:
                  - { id: total_records, label: "Bestellingen", expr: "count()", format: integer }
                  - { id: total_revenue, label: "Totale omzet", expr: "sum(num_revenue)", format: currency }
                  - { id: avg_price,     label: "Gem. prijs",   expr: "avg(num_price)", format: currency }
                  - { id: unique_buyers, label: "Unieke klanten", expr: "distinct(dim_customer_id)", format: integer }
                  - { id: margin_pct,    label: "Brutomarge",   derived: "sum(num_profit) / sum(num_revenue)", format: percent }
                facets:
                  - { field: hier_category, label: "Categorie", type: hierarchy, limit: 20, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: dim_brand,     label: "Merk",      limit: 12, searchable: true, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: dim_region,    label: "Regio",     limit: 10, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: dim_channel,   label: "Kanaal",    limit: 10, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: num_price,     label: "Prijsklasse", type: range, start: 0, end: 2500, gap: 500, metric: "sum(num_revenue)" }
                  - { field: dt_order_date, label: "Besteldatum", type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS", metric: "sum(num_revenue)" }
                charts:
                  - id: monthly_rev
                    title: Maandelijkse omzet
                    type: line
                    facet: { field: dt_order_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: revenue, expr: "sum(num_revenue)", label: "Omzet", format: currency }
                  - id: top_brands
                    title: Top 10 merken op omzet
                    type: bar
                    facet: { field: dim_brand, type: terms, limit: 10, sort_by: "revenue desc" }
                    metrics:
                      - { id: revenue, expr: "sum(num_revenue)", label: "Omzet", format: currency }
                pivots:
                  - id: region_x_channel
                    title: Regio Ã— Kanaal
                    rows: { field: dim_region, label: "Regio", limit: 8 }
                    cols: { field: dim_channel, label: "Kanaal", limit: 4 }
                    metrics:
                      - { id: revenue, expr: "sum(num_revenue)", label: "Omzet", format: currency }
                      - { id: orders,  expr: "count()", label: "Bestellingen", format: integer }
                records_table:
                  page_size: 25
                  default_sort: "num_revenue desc"
                  columns:
                    - { field: txt_title,     label: "Product" }
                    - { field: dim_brand,     label: "Merk" }
                    - { field: dim_region,    label: "Regio" }
                    - { field: dim_channel,   label: "Kanaal" }
                    - { field: num_price,     label: "Prijs",  format: currency }
                    - { field: int_qty,       label: "Aantal", format: integer }
                    - { field: num_revenue,   label: "Omzet",  format: currency }
                    - { field: dt_order_date, label: "Datum",  format: date }
            """.trimIndent() + "\n" else """
                id: sales_explorer
                title: Retail Sales Explorer
                description: Guided navigation & real-time faceted analytics over retail orders
                language: en
                currency: USD
                default_search:
                  fields: ["txt_title^3", "_text_"]
                  placeholder: "Search products or brands (e.g. wireless, espresso)..."
                default_rollup:
                  enabled: false
                  field: rollup_id
                  sort: "num_revenue desc"
                  label: "Roll up by Product (SKU)"
                kpis:
                  - { id: total_records, label: "Orders",        expr: "count()", format: integer }
                  - { id: total_revenue, label: "Total Revenue", expr: "sum(num_revenue)", format: currency }
                  - { id: avg_price,     label: "Avg Price",     expr: "avg(num_price)", format: currency }
                  - { id: unique_buyers, label: "Unique Buyers", expr: "distinct(dim_customer_id)", format: integer }
                  - { id: margin_pct,    label: "Gross Margin",  derived: "sum(num_profit) / sum(num_revenue)", format: percent }
                facets:
                  - { field: hier_category, label: "Category",   type: hierarchy, limit: 20, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: dim_brand,     label: "Brand",      limit: 12, searchable: true, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: dim_region,    label: "Region",     limit: 10, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: dim_channel,   label: "Channel",    limit: 10, metric: "sum(num_revenue)", sort_by: metric_desc }
                  - { field: num_price,     label: "Price Band", type: range, start: 0, end: 2500, gap: 500, metric: "sum(num_revenue)" }
                  - { field: dt_order_date, label: "Order Date", type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS", metric: "sum(num_revenue)" }
                charts:
                  - id: monthly_rev
                    title: Monthly Revenue
                    type: line
                    facet: { field: dt_order_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: revenue, expr: "sum(num_revenue)", label: "Revenue", format: currency }
                  - id: top_brands
                    title: Top 10 Brands by Revenue
                    type: bar
                    facet: { field: dim_brand, type: terms, limit: 10, sort_by: "revenue desc" }
                    metrics:
                      - { id: revenue, expr: "sum(num_revenue)", label: "Revenue", format: currency }
                pivots:
                  - id: region_x_channel
                    title: Region Ã— Channel
                    rows: { field: dim_region, label: "Region", limit: 8 }
                    cols: { field: dim_channel, label: "Channel", limit: 4 }
                    metrics:
                      - { id: revenue, expr: "sum(num_revenue)", label: "Revenue", format: currency }
                      - { id: orders,  expr: "count()", label: "Orders", format: integer }
                records_table:
                  page_size: 25
                  default_sort: "num_revenue desc"
                  columns:
                    - { field: txt_title,     label: "Product" }
                    - { field: dim_brand,     label: "Brand" }
                    - { field: dim_region,    label: "Region" }
                    - { field: dim_channel,   label: "Channel" }
                    - { field: num_price,     label: "Price",   format: currency }
                    - { field: int_qty,       label: "Qty",     format: integer }
                    - { field: num_revenue,   label: "Revenue", format: currency }
                    - { field: dt_order_date, label: "Date",    format: date }
            """.trimIndent() + "\n"

            SyntheticIndustry.HELPDESK -> if (nl) """
                id: helpdesk_explorer
                title: Supporttickets & Doorlooptijden
                description: Zoek en analyseer supporttickets, oplostijden en SLA-prestaties
                language: $langCode
                currency: $currency
                default_search:
                  fields: ["txt_subject^3", "txt_description^2", "_text_"]
                  placeholder: "Zoek in onderwerp en melding (bijv. SSO, factuur, VPN, 2FA)..."
                curation:
                  synonyms:
                    2fa: "tweefactorauthenticatie"
                    traag: "laadtijd"
                    factuur: "BTW"
                default_rollup:
                  enabled: false
                  field: rollup_id
                  sort: "num_resolution_hours desc"
                  label: "Groeperen op klantaccount"
                kpis:
                  - { id: total_tickets,   label: "Tickets",            expr: "count()", format: integer }
                  - { id: avg_resolution,  label: "Gem. oplostijd (u)", expr: "avg(num_resolution_hours)", format: number }
                  - { id: p95_resolution,  label: "P95 oplostijd (u)",  expr: "percentile(num_resolution_hours, 95)", format: number }
                  - { id: avg_response,    label: "Eerste reactie (u)", expr: "avg(num_first_response_hours)", format: number }
                  - { id: unique_accounts, label: "Unieke accounts",    expr: "distinct(rollup_id)", format: integer }
                  - { id: avg_csat,        label: "Gem. CSAT",          expr: "avg(num_csat)", format: number }
                facets:
                  - { field: hier_category,        label: "Categorie",        type: hierarchy, limit: 20, metric: "avg(num_resolution_hours)", metric_format: number, sort_by: count_desc }
                  - { field: dim_priority,         label: "Prioriteit",       limit: 10, metric: "avg(num_resolution_hours)", metric_format: number, sort_by: count_desc }
                  - { field: dim_status,           label: "Status",           limit: 10 }
                  - { field: dim_team,             label: "Team",             limit: 10, metric: "avg(num_resolution_hours)", metric_format: number, sort_by: count_desc }
                  - { field: dim_channel,          label: "Kanaal",           limit: 10 }
                  - { field: dim_sla_breached,     label: "SLA overschreden", limit: 5 }
                  - { field: num_resolution_hours, label: "Oplostijd (u)",    type: range, format: number, start: 0, end: 120, gap: 24 }
                  - { field: dt_created_date,      label: "Aangemaakt op",    type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS" }
                charts:
                  - id: monthly_tickets
                    title: Maandelijkse tickets & gem. oplostijd (u)
                    type: line
                    facet: { field: dt_created_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: tickets, label: "Tickets", expr: "count()", format: integer }
                      - { id: avg_hrs, label: "Gem. uren", expr: "avg(num_resolution_hours)", format: number, yAxisIndex: 1 }
                  - id: by_priority
                    title: Gem. oplostijd (u) per prioriteit
                    type: bar
                    facet: { field: dim_priority, type: terms, limit: 6, sort_by: "avg_hrs desc" }
                    metrics:
                      - { id: avg_hrs, label: "Gem. uren", expr: "avg(num_resolution_hours)", format: number }
                  - type: newline
                  - id: monthly_by_channel
                    title: Tickets per maand naar kanaal
                    type: stacked_bar
                    facet: { field: dt_created_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    stack_by: { field: dim_channel, limit: 5 }
                    metrics:
                      - { id: tickets, label: "Tickets", expr: "count()", format: integer }
                pivots:
                  - id: team_x_priority
                    title: Team Ã— Prioriteit
                    rows: { field: dim_team, label: "Team", limit: 8 }
                    cols: { field: dim_priority, label: "Prioriteit", limit: 4 }
                    metrics:
                      - { id: avg_hrs, label: "Gem. uren", expr: "avg(num_resolution_hours)", format: number }
                      - { id: tickets, label: "Tickets",   expr: "count()", format: integer }
                      - { id: p95_hrs, label: "P95 uren",  expr: "percentile(num_resolution_hours, 95)", format: number }
                records_table:
                  page_size: 25
                  default_sort: "num_resolution_hours desc"
                  columns:
                    - { field: id,                   label: "Ticket" }
                    - { field: txt_subject,          label: "Onderwerp" }
                    - { field: dim_priority,         label: "Prioriteit" }
                    - { field: dim_team,             label: "Team" }
                    - { field: dim_status,           label: "Status" }
                    - { field: num_resolution_hours, label: "Oplostijd (u)", format: number }
                    - { field: dim_sla_breached,     label: "SLA" }
                    - { field: dt_created_date,      label: "Datum", format: date }
            """.trimIndent() + "\n" else """
                id: helpdesk_explorer
                title: Support Tickets & Resolution Times
                description: Full-text search and resolution-time analytics over helpdesk tickets
                language: $langCode
                currency: $currency
                default_search:
                  fields: ["txt_subject^3", "txt_description^2", "_text_"]
                  placeholder: "Search ticket subjects & descriptions (e.g. SSO, invoice, VPN, 2FA)..."
                curation:
                  synonyms:
                    2fa: "two-factor"
                    login: "sign in"
                    slow: "timeout"
                default_rollup:
                  enabled: false
                  field: rollup_id
                  sort: "num_resolution_hours desc"
                  label: "Roll up by Account"
                kpis:
                  - { id: total_tickets,   label: "Tickets",             expr: "count()", format: integer }
                  - { id: avg_resolution,  label: "Avg Resolution (h)",  expr: "avg(num_resolution_hours)", format: number }
                  - { id: p95_resolution,  label: "P95 Resolution (h)",  expr: "percentile(num_resolution_hours, 95)", format: number }
                  - { id: avg_response,    label: "First Response (h)",  expr: "avg(num_first_response_hours)", format: number }
                  - { id: unique_accounts, label: "Unique Accounts",     expr: "distinct(rollup_id)", format: integer }
                  - { id: avg_csat,        label: "Avg CSAT",            expr: "avg(num_csat)", format: number }
                facets:
                  - { field: hier_category,        label: "Category",        type: hierarchy, limit: 20, metric: "avg(num_resolution_hours)", metric_format: number, sort_by: count_desc }
                  - { field: dim_priority,         label: "Priority",        limit: 10, metric: "avg(num_resolution_hours)", metric_format: number, sort_by: count_desc }
                  - { field: dim_status,           label: "Status",          limit: 10 }
                  - { field: dim_team,             label: "Team",            limit: 10, metric: "avg(num_resolution_hours)", metric_format: number, sort_by: count_desc }
                  - { field: dim_channel,          label: "Channel",         limit: 10 }
                  - { field: dim_sla_breached,     label: "SLA Breached",    limit: 5 }
                  - { field: num_resolution_hours, label: "Resolution (h)",  type: range, format: number, start: 0, end: 120, gap: 24 }
                  - { field: dt_created_date,      label: "Created Date",    type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS" }
                charts:
                  - id: monthly_tickets
                    title: Monthly Tickets & Avg Resolution (h)
                    type: line
                    facet: { field: dt_created_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: tickets, label: "Tickets", expr: "count()", format: integer }
                      - { id: avg_hrs, label: "Avg Hours", expr: "avg(num_resolution_hours)", format: number, yAxisIndex: 1 }
                  - id: by_priority
                    title: Avg Resolution Hours by Priority
                    type: bar
                    facet: { field: dim_priority, type: terms, limit: 6, sort_by: "avg_hrs desc" }
                    metrics:
                      - { id: avg_hrs, label: "Avg Hours", expr: "avg(num_resolution_hours)", format: number }
                  - type: newline
                  - id: monthly_by_channel
                    title: Monthly Tickets Stacked by Channel
                    type: stacked_bar
                    facet: { field: dt_created_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    stack_by: { field: dim_channel, limit: 5 }
                    metrics:
                      - { id: tickets, label: "Tickets", expr: "count()", format: integer }
                pivots:
                  - id: team_x_priority
                    title: Team Ã— Priority
                    rows: { field: dim_team, label: "Team", limit: 8 }
                    cols: { field: dim_priority, label: "Priority", limit: 4 }
                    metrics:
                      - { id: avg_hrs, label: "Avg Hours", expr: "avg(num_resolution_hours)", format: number }
                      - { id: tickets, label: "Tickets",   expr: "count()", format: integer }
                      - { id: p95_hrs, label: "P95 Hours", expr: "percentile(num_resolution_hours, 95)", format: number }
                records_table:
                  page_size: 25
                  default_sort: "num_resolution_hours desc"
                  columns:
                    - { field: id,                   label: "Ticket" }
                    - { field: txt_subject,          label: "Subject" }
                    - { field: dim_priority,         label: "Priority" }
                    - { field: dim_team,             label: "Team" }
                    - { field: dim_status,           label: "Status" }
                    - { field: num_resolution_hours, label: "Resolution (h)", format: number }
                    - { field: dim_sla_breached,     label: "SLA Breached" }
                    - { field: dt_created_date,      label: "Date", format: date }
            """.trimIndent() + "\n"

            SyntheticIndustry.WEBSITE -> if (nl) """
                id: website_traffic
                title: Websiteverkeer & Verkeersbronnen
                description: Analyseer sessies, verkeersbronnen, landingspagina's en conversies
                language: $langCode
                currency: $currency
                default_search:
                  fields: ["txt_landing_page^2", "_text_"]
                  placeholder: "Zoek landingspagina's, bronnen of campagnes (bijv. blog, docs, Google)..."
                default_rollup:
                  enabled: false
                  field: rollup_id
                  sort: "int_pageviews desc"
                  label: "Groeperen op bezoeker"
                kpis:
                  - { id: sessions,        label: "Sessies",           expr: "count()", format: integer }
                  - { id: unique_visitors, label: "Unieke bezoekers",  expr: "distinct(rollup_id)", format: integer }
                  - { id: pageviews,       label: "Paginaweergaven",   expr: "sum(int_pageviews)", format: integer }
                  - { id: avg_duration,    label: "Gem. duur (sec)",   expr: "avg(num_duration_sec)", format: number }
                  - { id: conversions,     label: "Conversies",        expr: "sum(int_converted)", format: integer }
                  - { id: revenue,         label: "Omzet",             expr: "sum(num_revenue)", format: currency }
                facets:
                  - { field: hier_source,  label: "Verkeersbron",     type: hierarchy, limit: 20, metric: "sum(int_pageviews)", metric_format: integer, sort_by: count_desc }
                  - { field: hier_page,    label: "Landingspagina",   type: hierarchy, limit: 20, metric: "sum(int_pageviews)", metric_format: integer, sort_by: count_desc }
                  - { field: dim_medium,   label: "Medium",           limit: 10 }
                  - { field: dim_device,   label: "Apparaat",         limit: 6 }
                  - { field: dim_country,  label: "Land",             limit: 12, searchable: true }
                  - { field: dim_browser,  label: "Browser",          limit: 6 }
                  - { field: dim_bounced,  label: "Bounce",           limit: 4 }
                  - { field: dt_visit_date, label: "Bezoekdatum",     type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS" }
                charts:
                  - id: monthly_traffic
                    title: Maandelijkse sessies & paginaweergaven
                    type: line
                    facet: { field: dt_visit_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: sessions,  label: "Sessies",         expr: "count()", format: integer }
                      - { id: pageviews, label: "Paginaweergaven", expr: "sum(int_pageviews)", format: integer, yAxisIndex: 1 }
                  - id: by_source
                    title: Sessies per bron
                    type: horizontal_bar
                    facet: { field: dim_source, type: terms, limit: 10, sort_by: "count desc" }
                    metrics:
                      - { id: sessions, label: "Sessies", expr: "count()", format: integer }
                  - type: newline
                  - id: monthly_by_group
                    title: Maandelijks verkeer naar kanaalgroep
                    type: stacked_area
                    facet: { field: dt_visit_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    stack_by: { field: dim_source_group, limit: 6 }
                    metrics:
                      - { id: sessions, label: "Sessies", expr: "count()", format: integer }
                pivots:
                  - id: source_x_device
                    title: Kanaalgroep Ã— Apparaat
                    rows: { field: dim_source_group, label: "Kanaalgroep", limit: 8 }
                    cols: { field: dim_device, label: "Apparaat", limit: 4 }
                    metrics:
                      - { id: sessions,  label: "Sessies",         expr: "count()", format: integer }
                      - { id: pageviews, label: "Paginaweergaven", expr: "sum(int_pageviews)", format: integer }
                      - { id: avg_dur,   label: "Gem. duur (s)",   expr: "avg(num_duration_sec)", format: number }
                records_table:
                  page_size: 25
                  default_sort: "int_pageviews desc"
                  columns:
                    - { field: id,               label: "Sessie" }
                    - { field: dim_source,       label: "Bron" }
                    - { field: dim_medium,       label: "Medium" }
                    - { field: txt_landing_page, label: "Landingspagina" }
                    - { field: dim_device,       label: "Apparaat" }
                    - { field: dim_country,      label: "Land" }
                    - { field: int_pageviews,    label: "Weergaven", format: integer }
                    - { field: num_duration_sec, label: "Duur (s)",  format: number }
                    - { field: dt_visit_date,    label: "Datum",     format: date }
            """.trimIndent() + "\n" else """
                id: website_traffic
                title: Website Traffic & Acquisition Sources
                description: Explore sessions, traffic sources, landing pages, and conversions
                language: $langCode
                currency: $currency
                default_search:
                  fields: ["txt_landing_page^2", "_text_"]
                  placeholder: "Search landing pages, sources, or campaigns (e.g. blog, docs, Google)..."
                default_rollup:
                  enabled: false
                  field: rollup_id
                  sort: "int_pageviews desc"
                  label: "Roll up by Visitor"
                kpis:
                  - { id: sessions,        label: "Sessions",          expr: "count()", format: integer }
                  - { id: unique_visitors, label: "Unique Visitors",   expr: "distinct(rollup_id)", format: integer }
                  - { id: pageviews,       label: "Pageviews",         expr: "sum(int_pageviews)", format: integer }
                  - { id: avg_duration,    label: "Avg Duration (s)",  expr: "avg(num_duration_sec)", format: number }
                  - { id: conversions,     label: "Conversions",       expr: "sum(int_converted)", format: integer }
                  - { id: revenue,         label: "Revenue",           expr: "sum(num_revenue)", format: currency }
                facets:
                  - { field: hier_source,  label: "Traffic Source",   type: hierarchy, limit: 20, metric: "sum(int_pageviews)", metric_format: integer, sort_by: count_desc }
                  - { field: hier_page,    label: "Landing Page",     type: hierarchy, limit: 20, metric: "sum(int_pageviews)", metric_format: integer, sort_by: count_desc }
                  - { field: dim_medium,   label: "Medium",           limit: 10 }
                  - { field: dim_device,   label: "Device",           limit: 6 }
                  - { field: dim_country,  label: "Country",          limit: 12, searchable: true }
                  - { field: dim_browser,  label: "Browser",          limit: 6 }
                  - { field: dim_bounced,  label: "Bounced",          limit: 4 }
                  - { field: dt_visit_date, label: "Visit Date",      type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS" }
                charts:
                  - id: monthly_traffic
                    title: Monthly Sessions & Pageviews
                    type: line
                    facet: { field: dt_visit_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: sessions,  label: "Sessions",  expr: "count()", format: integer }
                      - { id: pageviews, label: "Pageviews", expr: "sum(int_pageviews)", format: integer, yAxisIndex: 1 }
                  - id: by_source
                    title: Sessions by Source
                    type: horizontal_bar
                    facet: { field: dim_source, type: terms, limit: 10, sort_by: "count desc" }
                    metrics:
                      - { id: sessions, label: "Sessions", expr: "count()", format: integer }
                  - type: newline
                  - id: monthly_by_group
                    title: Monthly Traffic by Source Group
                    type: stacked_area
                    facet: { field: dt_visit_date, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    stack_by: { field: dim_source_group, limit: 6 }
                    metrics:
                      - { id: sessions, label: "Sessions", expr: "count()", format: integer }
                pivots:
                  - id: source_x_device
                    title: Source Group Ã— Device
                    rows: { field: dim_source_group, label: "Source Group", limit: 8 }
                    cols: { field: dim_device, label: "Device", limit: 4 }
                    metrics:
                      - { id: sessions,  label: "Sessions",         expr: "count()", format: integer }
                      - { id: pageviews, label: "Pageviews",        expr: "sum(int_pageviews)", format: integer }
                      - { id: avg_dur,   label: "Avg Duration (s)", expr: "avg(num_duration_sec)", format: number }
                records_table:
                  page_size: 25
                  default_sort: "int_pageviews desc"
                  columns:
                    - { field: id,               label: "Session" }
                    - { field: dim_source,       label: "Source" }
                    - { field: dim_medium,       label: "Medium" }
                    - { field: txt_landing_page, label: "Landing Page" }
                    - { field: dim_device,       label: "Device" }
                    - { field: dim_country,      label: "Country" }
                    - { field: int_pageviews,    label: "Pageviews",    format: integer }
                    - { field: num_duration_sec, label: "Duration (s)", format: number }
                    - { field: dt_visit_date,    label: "Date",         format: date }
            """.trimIndent() + "\n"

            SyntheticIndustry.FINANCE -> if (nl) """
                id: actuals_vs_budget
                title: Realisatie vs. Budget (Financien)
                description: Vergelijk dagelijkse boekingen op team- en grootboekniveau met maandbudgetten op afdelingsniveau
                language: $langCode
                currency: EUR
                default_search:
                  fields: ["txt_description^3", "_text_"]
                  placeholder:
                    en: "Search invoices, vendors, or teams (e.g. AWS, Datadog, HubSpot)..."
                    nl: "Zoek facturen, leveranciers of teams (bijv. AWS, Datadog, HubSpot)..."
                kpis:
                  - { id: actuals,      label: "Realisatie",     expr: "sum(num_actual)", format: currency }
                  - { id: budget,       label: "Budget",         expr: "sum(num_budget)", format: currency }
                  - { id: variance,     label: "Afwijking",      derived: "sum(num_actual) - sum(num_budget)", format: currency }
                  - { id: utilization,  label: "Benutting",      derived: "sum(num_actual) / sum(num_budget)", format: percent }
                  - { id: tx_count,     label: "Boekingen",      expr: "count(num_actual)", format: integer }
                  - { id: budget_lines, label: "Budgetregels",   expr: "count(num_budget)", format: integer }
                facets:
                  - { field: dim_fact_type,      label: "Databron",        limit: 5 }
                  - { field: hier_period,        label: "Periode",         type: hierarchy, limit: 24, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: hier_org,           label: "Organisatie",     type: hierarchy, limit: 20, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: hier_account,       label: "Grootboek",       type: hierarchy, limit: 20, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: dim_entity,         label: "Entiteit",        limit: 6, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: dim_vendor,         label: "Leverancier",     limit: 12, searchable: true, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: dim_budget_version, label: "Budgetversie",    limit: 6, metric: "sum(num_budget)", sort_by: metric_desc }
                  - { field: dt_day,             label: "Boekingsdatum",   type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS", metric: "sum(num_actual)" }
                charts:
                  - id: monthly_actuals_vs_budget
                    title: Maandelijkse realisatie vs. budget
                    type: bar
                    facet: { field: dt_month, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: actuals, label: "Realisatie", expr: "sum(num_actual)", format: currency }
                      - { id: budget,  label: "Budget",     expr: "sum(num_budget)", format: currency }
                  - id: dept_actuals_vs_budget
                    title: Realisatie vs. budget per afdeling
                    type: bar
                    facet: { field: dim_department, type: terms, limit: 10, sort_by: "actuals desc" }
                    metrics:
                      - { id: actuals, label: "Realisatie", expr: "sum(num_actual)", format: currency }
                      - { id: budget,  label: "Budget",     expr: "sum(num_budget)", format: currency }
                pivots:
                  - id: dept_x_entity
                    title: Afdeling Ã— Entiteit
                    rows: { field: dim_department, label: "Afdeling", limit: 10 }
                    cols: { field: dim_entity, label: "Entiteit", limit: 6 }
                    metrics:
                      - { id: actuals,  label: "Realisatie", expr: "sum(num_actual)",   format: currency }
                      - { id: budget,   label: "Budget",     expr: "sum(num_budget)",   format: currency }
                      - { id: tx_count, label: "Boekingen",  expr: "count(num_actual)", format: integer }
                records_table:
                  page_size: 25
                  default_sort: "dt_month desc"
                  columns:
                    - { field: dim_fact_type,      label: "Bron" }
                    - { field: dt_month,           label: "Maand",        format: date }
                    - { field: dt_day,             label: "Dag",          format: date }
                    - { field: dim_department,     label: "Afdeling" }
                    - { field: dim_team,           label: "Team" }
                    - { field: dim_account,        label: "Rekening" }
                    - { field: dim_vendor,         label: "Leverancier" }
                    - { field: txt_description,    label: "Omschrijving" }
                    - { field: num_actual,         label: "Realisatie",   format: currency }
                    - { field: num_budget,         label: "Budget",       format: currency }
            """.trimIndent() + "\n" else """
                id: actuals_vs_budget
                title: Financial Actuals vs. Monthly Budget
                description: Compare daily team & GL ledger actuals against monthly department budgets
                language: $langCode
                currency: EUR
                default_search:
                  fields: ["txt_description^3", "_text_"]
                  placeholder:
                    en: "Search invoices, vendors, or teams (e.g. AWS, Datadog, HubSpot)..."
                    nl: "Zoek facturen, leveranciers of teams (bijv. AWS, Datadog, HubSpot)..."
                kpis:
                  - { id: actuals,      label: "Actuals",      expr: "sum(num_actual)", format: currency }
                  - { id: budget,       label: "Budget",       expr: "sum(num_budget)", format: currency }
                  - { id: variance,     label: "Variance",     derived: "sum(num_actual) - sum(num_budget)", format: currency }
                  - { id: utilization,  label: "Utilization",  derived: "sum(num_actual) / sum(num_budget)", format: percent }
                  - { id: tx_count,     label: "Transactions", expr: "count(num_actual)", format: integer }
                  - { id: budget_lines, label: "Budget Lines", expr: "count(num_budget)", format: integer }
                facets:
                  - { field: dim_fact_type,      label: "Fact Source",    limit: 5 }
                  - { field: hier_period,        label: "Period",         type: hierarchy, limit: 24, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: hier_org,           label: "Organization",   type: hierarchy, limit: 20, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: hier_account,       label: "Account",        type: hierarchy, limit: 20, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: dim_entity,         label: "Entity",         limit: 6, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: dim_vendor,         label: "Vendor",         limit: 12, searchable: true, metric: "sum(num_actual)", sort_by: metric_desc }
                  - { field: dim_budget_version, label: "Budget Version", limit: 6, metric: "sum(num_budget)", sort_by: metric_desc }
                  - { field: dt_day,             label: "Posting Day",    type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+6MONTHS", metric: "sum(num_actual)" }
                charts:
                  - id: monthly_actuals_vs_budget
                    title: Monthly Actuals vs. Budget
                    type: bar
                    facet: { field: dt_month, type: date_range, start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" }
                    metrics:
                      - { id: actuals, label: "Actuals", expr: "sum(num_actual)", format: currency }
                      - { id: budget,  label: "Budget",  expr: "sum(num_budget)", format: currency }
                  - id: dept_actuals_vs_budget
                    title: Actuals vs. Budget by Department
                    type: bar
                    facet: { field: dim_department, type: terms, limit: 10, sort_by: "actuals desc" }
                    metrics:
                      - { id: actuals, label: "Actuals", expr: "sum(num_actual)", format: currency }
                      - { id: budget,  label: "Budget",  expr: "sum(num_budget)", format: currency }
                pivots:
                  - id: dept_x_entity
                    title: Department Ã— Entity
                    rows: { field: dim_department, label: "Department", limit: 10 }
                    cols: { field: dim_entity, label: "Entity", limit: 6 }
                    metrics:
                      - { id: actuals,  label: "Actuals",      expr: "sum(num_actual)",   format: currency }
                      - { id: budget,   label: "Budget",       expr: "sum(num_budget)",   format: currency }
                      - { id: tx_count, label: "Transactions", expr: "count(num_actual)", format: integer }
                records_table:
                  page_size: 25
                  default_sort: "dt_month desc"
                  columns:
                    - { field: dim_fact_type,      label: "Source" }
                    - { field: dt_month,           label: "Month",       format: date }
                    - { field: dt_day,             label: "Day",         format: date }
                    - { field: dim_department,     label: "Department" }
                    - { field: dim_team,           label: "Team" }
                    - { field: dim_account,        label: "Account" }
                    - { field: dim_vendor,         label: "Vendor" }
                    - { field: txt_description,    label: "Description" }
                    - { field: num_actual,         label: "Actual",      format: currency }
                    - { field: num_budget,         label: "Budget",      format: currency }
            """.trimIndent() + "\n"
        }
    }
}
