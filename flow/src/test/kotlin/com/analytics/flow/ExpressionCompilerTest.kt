package com.analytics.flow

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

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
        "tags" to 8
    )

    private val row = arrayOf(
        "ORD-1", "Sony", "Electronics", "Audio", "Headphones", "199.50", "3", "2026-04-15", "wireless; anc ; bluetooth"
    )

    @Test
    fun `compiles column reference and arithmetic`() {
        val idFn = ExpressionCompiler.compile("\${order_id}", header)
        val revFn = ExpressionCompiler.compile("double(price) * long(qty)", header)
        assertEquals("ORD-1", idFn(row))
        assertEquals(598.5, revFn(row))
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
}
