package com.facetdash.flow.demo

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.Locale
import java.util.SplittableRandom

internal object FinanceGenerator {

    private data class OrgSpec(val division: String, val department: String, val team: String, val owner: String)
    private data class AccountSpec(
        val group: String,
        val account: String,
        val glCode: String,
        val vendors: Array<String>,
        val memos: Array<String>,
        val baseAmount: Double
    )

    fun generate(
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
            OrgSpec("Technologie", "Engineering", "Platform", "Hoofd Engineering"),
            OrgSpec("Technologie", "Engineering", "Data & Zoeken", "Hoofd Engineering"),
            OrgSpec("Technologie", "Engineering", "Frontend", "Hoofd Engineering"),
            OrgSpec("Commercie", "Verkoop", "Enterprise Verkoop", "Hoofd Verkoop"),
            OrgSpec("Commercie", "Verkoop", "Mid-Market Verkoop", "Hoofd Verkoop"),
            OrgSpec("Commercie", "Marketing", "Performance Marketing", "Hoofd Marketing"),
            OrgSpec("Commercie", "Marketing", "Merk & Content", "Hoofd Marketing"),
            OrgSpec("Operatie", "Operatie", "Klantsucces", "Hoofd Operatie"),
            OrgSpec("Operatie", "Operatie", "Financien & HR", "CFO")
        ) else arrayOf(
            OrgSpec("Technology", "Engineering", "Platform", "VP Engineering"),
            OrgSpec("Technology", "Engineering", "Data & Search", "VP Engineering"),
            OrgSpec("Technology", "Engineering", "Frontend", "VP Engineering"),
            OrgSpec("Commercial", "Sales", "Enterprise Sales", "VP Sales"),
            OrgSpec("Commercial", "Sales", "Mid-Market Sales", "VP Sales"),
            OrgSpec("Commercial", "Marketing", "Performance Marketing", "VP Marketing"),
            OrgSpec("Commercial", "Marketing", "Brand & Content", "VP Marketing"),
            OrgSpec("Operations", "Operations", "Customer Success", "VP Operations"),
            OrgSpec("Operations", "Operations", "Finance & People", "CFO")
        )

        val accountSpecs = if (isNl) arrayOf(
            AccountSpec(
                "Bedrijfskosten", "Cloud & Infra", "6100 AWS Compute",
                arrayOf("AWS", "Cloudflare"),
                arrayOf("AWS productiecluster maandfactuur", "EC2 en RDS productiecapaciteit", "Cloudflare Enterprise CDN en WAF"),
                850.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Cloud & Infra", "6110 Observability",
                arrayOf("Datadog", "Sentry", "Grafana Labs"),
                arrayOf("Datadog APM en logretentie", "Sentry foutmonitoring licentie", "Grafana Cloud metingen"),
                420.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Software & SaaS", "6200 Ontwikkeltools",
                arrayOf("GitHub", "JetBrains", "Linear"),
                arrayOf("GitHub Enterprise seat-verlenging", "JetBrains All Products Pack", "Linear teamlicenties"),
                310.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Software & SaaS", "6210 CRM & Kantoor",
                arrayOf("HubSpot", "Slack", "Notion"),
                arrayOf("HubSpot CRM abonnement kwartaal", "Slack Business+ werkruimte", "Notion kennisbank licentie"),
                460.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Marketingcampagnes", "6300 Betaald Zoeken",
                arrayOf("Google Ads", "LinkedIn Ads"),
                arrayOf("Google Ads zoekcampagne B2B", "LinkedIn gesponsorde campagne"),
                680.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Marketingcampagnes", "6310 Evenementen",
                arrayOf("RAI Amsterdam", "Eventbrite", "Studio Noord"),
                arrayOf("Beursstand Data Expo Utrecht", "Klantdag catering en locatie", "Productvideo en ontwerp"),
                740.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Personeel & Extern", "6400 Salaris & Bonus",
                arrayOf("Salarisadministratie", "Deel"),
                arrayOf("Maandelijkse loonrun team", "Kwartaalbonus en pensioenafdracht"),
                2100.0
            ),
            AccountSpec(
                "Bedrijfskosten", "Personeel & Extern", "6410 Externe Inhuur",
                arrayOf("TechConsult BV", "UX Studio NL", "AuditPartners"),
                arrayOf("Externe architectuurbegeleiding", "UX-onderzoek en ontwerp", "Financiele controle en advies"),
                1150.0
            )
        ) else arrayOf(
            AccountSpec(
                "Operating Expenses", "Cloud & Infra", "6100 AWS Compute",
                arrayOf("AWS", "Cloudflare"),
                arrayOf("AWS production Kubernetes cluster", "EC2 and RDS production compute", "Cloudflare Enterprise CDN and WAF"),
                850.0
            ),
            AccountSpec(
                "Operating Expenses", "Cloud & Infra", "6110 Observability",
                arrayOf("Datadog", "Sentry", "Grafana Labs"),
                arrayOf("Datadog APM and log retention", "Sentry error tracking seats", "Grafana Cloud metrics tier"),
                420.0
            ),
            AccountSpec(
                "Operating Expenses", "Software & SaaS", "6200 Developer Tools",
                arrayOf("GitHub", "JetBrains", "Linear"),
                arrayOf("GitHub Enterprise seat renewal", "JetBrains All Products Pack", "Linear workspace seats"),
                310.0
            ),
            AccountSpec(
                "Operating Expenses", "Software & SaaS", "6210 CRM & Workplace",
                arrayOf("HubSpot", "Slack", "Notion"),
                arrayOf("HubSpot CRM quarterly license", "Slack Business+ workspace", "Notion enterprise knowledge base"),
                460.0
            ),
            AccountSpec(
                "Operating Expenses", "Marketing Spend", "6300 Paid Acquisition",
                arrayOf("Google Ads", "LinkedIn Ads"),
                arrayOf("Google Ads B2B search campaign", "LinkedIn sponsored demand gen"),
                680.0
            ),
            AccountSpec(
                "Operating Expenses", "Marketing Spend", "6310 Events & Brand",
                arrayOf("ExpoCenter", "Eventbrite", "Studio North"),
                arrayOf("Trade show booth sponsorship", "Customer summit venue and catering", "Brand design and product video"),
                740.0
            ),
            AccountSpec(
                "Operating Expenses", "Payroll & Contractors", "6400 Salaries & Benefits",
                arrayOf("Payroll Run", "Deel"),
                arrayOf("Monthly engineering and GTM payroll", "Quarterly bonus and benefits accrual"),
                2100.0
            ),
            AccountSpec(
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

        // 2. Write actuals.csv at leaf grain (posting_date = day, team, gl_code — NO month/department/account!)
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
                SyntheticDataGenerator.appendCsv(sb, org.team).append(',')
                SyntheticDataGenerator.appendCsv(sb, acct.glCode).append(',')
                SyntheticDataGenerator.appendCsv(sb, entity).append(',')
                SyntheticDataGenerator.appendCsv(sb, vendor).append(',')
                SyntheticDataGenerator.appendCsv(sb, costType).append(',')
                SyntheticDataGenerator.appendCsv(sb, memo).append(',')
                sb.append(String.format(Locale.US, "%.2f", amount)).append('\n')
                writer.write(sb.toString())

                SyntheticDataGenerator.logProgress(i, startNs)
            }
        }

        // 3. Write budget.csv at coarse monthly grain (month, department, account — NO day/team/gl_code!)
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
                SyntheticDataGenerator.appendCsv(sb, dept).append(',')
                SyntheticDataGenerator.appendCsv(sb, account).append(',')
                SyntheticDataGenerator.appendCsv(sb, entity).append(',')
                SyntheticDataGenerator.appendCsv(sb, version).append(',')
                SyntheticDataGenerator.appendCsv(sb, owner).append(',')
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
}
