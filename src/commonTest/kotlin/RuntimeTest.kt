import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Tests `runtime.kt` functions. */
class RuntimeTest {
    private val glibc = "/lib64/ld-linux-x86-64.so.2"
    private val musl = "/lib/ld-musl-x86_64.so.1"
    private val table = 128
    private val interp = table + 56

    @Test
    fun testElfLibc() {
        assertEquals("GLIBC", detect(elf(glibc)))
        assertEquals("MUSL", detect(elf(musl)))
        assertEquals("GLIBC", detect(elf("/lib/ld-linux.so.2")))
        assertEquals("MUSL", detect(elf("$musl\u0000\u0000"))) // Padded PT_INTERP
        assertEquals("GLIBC", detect(elf("/lib/ld-linux-aarch64.so.1", machine = 183)))
        assertEquals("MUSL", detect(elf("/lib/ld-musl-aarch64.so.1", machine = 183)))
    }

    @Test
    fun testInterpreterPadding() {
        // Shortening the path in place can leave unrelated bytes after its first NUL.
        val bytes = elf("$glibc\u0000$musl")
        assertEquals("GLIBC", detect(bytes))
        bytes[bytes.lastIndex] = 1 // Linux still requires the segment to end in NUL.
        assertNull(detect(bytes))
    }

    @Test
    fun testRelocatedInterpreter() {
        // NixOS OpenJDK 21: patchelf placed the interpreter at file offset 0x40a0.
        val path = "/nix/store/0123456789abcdef0123456789abcdef-glibc-2.44-57/lib/ld-linux-x86-64.so.2"
        val bytes = elf(path, offset = 0x40a0)
        assertEquals("GLIBC", detect(bytes))
        musl.encodeToByteArray().copyInto(bytes, 64)
        assertEquals("GLIBC", detect(bytes))
    }

    @Test
    fun testUnknownLibc() {
        assertNull(detect(elf("/lib/ld-musl-dir/other-loader")))
        assertNull(detect(elf(glibc).apply { put(interp, 1, 4) })) // PT_LOAD, no PT_INTERP
        assertNull(detect("#!/bin/sh\nexec $musl true\n".encodeToByteArray()))
        assertNull(detect(ByteArray(0)))
        assertNull(detect(elf(glibc).apply { this[0] = 0 }))
        assertNull(detect(elf(glibc).apply { this[4] = 1 })) // ELF32
        assertNull(detect(elf(glibc).apply { this[5] = 2 })) // Big-endian
    }

    @Test
    fun testMalformedElf() {
        val bytes = elf(glibc)
        for (length in listOf(63, interp + 55, bytes.lastIndex)) {
            assertNull(detect(bytes.copyOf(length)))
        }
        assertNull(detect(elf(glibc).apply { put(54, 0, 2) }))
        assertNull(detect(elf(glibc).apply { put(56, 65535, 2) }))
        assertNull(detect(elf(glibc).apply { put(table, 3, 4) })) // Duplicate PT_INTERP
        for (offset in listOf(-1L, Long.MAX_VALUE, 1L shl 32)) {
            assertNull(detect(elf(glibc).apply { put(32, offset, 8) }))
            assertNull(detect(elf(glibc).apply { put(interp + 8, offset, 8) }))
        }
        for (size in listOf(-1L, 0L, 4097L, Long.MAX_VALUE)) {
            assertNull(detect(elf(glibc).apply { put(interp + 32, size, 8) }))
        }
        assertNull(detect(elf(glibc).apply { this[lastIndex] = 1 })) // Missing terminator
    }

    private fun detect(bytes: ByteArray) = elfLibc { offset, count ->
        if (offset !in 0L..(bytes.size - count).toLong()) null
        else bytes.copyOfRange(offset.toInt(), offset.toInt() + count)
    }

    /** Little-endian ELF64 with a PT_PHDR entry followed by PT_INTERP. */
    private fun elf(interpreter: String, offset: Int = 256, machine: Long = 62): ByteArray {
        val path = "$interpreter\u0000".encodeToByteArray()
        return ByteArray(offset + path.size).apply {
            "\u007fELF\u0002\u0001\u0001".encodeToByteArray().copyInto(this)
            put(16, 3, 2) // ET_DYN
            put(18, machine, 2)
            put(20, 1, 4) // EV_CURRENT
            put(32, table.toLong(), 8) // e_phoff
            put(52, 64, 2) // e_ehsize
            put(54, 56, 2) // e_phentsize
            put(56, 2, 2) // e_phnum
            put(table, 6, 4) // PT_PHDR
            put(table + 8, table.toLong(), 8)
            put(table + 32, 112, 8)
            put(interp, 3, 4) // PT_INTERP
            put(interp + 8, offset.toLong(), 8) // p_offset
            put(interp + 32, path.size.toLong(), 8) // p_filesz
            path.copyInto(this, offset)
        }
    }

    private fun ByteArray.put(offset: Int, value: Long, size: Int) {
        repeat(size) { this[offset + it] = (value ushr (8 * it)).toByte() }
    }
}
