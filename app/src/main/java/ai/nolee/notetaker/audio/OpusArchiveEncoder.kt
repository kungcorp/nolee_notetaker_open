package ai.nolee.notetaker.audio

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusEncoder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random

/** Pure-Java 16 kHz mono Opus encoder and minimal Ogg muxer for vendor ROMs without an encoder. */
object OpusArchiveEncoder {
    private const val SAMPLE_RATE=16_000
    private const val FRAME_SAMPLES=320 // 20 ms at 16 kHz
    private const val PRE_SKIP=312

    fun encode(wav:File,target:File):File{
        target.parentFile?.mkdirs()
        val encoder=OpusEncoder(SAMPLE_RATE,1,OpusApplication.OPUS_APPLICATION_VOIP).apply{bitrate=24_000;complexity=5}
        val input=wav.inputStream().buffered();val output=target.outputStream().buffered();val serial=Random.nextInt();var sequence=0;var granule=0L
        try{
            require(wav.length()>44 && input.skip(44)==44L) { "Invalid WAV" }
            output.write(page(opusHead(),serial,sequence++,0,2))
            output.write(page(opusTags(),serial,sequence++,0,0))
            val pcm = ShortArray(FRAME_SAMPLES)
            val packet = ByteArray(4000)
            // Flush the encoder delay and trim the final page to the source duration.
            var remaining = (wav.length() - 44) / 2
            val end = remaining * 3 + PRE_SKIP
            while (granule < end) {
                val count = minOf(remaining, FRAME_SAMPLES.toLong()).toInt()
                for (i in 0 until count) {
                    val lo = input.read()
                    val hi = input.read()
                    require(hi >= 0) { "Truncated WAV" }
                    pcm[i] = ((hi shl 8) or lo).toShort()
                }
                pcm.fill(0, count)
                remaining -= count
                val bytes = encoder.encode(pcm, 0, FRAME_SAMPLES, packet, 0, packet.size)
                require(bytes > 0)
                granule = minOf(granule + 960, end)
                output.write(page(packet.copyOf(bytes), serial, sequence++, granule, if (granule == end) 4 else 0))
            }
        }catch(error:Exception){target.delete();throw error}finally{input.close();output.close()}
        require(target.length()>0){"Opus encoder produced an empty archive"};return target
    }

    private fun opusHead()=ByteArrayOutputStream().also{raw->DataOutputStream(raw).use{out->out.writeBytes("OpusHead");out.writeByte(1);out.writeByte(1);writeLe16(out,PRE_SKIP);writeLe32(out,SAMPLE_RATE);writeLe16(out,0);out.writeByte(0)}}.toByteArray()
    private fun opusTags():ByteArray{val vendor="Nolee Notetaker".toByteArray();return ByteArrayOutputStream().also{raw->DataOutputStream(raw).use{out->out.writeBytes("OpusTags");writeLe32(out,vendor.size);out.write(vendor);writeLe32(out,0)}}.toByteArray()}
    private fun page(packet:ByteArray,serial:Int,sequence:Int,granule:Long,flags:Int):ByteArray{
        val segments=if(packet.isEmpty())byteArrayOf(0)else{val count=packet.size/255+1;ByteArray(count){i->(if(i==count-1)packet.size-i*255 else 255).toByte()}}
        val raw=ByteArrayOutputStream();val out=DataOutputStream(raw);out.writeBytes("OggS");out.writeByte(0);out.writeByte(flags);writeLe64(out,granule);writeLe32(out,serial);writeLe32(out,sequence);writeLe32(out,0);out.writeByte(segments.size);out.write(segments);out.write(packet);out.flush();val bytes=raw.toByteArray();val crc=oggCrc(bytes);for(i in 0..3)bytes[22+i]=(crc ushr(8*i)).toByte();return bytes
    }
    private fun oggCrc(data:ByteArray):Int{var crc=0;for(byte in data){crc=crc xor((byte.toInt()and 255)shl 24);repeat(8){crc=if(crc and 0x80000000.toInt()!=0)(crc shl 1)xor 0x04c11db7 else crc shl 1}};return crc}
    private fun writeLe16(out:DataOutputStream,value:Int){out.writeByte(value);out.writeByte(value ushr 8)}
    private fun writeLe32(out:DataOutputStream,value:Int){repeat(4){out.writeByte(value ushr(8*it))}}
    private fun writeLe64(out:DataOutputStream,value:Long){repeat(8){out.writeByte((value ushr(8*it)).toInt())}}
}
