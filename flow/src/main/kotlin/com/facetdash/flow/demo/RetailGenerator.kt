package com.facetdash.flow.demo

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.Locale
import java.util.SplittableRandom

internal object RetailGenerator {

    private val brands = arrayOf(
        "Sony", "Bose", "Apple", "Samsung", "LG", "Dell", "Lenovo", "Dyson",
        "Philips", "Nike", "Adidas", "Garmin", "Canon", "Nikon", "Asus", "Acer",
        "Logitech", "Anker", "Sonos", "Sennheiser", "Bosch", "KitchenAid", "Breville", "Ninja",
        "HP", "Microsoft", "Google", "JBL", "Beats", "Shure", "Razer", "Corsair",
        "Puma", "UnderArmour", "Fitbit", "Polar", "Fujifilm", "GoPro", "TP-Link", "Netgear"
    )

    private val taxonomyEn = arrayOf(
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

    private val taxonomyNl = arrayOf(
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

    private val adjectivesEn = arrayOf(
        "Pro", "Ultra", "Wireless", "Noise Cancelling", "Compact", "Studio",
        "Smart", "Ergonomic", "Series X", "Max", "Lite", "Edition 2026",
        "Carbon", "Precision", "Turbo", "Eco"
    )

    private val adjectivesNl = arrayOf(
        "Pro", "Ultra", "Draadloos", "Noise Cancelling", "Compact", "Studio",
        "Slim", "Ergonomisch", "Serie X", "Max", "Stil", "Editie 2026",
        "Carbon", "Precisie", "Turbo", "Duurzaam"
    )

    private val regionsEn = arrayOf(
        "North America", "Western Europe", "Northern Europe", "Southern Europe",
        "Asia Pacific", "Latin America", "Middle East", "Africa"
    )

    private val regionsNl = arrayOf(
        "Nederland", "België", "Duitsland", "Frankrijk",
        "Scandinavië", "Verenigd Koninkrijk", "Zuid-Europa", "Overig"
    )

    private val channelsEn = arrayOf("Online", "Retail Store", "Marketplace", "B2B Direct")
    private val channelsNl = arrayOf("Webshop", "Winkel", "Marktplaats", "Zakelijk (B2B)")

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

        val taxonomy = if (language == SyntheticLanguage.NL) taxonomyNl else taxonomyEn
        val adjectives = if (language == SyntheticLanguage.NL) adjectivesNl else adjectivesEn
        val regions = if (language == SyntheticLanguage.NL) regionsNl else regionsEn
        val channels = if (language == SyntheticLanguage.NL) channelsNl else channelsEn

        val skuCount = 25_000
        val skuBrandIdx = IntArray(skuCount) {
            if (rng.nextInt(100) < 55) rng.nextInt(10) else rng.nextInt(brands.size)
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
            val b = brands[skuBrandIdx[i]]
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
                val brand = brands[skuBrandIdx[sku]]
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

                SyntheticDataGenerator.logProgress(i, startNs)
            }
        }
    }
}
