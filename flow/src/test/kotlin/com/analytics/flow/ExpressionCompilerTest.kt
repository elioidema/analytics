package com.analytics.flow

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExpressionCompilerTest {

    private val header = mapOf(
        "order_id" to 0,
        "brand" to 1,
        "cat" to 2,
        "subcat" to 3,
        "seg" to 4,
        "price" to 5,
        "qty" to 6,
        "date" to 7,
        "tags" to 8,
        "discount" to 9,
        "active" to 10,
        "alt_brand" to 11
    )

    private val row = arrayOf(
        "ORD-1", "  Sony  ", "Electronics", "Audio", "Headphones",
        "199.50", "3", "2026-04-15", "wireless; anc ; bluetooth", "10.50", "yes", ""
    )

    @Test
    fun `compiles column reference and precedence-aware arithmetic`() {
        val idFn = ExpressionCompiler.compile("\${order_id}", header)
        val revFn = ExpressionCompiler.compile("double(price) * long(qty)", header)
        val netFn = ExpressionCompiler.compile("double(price) * long(qty) - double(discount)", header)
        val parenFn = ExpressionCompiler.compile("(double(price) - double(discount)) * long(qty)", header)

        assertEquals("ORD-1", idFn(row))
        assertEquals(598.5, revFn(row))
        assertEquals(588.0, netFn(row))
        assertEquals(567.0, parenFn(row))
    }

    @Test
    fun `compiles depth-prefixed hierarchy paths`() {
        val hierFn = ExpressionCompiler.compile("hierarchy(cat, subcat, seg)", header)
        assertEquals(
            listOf("0/Electronics", "1/Electronics/Audio", "2/Electronics/Audio/Headphones"),
            hierFn(row)
        )
    }

    @Test
    fun `compiles isoDate and split`() {
        val dateFn = ExpressionCompiler.compile("isoDate(date, 'yyyy-MM-dd')", header)
        val splitFn = ExpressionCompiler.compile("split(tags, ';')", header)
        assertEquals("2026-04-15T00:00:00Z", dateFn(row))
        assertEquals(listOf("wireless", "anc", "bluetooth"), splitFn(row))
    }

    @Test
    fun `compiles string, boolean, coalesce, round, and headerless index functions`() {
        assertEquals("sony", ExpressionCompiler.compile("lower(trim(brand))", header)(row))
        assertEquals("SONY", ExpressionCompiler.compile("upper(trim(brand))", header)(row))
        assertEquals("Sony-Audio", ExpressionCompiler.compile("concat(trim(brand), '-', subcat)", header)(row))
        assertEquals("Fallback", ExpressionCompiler.compile("coalesce(alt_brand, 'Fallback')", header)(row))
        assertEquals("Electronics > Audio", ExpressionCompiler.compile("replace('Electronics/Audio', '/', ' > ')", header)(row))
        assertEquals(true, ExpressionCompiler.compile("bool(active)", header)(row))
        assertEquals(66.5, ExpressionCompiler.compile("round(double(price) / long(qty), 2)", header)(row))
        assertEquals("ORD-1", ExpressionCompiler.compile("\${0}", emptyMap())(row))
    }

    @Test
    fun `compiles row filter predicates`() {
        val pass = ExpressionCompiler.compileFilter("long(qty) > 0 && double(price) >= 100", header)
        val fail = ExpressionCompiler.compileFilter("long(qty) > 5 || trim(brand) == 'Bose'", header)
        val neq = ExpressionCompiler.compileFilter("trim(brand) != 'Bose'", header)

        assertTrue(pass(row))
        assertFalse(fail(row))
        assertTrue(neq(row))
    }
}
