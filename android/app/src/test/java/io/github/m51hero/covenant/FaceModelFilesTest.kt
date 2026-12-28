package io.github.m51hero.covenant

import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FaceModelFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val small = "detector".toByteArray()
    private val large = ByteArray(32_777) { it.toByte() }
    private fun artifact(data: ByteArray) = FaceModelCatalog.YUNET.copy(
        sha256 = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) },
        sizeBytes = data.size.toLong(),
    )
    private val catalog = listOf(artifact(small), artifact(large))
    private fun storage() = FaceModelFiles(folder.root, catalog)
    private fun source(data: ByteArray) = { ByteArrayInputStream(data) }

    @Test fun acceptsEitherOrderAndReopensBothExactFiles() {
        for (pair in listOf(listOf(small, large), listOf(large, small))) {
            storage().install(pair.map(::source))
            val reopened = storage()
            assertTrue(reopened.hasPair())
            assertArrayEquals(small, reopened.open(catalog.first()).use { it.readBytes() })
            assertArrayEquals(large, reopened.open(catalog.last()).use { it.readBytes() })
        }
    }

    @Test fun rejectsMissingDuplicateModifiedAndTruncatedFilesWithoutLeavingPartialData() {
        for (bad in listOf(listOf(small), listOf(small, small), listOf(large, large),
            listOf(small, large.copyOf(large.size - 1)), listOf(large, small.reversedArray()))) {
            assertThrows(RuntimeException::class.java) { storage().install(bad.map(::source)) }
            assertFalse(storage().hasPair())
            assertTrue(folder.root.walk().none { it.isFile })
        }
    }

    @Test fun failedReplacementPreservesThePreviousPairAndCleansTemporaryFiles() {
        storage().install(listOf(source(small), source(large)))
        assertThrows(IOException::class.java) {
            storage().install(listOf(source(large), { throw IOException() }))
        }
        assertTrue(storage().hasPair())
        assertEquals(2, folder.root.walk().count { it.isFile })
        catalog.forEach { artifact -> storage().open(artifact).use { FaceModelIntegrity.verify(it, artifact).getOrThrow() } }
    }

    @Test fun stopsReadingImmediatelyAfterTheMaximumExpectedLength() {
        val input = ByteArrayInputStream(large)
        assertTrue(FaceModelIntegrity.verify(input, catalog.first()).isFailure)
        assertEquals(large.size - small.size - 1, input.available())
    }
}
