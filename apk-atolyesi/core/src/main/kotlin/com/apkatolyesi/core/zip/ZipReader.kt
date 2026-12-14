package com.apkatolyesi.core.zip

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** Merkezi dizindeki bir kaydın bilgileri. */
class ZipEntryInfo(
    val name: String,
    val method: Int,
    val flags: Int,
    val crc: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
    val dataOffset: Long,
) {
    val isDirectory: Boolean get() = name.endsWith("/")
    override fun toString(): String = "$name (method=$method, size=$uncompressedSize, offset=$dataOffset)"
}

class ZipFormatException(message: String) : IOException(message)

/**
 * Bellek dostu, rastgele erişimli ZIP okuyucu. Kayıtların sıkıştırılmış ham verisine
 * erişebildiği için yeniden sıkıştırma yapmadan kopyalamaya izin verir.
 * ZIP64 arşivleri desteklenmez (APK/AAB şablonları ve oyun dosyaları için gerekmez).
 */
class ZipReader(file: File) : Closeable {
    private val channel: FileChannel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
    val entries: List<ZipEntryInfo>
    private val byName: Map<String, ZipEntryInfo>

    init {
        try {
            entries = readCentralDirectory()
            byName = entries.associateBy { it.name }
        } catch (e: Throwable) {
            channel.close()
            throw e
        }
    }

    operator fun get(name: String): ZipEntryInfo? = byName[name]

    fun contains(name: String): Boolean = byName.containsKey(name)

    /** Kaydın sıkıştırılmış (ham) verisini okur. */
    fun openRaw(entry: ZipEntryInfo): InputStream = ChannelRangeInputStream(channel, entry.dataOffset, entry.compressedSize)

    /** Kaydın açılmış verisini okur. */
    fun open(entry: ZipEntryInfo): InputStream {
        val raw = openRaw(entry)
        return when (entry.method) {
            METHOD_STORED -> raw
            METHOD_DEFLATED -> {
                val inflater = Inflater(true)
                object : InflaterInputStream(raw, inflater, 64 * 1024) {
                    private var closed = false
                    override fun close() {
                        if (!closed) {
                            closed = true
                            super.close()
                            inflater.end()
                        }
                    }
                }
            }
            else -> throw ZipFormatException("Desteklenmeyen sıkıştırma yöntemi ${entry.method}: ${entry.name}")
        }
    }

    fun readBytes(entry: ZipEntryInfo): ByteArray {
        if (entry.uncompressedSize > Int.MAX_VALUE - 16) throw ZipFormatException("Kayıt belleğe sığmayacak kadar büyük: ${entry.name}")
        return open(entry).use { it.readBytes() }
    }

    override fun close() {
        channel.close()
    }

    private fun readCentralDirectory(): List<ZipEntryInfo> {
        val size = channel.size()
        if (size < EOCD_MIN_SIZE) throw ZipFormatException("Dosya bir ZIP arşivi değil (çok küçük)")
        val tailSize = minOf(size, (EOCD_MIN_SIZE + 0xFFFF).toLong()).toInt()
        val tail = readAt(size - tailSize, tailSize)
        var eocd = -1
        for (i in tailSize - EOCD_MIN_SIZE downTo 0) {
            if (tail.getInt(i) == EOCD_SIGNATURE) {
                val commentLength = tail.getShort(i + 20).toInt() and 0xFFFF
                if (i + EOCD_MIN_SIZE + commentLength == tailSize) {
                    eocd = i
                    break
                }
            }
        }
        if (eocd < 0) throw ZipFormatException("ZIP merkezi dizin sonu bulunamadı")
        val count = tail.getShort(eocd + 10).toInt() and 0xFFFF
        val cdSize = tail.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
        val cdOffset = tail.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
        if (count == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            throw ZipFormatException("ZIP64 arşivleri desteklenmiyor")
        }
        if (cdOffset + cdSize > size) throw ZipFormatException("ZIP merkezi dizini bozuk")
        val cd = readAt(cdOffset, cdSize.toInt())
        val result = ArrayList<ZipEntryInfo>(count)
        var p = 0
        repeat(count) {
            if (cd.getInt(p) != CEN_SIGNATURE) throw ZipFormatException("ZIP merkezi dizin kaydı bozuk")
            val flags = cd.getShort(p + 8).toInt() and 0xFFFF
            val method = cd.getShort(p + 10).toInt() and 0xFFFF
            val crc = cd.getInt(p + 16).toLong() and 0xFFFFFFFFL
            val compressed = cd.getInt(p + 20).toLong() and 0xFFFFFFFFL
            val uncompressed = cd.getInt(p + 24).toLong() and 0xFFFFFFFFL
            val nameLength = cd.getShort(p + 28).toInt() and 0xFFFF
            val extraLength = cd.getShort(p + 30).toInt() and 0xFFFF
            val commentLength = cd.getShort(p + 32).toInt() and 0xFFFF
            val lfhOffset = cd.getInt(p + 42).toLong() and 0xFFFFFFFFL
            if (compressed == 0xFFFFFFFFL || uncompressed == 0xFFFFFFFFL || lfhOffset == 0xFFFFFFFFL) {
                throw ZipFormatException("ZIP64 kayıtları desteklenmiyor")
            }
            val nameBytes = ByteArray(nameLength)
            cd.position(p + 46)
            cd.get(nameBytes)
            val name = String(nameBytes, Charsets.UTF_8)
            val lfh = readAt(lfhOffset, LFH_SIZE)
            if (lfh.getInt(0) != LFH_SIGNATURE) throw ZipFormatException("Yerel başlık bozuk: $name")
            val lfhNameLength = lfh.getShort(26).toInt() and 0xFFFF
            val lfhExtraLength = lfh.getShort(28).toInt() and 0xFFFF
            val dataOffset = lfhOffset + LFH_SIZE + lfhNameLength + lfhExtraLength
            if (dataOffset + compressed > size) throw ZipFormatException("Kayıt verisi arşiv dışına taşıyor: $name")
            result += ZipEntryInfo(name, method, flags, crc, compressed, uncompressed, lfhOffset, dataOffset)
            p += 46 + nameLength + extraLength + commentLength
        }
        return result
    }

    private fun readAt(position: Long, length: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
        var pos = position
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, pos)
            if (read < 0) throw ZipFormatException("Beklenmeyen dosya sonu")
            pos += read
        }
        buffer.flip()
        return buffer
    }

    companion object {
        const val METHOD_STORED = 0
        const val METHOD_DEFLATED = 8
        const val FLAG_UTF8 = 0x0800
        const val FLAG_DATA_DESCRIPTOR = 0x0008
        const val LFH_SIGNATURE = 0x04034b50
        const val CEN_SIGNATURE = 0x02014b50
        const val EOCD_SIGNATURE = 0x06054b50
        const val LFH_SIZE = 30
        const val EOCD_MIN_SIZE = 22
    }
}

/** Bir dosya kanalının belirli bir aralığını akış olarak okur. */
internal class ChannelRangeInputStream(
    private val channel: FileChannel,
    start: Long,
    length: Long,
) : InputStream() {
    private var position = start
    private val end = start + length
    private val single = ByteArray(1)

    override fun read(): Int {
        val n = read(single, 0, 1)
        return if (n <= 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val remaining = end - position
        if (remaining <= 0) return -1
        val toRead = minOf(len.toLong(), remaining).toInt()
        val buffer = ByteBuffer.wrap(b, off, toRead)
        val n = channel.read(buffer, position)
        if (n < 0) return -1
        position += n
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = minOf(n, end - position).coerceAtLeast(0)
        position += skipped
        return skipped
    }

    override fun available(): Int = minOf(Int.MAX_VALUE.toLong(), end - position).toInt()
}
