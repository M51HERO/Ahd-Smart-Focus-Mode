package io.github.m51hero.covenant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceEnrollmentTest {
    private fun sample(i: Int) = FloatArray(128).apply { this[i] = 3f }

    @Test
    fun onlyCompleteConsistentGalleryCanBeSaved() {
        val enrollment = FaceEnrollment()
        val first = sample(0)
        assertTrue(enrollment.add(first))
        first.fill(0f)
        assertFalse(enrollment.add(sample(1)))
        assertEquals(1, enrollment.count)
        repeat(10) { assertTrue(enrollment.add(sample(0))) }
        assertThrows(IllegalStateException::class.java) { enrollment.gallery() }
        assertTrue(enrollment.add(sample(0)))
        val gallery = enrollment.gallery()
        assertEquals(12, gallery.size)
        assertTrue(gallery.all { it[0] == 1f })
        assertThrows(IllegalStateException::class.java) { enrollment.add(sample(0)) }
        enrollment.clear()
        assertEquals(0, enrollment.count)
        assertTrue(gallery.all { it[0] == 0f })
        assertThrows(IllegalStateException::class.java) { enrollment.gallery() }
    }

    @Test
    fun samplesMustAgreeWithWholeGallery() {
        val enrollment = FaceEnrollment()
        assertTrue(enrollment.add(sample(0)))
        assertTrue(enrollment.add(sample(0).apply { this[1] = 2f }))
        assertFalse(enrollment.add(sample(0).apply { this[1] = -2f }))
        assertThrows(IllegalArgumentException::class.java) { enrollment.add(FloatArray(128)) }
        assertEquals(2, enrollment.count)
    }
}
