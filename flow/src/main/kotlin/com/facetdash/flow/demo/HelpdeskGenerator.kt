package com.facetdash.flow.demo

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.Locale
import java.util.SplittableRandom

internal object HelpdeskGenerator {

    private data class TicketTemplate(
        val category: String,
        val subcategory: String,
        val team: String,
        val subject: String,
        val description: String
    )

    private val templatesEn = arrayOf(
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

    private val templatesNl = arrayOf(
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

    private val prioritiesEn = arrayOf("Critical", "High", "Medium", "Low")
    private val prioritiesNl = arrayOf("Kritiek", "Hoog", "Normaal", "Laag")
    private val statusesEn = arrayOf("Resolved", "Closed", "In Progress", "Waiting on Customer", "Open")
    private val statusesNl = arrayOf("Opgelost", "Gesloten", "In behandeling", "Wacht op klant", "Open")
    private val channelsEn = arrayOf("Web Portal", "Email", "Live Chat", "Phone", "Slack")
    private val channelsNl = arrayOf("Klantportaal", "E-mail", "Livechat", "Telefoon", "Slack")
    private val agentsEn = arrayOf(
        "Emma Carter", "Liam Brooks", "Noah Patel", "Sofia Morales",
        "Lucas Meyer", "Maya Chen", "Oliver Grant", "Hannah Kim",
        "Ethan Reed", "Chloe Bennett", "Daniel Park", "Zoe Turner"
    )
    private val agentsNl = arrayOf(
        "Sanne de Vries", "Daan Bakker", "Lotte Jansen", "Bram Visser",
        "Eva Smit", "Sem Meijer", "Noor Mulder", "Milan de Boer",
        "Julia Bos", "Luuk Vos", "Tess Peters", "Timo Hendriks"
    )
    private val contextEn = arrayOf(
        "Affecting 12 users in the EU region.",
        "Reproduced on Chrome 131 and Edge.",
        "Customer escalated ahead of Friday release.",
        "Logs and HAR trace attached by reporter.",
        "Workaround temporarily applied; root fix needed.",
        "First noticed after last night's deployment."
    )
    private val contextNl = arrayOf(
        "Treft 12 gebruikers op de locatie Utrecht.",
        "Gereproduceerd in Chrome 131 en Edge.",
        "Klant heeft geescaleerd voor de release van vrijdag.",
        "Logbestanden en HAR-trace zijn meegestuurd.",
        "Tijdelijke workaround actief; structurele oplossing gewenst.",
        "Voor het eerst gemeld na de update van gisteravond."
    )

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

        val templates = if (language == SyntheticLanguage.NL) templatesNl else templatesEn
        val priorities = if (language == SyntheticLanguage.NL) prioritiesNl else prioritiesEn
        val statuses = if (language == SyntheticLanguage.NL) statusesNl else statusesEn
        val channels = if (language == SyntheticLanguage.NL) channelsNl else channelsEn
        val agents = if (language == SyntheticLanguage.NL) agentsNl else agentsEn
        val contexts = if (language == SyntheticLanguage.NL) contextNl else contextEn
        val yesVal = if (language == SyntheticLanguage.NL) "Ja" else "Yes"
        val noVal = if (language == SyntheticLanguage.NL) "Nee" else "No"

        val sb = StringBuilder(512)
        Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8).buffered(1024 * 1024).use { writer ->
            writer.write("ticket_id,account_id,category,subcategory,priority,status,channel,team,assignee,subject,description,first_response_hours,resolution_hours,csat_score,sla_breached,created_date\n")
            for (i in 1L..rows) {
                val tpl = templates[rng.nextInt(templates.size)]
                val pRoll = rng.nextInt(100)
                val pIdx = when {
                    pRoll < 8 -> 0
                    pRoll < 30 -> 1
                    pRoll < 78 -> 2
                    else -> 3
                }
                val sRoll = rng.nextInt(100)
                val status = when {
                    sRoll < 52 -> statuses[0]
                    sRoll < 78 -> statuses[1]
                    sRoll < 90 -> statuses[2]
                    sRoll < 96 -> statuses[3]
                    else -> statuses[4]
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
                SyntheticDataGenerator.appendCsv(sb, tpl.category).append(',')
                SyntheticDataGenerator.appendCsv(sb, tpl.subcategory).append(',')
                SyntheticDataGenerator.appendCsv(sb, priorities[pIdx]).append(',')
                SyntheticDataGenerator.appendCsv(sb, status).append(',')
                SyntheticDataGenerator.appendCsv(sb, channel).append(',')
                SyntheticDataGenerator.appendCsv(sb, tpl.team).append(',')
                SyntheticDataGenerator.appendCsv(sb, agent).append(',')
                SyntheticDataGenerator.appendCsv(sb, subject).append(',')
                SyntheticDataGenerator.appendCsv(sb, description).append(',')
                sb.append(String.format(Locale.US, "%.2f", firstResponse)).append(',')
                sb.append(String.format(Locale.US, "%.2f", resolutionHours)).append(',')
                sb.append(String.format(Locale.US, "%.1f", csat)).append(',')
                sb.append(if (breached) yesVal else noVal).append(',')
                sb.append(dateStr).append('\n')
                writer.write(sb.toString())

                SyntheticDataGenerator.logProgress(i, startNs)
            }
        }
    }
}
