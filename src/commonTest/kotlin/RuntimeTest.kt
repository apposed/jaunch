import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Tests `runtime.kt` functions. */
class RuntimeTest {
    @Test
    fun testElfLibc() {
        assertEquals("GLIBC", elfLibc(elf("/lib64/ld-linux-x86-64.so.2")))
        assertEquals("GLIBC", elfLibc(elf("/lib/ld-linux-aarch64.so.1")))
        assertEquals("MUSL", elfLibc(elf("/lib/ld-musl-x86_64.so.1")))
        assertEquals("MUSL", elfLibc(elf("/lib/ld-musl-aarch64.so.1")))
        assertNull(elfLibc(elf("")))
        assertNull(elfLibc("#!/bin/sh\nexec /lib/ld-musl-x86_64.so.1 true\n".encodeToByteArray()))
        assertNull(elfLibc(ByteArray(0)))
    }

    /** Fakes the start of an ELF executable, including some bytes that are invalid as UTF-8. */
    private fun elf(interpreter: String): ByteArray {
        val magic = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
        val junk = byteArrayOf(0xf0.toByte(), 0xff.toByte(), 0, 0x80.toByte())
        return magic + junk + interpreter.encodeToByteArray() + byteArrayOf(0) + junk
    }
}
