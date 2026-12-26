package com.aydinnasibli.phylla.core.social

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PinLabelsTest {
    @Test
    fun `names stand under their pins`() {
        assertEquals(listOf(80.0, 180.0), labelPlaces(listOf(100.0, 200.0), listOf(40.0, 40.0), 300.0, 10.0))
    }

    @Test
    fun `names stay on the line`() {
        assertEquals(listOf(0.0, 260.0), labelPlaces(listOf(5.0, 295.0), listOf(40.0, 40.0), 300.0, 10.0))
    }

    @Test
    fun `names that would touch move aside`() {
        assertEquals(listOf(80.0, 130.0), labelPlaces(listOf(100.0, 105.0), listOf(40.0, 40.0), 300.0, 10.0))
        assertEquals(listOf(210.0, 260.0), labelPlaces(listOf(295.0, 300.0), listOf(40.0, 40.0), 300.0, 10.0))
    }

    @Test
    fun `more names than fit`() {
        assertNull(labelPlaces(listOf(10.0, 20.0), listOf(60.0, 60.0), 100.0, 10.0))
        assertEquals(emptyList<Double>(), labelPlaces(emptyList(), emptyList(), 100.0, 10.0))
    }
}
