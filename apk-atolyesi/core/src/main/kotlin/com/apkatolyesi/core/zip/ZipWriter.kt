package com.apkatolyesi.core.zip

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Yazılan her kaydın verisini (açılmış haliyle) izlemek isteyenler için.
 * AAB imzalamada her kaydın SHA-256 özeti bu sayede ikinci kez okumadan hesaplanır.
 */
fun interface EntryDigestListener {
    fun onEntryWritten(name: String, sha256: ByteArray)
}

/**
 * Akış tabanlı ZIP yazıcı.
 * - Sıkıştırılmamış (STORED) kayıtların verisi istenen bayt sınırına hizalanır (zipalign).
 * - Veri tanımlayıcı (data descriptor) kullanılmaz; CRC ve boyutlar yerel başlığa geri yazılır.
 * - Tarih/saat sabittir, böylece aynı girdi aynı çıktıyı üretir.
 */
class ZipWriter(file: File, private val digestListener: EntryDigestListener? = null) : Closeable {
    private val raf = RandomAccessFile(file, "rw")
    private val out = PositionedOutput(raf)
    private val central = ArrayList<CentralRecord>()
    private val names = HashSet<String>()
    private var closed = false

    init {
        raf.setLength(0)
    }

    val entryNames: Set<String> get() = names

    /**
     * Yeni bir kayıt ekler.
     * @param alignment STORED kayıtlar için veri hizalaması (bayt). DEFLATED kayıtlarda yok sayılır.
     */
    fun addEntry(name: String, method: Int, data: InputStream, alignment: Int = 4) {
        checkName(name)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val flags = if (nameBytes.any { it < 0 }) ZipReader.FLAG_UTF8 else 0
        val headerOffset = out.position
        val extra = if (method == ZipReader.METHOD_STORED) alignmentExtra(headerOffset, nameBytes.size, alignment) else ByteArray(0)
        writeLocalHeader(nameBytes, flags, method, 0, 0, 0, extra)
        val dataStart = out.position
        val crc = CRC32()
        val digest = digestListener?.let { MessageDigest.getInstance("SHA-256") }
        var uncompressed = 0L
        val buffer = ByteArray(64 * 1024)
        when (method) {
            ZipReader.METHOD_STORED -> {
                while (true) {
                    val n = data.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    crc.update(buffer, 0, n)
                    digest?.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                    uncompressed += n
                }
            }
            ZipReader.METHOD_DEFLATED -> {
                val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
                try {
                    val deflaterOut = DeflaterOutputStream(NonClosingOutput(out), deflater, 64 * 1024)
                    while (true) {
                        val n = data.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        crc.update(buffer, 0, n)
                        digest?.update(buffer, 0, n)
                        deflaterOut.write(buffer, 0, n)
                        uncompressed += n
                    }
                    deflaterOut.finish()
                    deflaterOut.flush()
                } finally {
                    deflater.end()
                }
            }
            else -> throw IllegalArgumentException("Desteklenmeyen yöntem: $method")
        }
        val compressed = out.position - dataStart
        if (compressed > 0xFFFFFFFFL || uncompressed > 0xFFFFFFFFL || headerOffset > 0xFFFFFFFFL) {
            throw ZipFormatException("Dosya 4 GB sınırını aşıyor: $name")
        }
        patchLocalHeader(headerOffset, crc.value, compressed, uncompressed)
        central += CentralRecord(nameBytes, flags, method, crc.value, compressed, uncompressed, headerOffset, extra.size)
        digest?.let { digestListener?.onEntryWritten(name, it.digest()) }
    }

    fun addBytes(name: String, method: Int, bytes: ByteArray, alignment: Int = 4) {
        addEntry(name, method, bytes.inputStream(), alignment)
    }

    /**
     * Başka bir arşivdeki kaydı yeniden sıkıştırmadan kopyalar.
     * Özet dinleyicisi varsa veri ayrıca açılarak özetlenir.
     */
    fun copyRaw(reader: ZipReader, entry: ZipEntryInfo, alignment: Int = 4, newName: String = entry.name) {
        checkName(newName)
        val nameBytes = newName.toByteArray(Charsets.UTF_8)
        val flags = (entry.flags and ZipReader.FLAG_DATA_DESCRIPTOR.inv() and 0x0806) or
            (if (nameBytes.any { it < 0 }) ZipReader.FLAG_UTF8 else 0)
        val headerOffset = out.position
        val extra = if (entry.method == ZipReader.METHOD_STORED) alignmentExtra(headerOffset, nameBytes.size, alignment) else ByteArray(0)
        writeLocalHeader(nameBytes, flags, entry.method, entry.crc, entry.compressedSize, entry.uncompressedSize, extra)
        reader.openRaw(entry).use { input -> input.copyTo(NonClosingOutput(out), 64 * 1024) }
        central += CentralRecord(nameBytes, flags, entry.method, entry.crc, entry.compressedSize, entry.uncompressedSize, headerOffset, extra.size)
        if (digestListener != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            reader.open(entry).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            digestListener.onEntryWritten(newName, digest.digest())
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            val cdStart = out.position
            for (r in central) {
                val b = ByteBuffer.allocate(46 + r.name.size).order(ByteOrder.LITTLE_ENDIAN)
                b.putInt(ZipReader.CEN_SIGNATURE)
                b.putShort(VERSION_MADE_BY)
                b.putShort(versionNeeded(r.method))
                b.putShort(r.flags.toShort())
                b.putShort(r.method.toShort())
                b.putShort(DOS_TIME)
                b.putShort(DOS_DATE)
                b.putInt(r.crc.toInt())
                b.putInt(r.compressed.toInt())
                b.putInt(r.uncompressed.toInt())
                b.putShort(r.name.size.toShort())
                b.putShort(0) // merkezi dizinde ek alan yok
                b.putShort(0) // yorum yok
                b.putShort(0) // disk
                b.putShort(0) // iç öznitelikler
                b.putInt(0) // dış öznitelikler
                b.putInt(r.offset.toInt())
                b.put(r.name)
                out.write(b.array())
            }
            val cdSize = out.position - cdStart
            if (central.size > 0xFFFF) throw ZipFormatException("Arşivde çok fazla dosya var (en fazla 65535)")
            val e = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
            e.putInt(ZipReader.EOCD_SIGNATURE)
            e.putShort(0)
            e.putShort(0)
            e.putShort(central.size.toShort())
            e.putShort(central.size.toShort())
            e.putInt(cdSize.toInt())
            e.putInt(cdStart.toInt())
            e.putShort(0)
            out.write(e.array())
            out.flush()
            raf.setLength(out.position)
        } finally {
            raf.close()
        }
    }

    private fun checkName(name: String) {
        require(name.isNotEmpty() && !name.startsWith("/") && !name.contains('\\')) { "Geçersiz kayıt adı: $name" }
        require(names.add(name)) { "Arşivde aynı adla iki kayıt olamaz: $name" }
    }

    private fun writeLocalHeader(
        name: ByteArray,
        flags: Int,
        method: Int,
        crc: Long,
        compressed: Long,
        uncompressed: Long,
        extra: ByteArray,
    ) {
        val b = ByteBuffer.allocate(ZipReader.LFH_SIZE + name.size + extra.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(ZipReader.LFH_SIGNATURE)
        b.putShort(versionNeeded(method))
        b.putShort(flags.toShort())
        b.putShort(method.toShort())
        b.putShort(DOS_TIME)
        b.putShort(DOS_DATE)
        b.putInt(crc.toInt())
        b.putInt(compressed.toInt())
        b.putInt(uncompressed.toInt())
        b.putShort(name.size.toShort())
        b.putShort(extra.size.toShort())
        b.put(name)
        b.put(extra)
        out.write(b.array())
    }

    private fun patchLocalHeader(headerOffset: Long, crc: Long, compressed: Long, uncompressed: Long) {
        val b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(crc.toInt())
        b.putInt(compressed.toInt())
        b.putInt(uncompressed.toInt())
        out.patch(headerOffset + 14, b.array())
    }

    private class CentralRecord(
        val name: ByteArray,
        val flags: Int,
        val method: Int,
        val crc: Long,
        val compressed: Long,
        val uncompressed: Long,
        val offset: Long,
        val extraLength: Int,
    )

    companion object {
        private const val DOS_TIME: Short = 0
        // 1981-01-01: zipalign ve apksig ile uyumlu, sabit bir tarih.
        private const val DOS_DATE: Short = ((1 shl 9) or (1 shl 5) or 1).toShort()
        private const val VERSION_MADE_BY: Short = 20
        private const val ALIGNMENT_EXTRA_ID = 0xD935

        private fun versionNeeded(method: Int): Short = if (method == ZipReader.METHOD_DEFLATED) 20 else 10

        /**
         * Verinin [alignment] katına denk gelmesi için gereken ek alanı üretir.
         * Android'in hizalama ek alanı biçimi kullanılır: kimlik 0xD935, hizalama değeri, sıfır dolgu.
         */
        internal fun alignmentExtra(headerOffset: Long, nameLength: Int, alignment: Int): ByteArray {
            if (alignment <= 1) return ByteArray(0)
            val base = headerOffset + ZipReader.LFH_SIZE + nameLength
            val minimum = 6
            val misalignment = ((base + minimum) % alignment).toInt()
            val padding = if (misalignment == 0) 0 else alignment - misalignment
            val size = minimum + padding
            val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(ALIGNMENT_EXTRA_ID.toShort())
            b.putShort((size - 4).toShort())
            b.putShort(alignment.toShort())
            return b.array()
        }
    }
}

/** RandomAccessFile üzerinde tamponlu, konumu izlenen ve geri yazmaya izin veren çıktı. */
private class PositionedOutput(private val raf: RandomAccessFile) : OutputStream() {
    private val buffer = ByteArray(256 * 1024)
    private var count = 0
    private var flushedPosition = 0L

    val position: Long get() = flushedPosition + count

    override fun write(b: Int) {
        if (count == buffer.size) flushBuffer()
        buffer[count++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len >= buffer.size) {
            flushBuffer()
            raf.seek(flushedPosition)
            raf.write(b, off, len)
            flushedPosition += len
            return
        }
        if (count + len > buffer.size) flushBuffer()
        System.arraycopy(b, off, buffer, count, len)
        count += len
    }

    fun patch(at: Long, bytes: ByteArray) {
        if (at >= flushedPosition) {
            System.arraycopy(bytes, 0, buffer, (at - flushedPosition).toInt(), bytes.size)
        } else {
            flushBuffer()
            raf.seek(at)
            raf.write(bytes)
        }
    }

    override fun flush() {
        flushBuffer()
    }

    private fun flushBuffer() {
        if (count > 0) {
            raf.seek(flushedPosition)
            raf.write(buffer, 0, count)
            flushedPosition += count
            count = 0
        }
    }
}

private class NonClosingOutput(private val target: OutputStream) : OutputStream() {
    override fun write(b: Int) = target.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = target.write(b, off, len)
    override fun flush() = target.flush()
    override fun close() = flush()
}
