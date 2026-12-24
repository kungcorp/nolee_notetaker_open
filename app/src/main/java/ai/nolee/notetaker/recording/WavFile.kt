package ai.nolee.notetaker.recording

import java.io.File
import java.io.RandomAccessFile

class WavFile(private val file: File, private val sampleRate: Int = 16_000) {
    private val out = RandomAccessFile(file, "rw")
    private var bytes = 0L
    init { out.setLength(0); out.write(ByteArray(44)) }
    fun write(data: ByteArray, count: Int = data.size) { out.write(data, 0, count); bytes += count }
    fun close(): File {
        out.seek(0)
        val dataSize = bytes.toInt()
        val byteRate = sampleRate * 2
        fun le16(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }
        fun le32(v: Int) { out.write(v and 255); out.write(v shr 8 and 255); out.write(v shr 16 and 255); out.write(v shr 24 and 255) }
        out.writeBytes("RIFF"); le32(36 + dataSize); out.writeBytes("WAVEfmt "); le32(16); le16(1); le16(1)
        le32(sampleRate); le32(byteRate); le16(2); le16(16); out.writeBytes("data"); le32(dataSize)
        out.close(); return file
    }
}
