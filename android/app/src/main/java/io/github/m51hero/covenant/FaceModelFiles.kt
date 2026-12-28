package io.github.m51hero.covenant

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Private, content-addressed files. No provider URI is retained after the picker returns. */
internal class FaceModelFiles(
    root: File,
    private val catalog: List<FaceModelArtifact> = FaceModelCatalog.all,
) {
    private val directory = File(root, "face-models")
    private fun file(artifact: FaceModelArtifact) = File(directory, artifact.sha256)
    fun hasPair() = catalog.all { file(it).isFile && file(it).length() == it.sizeBytes }
    fun open(artifact: FaceModelArtifact): InputStream = file(artifact).inputStream()

    fun install(sources: List<() -> InputStream>) = synchronized(installLock) {
        require(sources.size == catalog.size) { "face_model_pair_required" }
        check(directory.isDirectory || directory.mkdirs())
        val staged = mutableListOf<File>()
        try {
            val remaining = catalog.toMutableList()
            val verified = sources.map { source ->
                val temp = File.createTempFile("import-", ".tmp", directory).also(staged::add)
                val artifact = source().use { input ->
                    temp.outputStream().buffered().use { output -> FaceModelIntegrity.identify(input, remaining, output) }
                }
                remaining.remove(artifact)
                temp to file(artifact)
            }
            // Both streams passed. An interrupted move can only leave an incomplete pair or
            // identical pinned bytes. The loader always verifies both again before inference.
            for ((temp, target) in verified) {
                Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            }
        } finally {
            staged.forEach { it.delete() }
        }
    }

    private companion object { val installLock = Any() }
}
