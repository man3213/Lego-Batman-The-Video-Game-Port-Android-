package com.example

import com.example.data.LegoBatmanCheck
import com.example.data.LegoBatmanValidator
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

class LegoBatmanValidatorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun acceptsValidUlus10380IsoEvenWithRandomName() {
        val iso = buildSyntheticIso("ULUS-10380|0818000000000000|0001|G", "ULUS-10380", "LEGO Batman: The Videogame")
        val f = tmp.newFile("renamed_game.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected Valid but got $res", res is LegoBatmanCheck.Valid)
    }

    @Test
    fun acceptsValidUles01151Iso() {
        val iso = buildSyntheticIso("ULES-01151|0000000000000000|0001|G", "ULES-01151", "LEGO Batman")
        val f = tmp.newFile("eu_copy.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected Valid but got $res", res is LegoBatmanCheck.Valid)
    }

    @Test
    fun blocksOtherGameIsoEvenIfRenamedToLegoBatman() {
        val iso = buildSyntheticIso("ULUS-10160|0000000000000000|0001|G", "ULUS-10160", "Grand Theft Auto: Vice City Stories")
        val f = tmp.newFile("LEGO_Batman_The_Videogame.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected Rejected but got $res", res is LegoBatmanCheck.Rejected)
    }

    @Test
    fun blocksSequelTitleEvenWithBatmanName() {
        val iso = buildSyntheticIso("ULUS-99999|0000000000000000|0001|G", "ULUS-99999", "LEGO Batman 2: DC Super Heroes")
        val f = tmp.newFile("lego_batman_2.iso")
        f.writeBytes(iso)

        val res = LegoBatmanValidator.validateFile(f, f.name)
        assertTrue("Expected Rejected but got $res", res is LegoBatmanCheck.Rejected)
    }

    @Test
    fun acceptsValidCompressedCsoAndBlocksOtherCso() {
        val goodIso = buildSyntheticIso("ULUS-10380|0818000000000000|0001|G", "ULUS-10380", "LEGO Batman: The Videogame")
        val goodCso = tmp.newFile("good.cso")
        goodCso.writeBytes(compressToCso(goodIso))
        assertTrue(LegoBatmanValidator.validateFile(goodCso, goodCso.name) is LegoBatmanCheck.Valid)

        val badIso = buildSyntheticIso("ULUS-10565|0000000000000000|0001|G", "ULUS-10565", "God of War: Ghost of Sparta")
        val badCso = tmp.newFile("LEGO_Batman.cso")
        badCso.writeBytes(compressToCso(badIso))
        assertTrue(LegoBatmanValidator.validateFile(badCso, badCso.name) is LegoBatmanCheck.Rejected)
    }

    @Test
    fun validatesPbpParamSfo() {
        val goodPbp = tmp.newFile("eboot_good.pbp")
        goodPbp.writeBytes(buildSyntheticPbp("ULUS10380", "LEGO Batman: The Videogame"))
        assertTrue(LegoBatmanValidator.validateFile(goodPbp, goodPbp.name) is LegoBatmanCheck.Valid)

        val badPbp = tmp.newFile("LEGO_Batman.pbp")
        badPbp.writeBytes(buildSyntheticPbp("ULUS10041", "GTA: Liberty City Stories"))
        assertTrue(LegoBatmanValidator.validateFile(badPbp, badPbp.name) is LegoBatmanCheck.Rejected)
    }

    @Test
    fun blocksRandomNonPspFile() {
        val junk = tmp.newFile("LEGO_Batman.iso")
        junk.writeBytes(ByteArray(4096) { 0x42 })
        assertTrue(LegoBatmanValidator.validateFile(junk, junk.name) is LegoBatmanCheck.Rejected)
    }

    private fun buildSyntheticIso(umdData: String, discId: String, title: String): ByteArray {
        val sectorSize = 2048
        val totalSectors = 21
        val disc = ByteArray(totalSectors * sectorSize)

        // Sector 16: ISO-9660 Primary Volume Descriptor
        val pvd = 16 * sectorSize
        disc[pvd] = 1
        "CD001".toByteArray(Charsets.ISO_8859_1).copyInto(disc, pvd + 1)
        putLe32(disc, pvd + 158, 17)         // root dir LBA
        putLe32(disc, pvd + 166, sectorSize) // root dir len

        // Sector 17: Root directory with UMD_DATA.BIN (LBA 18) and PSP_GAME dir (LBA 19)
        var pos = 17 * sectorSize
        val umdBytes = umdData.toByteArray(Charsets.ISO_8859_1)
        pos += writeDirRecord(disc, pos, "UMD_DATA.BIN;1", 18, umdBytes.size, false)
        writeDirRecord(disc, pos, "PSP_GAME", 19, sectorSize, true)

        // Sector 18: UMD_DATA.BIN content
        umdBytes.copyInto(disc, 18 * sectorSize)

        // Sector 19: PSP_GAME directory with PARAM.SFO (LBA 20)
        val sfo = buildParamSfo(discId, title)
        writeDirRecord(disc, 19 * sectorSize, "PARAM.SFO;1", 20, sfo.size, false)

        // Sector 20: PARAM.SFO content
        sfo.copyInto(disc, 20 * sectorSize)
        return disc
    }

    private fun writeDirRecord(buf: ByteArray, off: Int, name: String, lba: Int, size: Int, isDir: Boolean): Int {
        val nameBytes = name.toByteArray(Charsets.ISO_8859_1)
        var recLen = 33 + nameBytes.size
        if (recLen % 2 != 0) recLen++
        buf[off] = recLen.toByte()
        putLe32(buf, off + 2, lba)
        putLe32(buf, off + 10, size)
        buf[off + 25] = if (isDir) 0x02 else 0x00
        buf[off + 32] = nameBytes.size.toByte()
        nameBytes.copyInto(buf, off + 33)
        return recLen
    }

    private fun buildParamSfo(discId: String, title: String): ByteArray {
        val keys = "DISC_ID\u0000TITLE\u0000".toByteArray(Charsets.UTF_8)
        val idBytes = (discId + "\u0000").toByteArray(Charsets.UTF_8)
        val titleBytes = (title + "\u0000").toByteArray(Charsets.UTF_8)
        val keyStart = 20 + 2 * 16
        val dataStart = keyStart + keys.size
        val out = ByteArray(dataStart + idBytes.size + titleBytes.size)
        out[0] = 0
        out[1] = 'P'.code.toByte()
        out[2] = 'S'.code.toByte()
        out[3] = 'F'.code.toByte()
        putLe32(out, 8, keyStart)
        putLe32(out, 12, dataStart)
        putLe32(out, 16, 2)

        // Entry 0: DISC_ID
        putLe16(out, 20, 0)
        putLe32(out, 24, idBytes.size)
        putLe32(out, 28, idBytes.size)
        putLe32(out, 32, 0)

        // Entry 1: TITLE
        putLe16(out, 36, 8)
        putLe32(out, 40, titleBytes.size)
        putLe32(out, 44, titleBytes.size)
        putLe32(out, 48, idBytes.size)

        keys.copyInto(out, keyStart)
        idBytes.copyInto(out, dataStart)
        titleBytes.copyInto(out, dataStart + idBytes.size)
        return out
    }

    private fun buildSyntheticPbp(discId: String, title: String): ByteArray {
        val sfo = buildParamSfo(discId, title)
        val out = ByteArray(40 + sfo.size)
        out[0] = 0
        out[1] = 'P'.code.toByte()
        out[2] = 'B'.code.toByte()
        out[3] = 'P'.code.toByte()
        putLe32(out, 8, 40)
        putLe32(out, 12, 40 + sfo.size)
        sfo.copyInto(out, 40)
        return out
    }

    private fun compressToCso(iso: ByteArray): ByteArray {
        val blockSize = 2048
        val totalBlocks = iso.size / blockSize
        val index = IntArray(totalBlocks + 1)
        val dataOut = ByteArrayOutputStream()
        val dataBase = 24 + (totalBlocks + 1) * 4
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        val tmpBuf = ByteArray(blockSize * 2)

        for (i in 0 until totalBlocks) {
            index[i] = dataBase + dataOut.size()
            deflater.reset()
            deflater.setInput(iso, i * blockSize, blockSize)
            deflater.finish()
            while (!deflater.finished()) {
                val n = deflater.deflate(tmpBuf)
                if (n > 0) dataOut.write(tmpBuf, 0, n)
            }
        }
        deflater.end()
        index[totalBlocks] = dataBase + dataOut.size()

        val payload = dataOut.toByteArray()
        val out = ByteArray(dataBase + payload.size)
        "CISO".toByteArray(Charsets.ISO_8859_1).copyInto(out, 0)
        putLe32(out, 4, 24)
        putLe64(out, 8, iso.size.toLong())
        putLe32(out, 16, blockSize)
        out[20] = 1
        out[21] = 0
        val bb = ByteBuffer.wrap(out, 24, (totalBlocks + 1) * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (idx in index) bb.putInt(idx)
        payload.copyInto(out, dataBase)
        return out
    }

    private fun putLe16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun putLe32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun putLe64(b: ByteArray, off: Int, v: Long) {
        for (i in 0 until 8) {
            b[off + i] = ((v ushr (i * 8)) and 0xFFL).toByte()
        }
    }
}
