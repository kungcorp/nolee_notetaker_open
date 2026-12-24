package ai.nolee.notetaker.audio

import ai.nolee.notetaker.recording.WavFile
import io.github.jaredmdobson.concentus.OpusDecoder
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Commit an entire closed recording before releasing any raw segment. */
object LocalArchive {
    fun save(pending: File, archive: File) {
        check(!File(pending, ".active").exists())
        archive.mkdirs()
        val originals = pending.listFiles { f -> f.extension == "wav" }.orEmpty()
        for (wav in originals) {
            if (wav.length() <= 44L) continue
            val target = File(archive, wav.nameWithoutExtension + ".opus")
            val duration = File(archive, wav.nameWithoutExtension + ".duration")
            duration.writeText(((wav.length() - 44) / 32).toString())
            if (target.exists()) continue
            val temp = File(archive, target.name + ".part")
            OpusArchiveEncoder.encode(wav, temp)
            check(temp.renameTo(target)) { "Cannot commit audio" }
        }
        require(archive.listFiles().orEmpty().any { it.extension == "opus" }) { "No audio captured" }
        File(archive, ".ready").writeText("1")
        originals.forEach { it.delete() }
    }

    // The bundled muxer emits one mono, 20 ms packet per Ogg page.
    // Reconstruct provider input from the local archive only when processing is enabled.
    fun toWav(source: File, target: File) {
        val decoder = OpusDecoder(16000, 1)
        val pcm = ShortArray(320)
        val bytes = ByteBuffer.allocate(640).order(ByteOrder.LITTLE_ENDIAN)
        val wav = WavFile(target)
        try {
            DataInputStream(source.inputStream().buffered()).use { input ->
                var page = 0
                val header = ByteArray(27)
                var skip = 104
                var decoded = 0L
                while (true) {
                    input.readFully(header)
                    require(String(header, 0, 4, Charsets.US_ASCII) == "OggS")
                    val size = (0 until (header[26].toInt() and 255)).sumOf { input.readUnsignedByte() }
                    val packet = ByteArray(size)
                    input.readFully(packet)
                    if (page++ >= 2 && size > 0) {
                        val count = decoder.decode(packet, 0, size, pcm, 0, pcm.size, false)
                        require(count > skip)
                        bytes.clear()
                        val end = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getLong(6) / 3
                        val used = (end - decoded).coerceIn(skip.toLong(), count.toLong()).toInt()
                        for (i in skip until used) bytes.putShort(pcm[i])
                        decoded += count
                        wav.write(bytes.array(), bytes.position())
                        skip = 0
                    }
                    if (header[5].toInt() and 4 != 0) break
                }
            }
        } finally {
            wav.close()
        }
    }
}
