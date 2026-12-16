// Base class for runtime environment configuration state.

class ProgramArgs {
    val runtime = mutableListOf<String>()
    val main = mutableListOf<String>()
    val ambiguous = mutableListOf<String>()
}

typealias DirectivesMap = Map<String, (ProgramArgs) -> Unit>

abstract class RuntimeConfig(
    val prefix: String,
    val directive: String,
    val recognizedArgs: Array<String>
) {
    val runtimeArgs = mutableListOf<String>()
    val mainArgs = mutableListOf<String>()
    var mainProgram: String? = null
    var configured = false

    /** Dictionary of supported directives and their associated implementations. */
    abstract val supportedDirectives: DirectivesMap

    /**
     * Configures the runtime according to the given [JaunchConfig] and friends.
     *
     * It is up to each runtime what "configuring" it means, but typically it involves
     * searching for an installation on the system matching the configuration constraints.
     *
     * When configuration is complete, the [runtimeArgs], [mainArgs], and [mainProgram]
     * should be populated as appropriate for the runtime to emit its final launch
     * configuration via the [launch] method.
     */
    abstract fun configure(
        configDir: File,
        config: JaunchConfig,
        hints: MutableSet<String>,
        vars: Vars
    )

    /**
     * Returns the list of raw config value arrays that this runtime uses.
     * These will be checked for variable references to other runtimes.
     */
    protected abstract fun rawConfigValues(config: JaunchConfig): List<Array<String>>

    /** Populate variables with information about this runtime. */
    abstract fun injectInto(vars: Vars)

    /** Perform any last-minute runtime argument tweaks. */
    abstract fun tweakArgs(args: MutableList<String>)

    /** Get the launch directive block for this runtime configuration. */
    abstract fun launch(args: ProgramArgs, directiveArg: String?): Pair<String, List<String>>

    /**
     * Check whether the given argument matches one of the [recognizedArgs].
     *
     * - For a non-matching argument, returns 0.
     * - For a standalone matching argument, returns 1.
     * - For an argument that takes additional space-separated arguments as parameters,
     *   returns 1 + the number of parameters. For example, the argument `-c` will return 2 when
     *   queried against a runtime like Python which has `-c cmd` on its [recognizedArgs] list.
     *
     * @return a non-negative integer as described above.
     */
    fun recognizes(arg: String): Int {
        return recognizedArgs.map {
            val tokens = it.split(" ")
            val number = tokens.size
            if (number > 0 && argMatches(tokens[0], arg)) number else 0
        }.firstOrNull { it > 0 } ?: 0
    }

    /**
     * Check if this runtime depends on the given dependency runtime.
     * A runtime depends on another if any of its raw config values reference
     * variables from that runtime's namespace (e.g., `${jvm.libjvmPath}` or `@{jvm.runtimeArgs}`).
     */
    fun dependsOn(dependency: RuntimeConfig, config: JaunchConfig): Boolean {
        val pattern = Regex("""[$@]\{${dependency.prefix}\.[^}]+}""")
        return rawConfigValues(config).any { configArray ->
            configArray.any { value -> pattern.containsMatchIn(value) }
        }
    }

    /**
     * Attempt to execute the given directive.
     * @param directive The directive to maybe execute.
     * @param args The arguments passed by the user, which the directive might wish to examine.
     * @return true iff the directive was successfully executed.
     */
    fun tryDirective(directive: String, args: ProgramArgs): Boolean {
        if (!configured) return false
        val doDirective = supportedDirectives[directive] ?: return false
        debug("$prefix: executing directive: $directive")
        doDirective(args)
        return true
    }

    /** Helper method for [injectInto]. */
    protected fun maybeAssign(vars: Vars, key: String, value: Any?) {
        if (value != null) vars["$prefix.$key"] = value
    }

    private fun argMatches(expected: String, actual: String): Boolean {
        return when {
            expected.isEmpty() -> false
            expected.endsWith("*") -> {
                val prefix = expected.substring(0, expected.length - 1)
                actual.startsWith(prefix)
            }
            else -> expected == actual
        }
    }
}

abstract class RuntimeInstallation(
    val rootPath: String
) {
    val conforms: Boolean by lazy { checkConstraints() }

    protected fun <T> guess(label: String, doGuess: () -> T): T {
        debug("Guessing $label...")
        val result = doGuess()
        debug("-> $label: $result")
        return result
    }

    /** Discerns which C library the given executable needs; see [elfLibc]. */
    protected fun guessLibc(exePath: String?): String? {
        return guess("C library") { exePath?.let { File(it).withReader(::elfLibc) } }
    }

    protected abstract fun checkConstraints(): Boolean

    protected fun fail(vararg args: Any): Boolean { debug(*args); return false }

    protected fun bulletList(map: Map<String, String>?, bullet: String = "* "): String {
        return when {
            map == null -> " <none>"
            map.isEmpty() -> " <empty>"
            else -> "$NL$bullet" + map.entries.joinToString("$NL$bullet")
        }
    }
}

/**
 * Discerns the C library needed by a Linux executable from its PT_INTERP segment.
 * Only little-endian ELF64 is supported (Linux x64 and ARM64).
 *
 * @return `GLIBC` or `MUSL`, or null if indeterminate.
 */
fun elfLibc(readAt: ReadAt): String? {
    val header = readAt(0, 64) ?: return null
    if (header.decodeToString(0, 4) != "\u007fELF" ||
        header[4].toInt() != 2 || header[5].toInt() != 1) return null

    // Elf64_Ehdr: e_phoff, e_phentsize and e_phnum. Linux limits the table to 64 KiB.
    val tableOffset = header.littleEndian(32, 8)
    val entrySize = header.littleEndian(54, 2).toInt()
    val entryCount = header.littleEndian(56, 2).toInt()
    if (entrySize != 56 || entryCount !in 1..65536 / entrySize) return null
    val tableSize = entryCount * entrySize
    if (tableOffset !in 64..Long.MAX_VALUE - tableSize) return null
    val table = readAt(tableOffset, tableSize) ?: return null

    // Elf64_Phdr: PT_INTERP must occur at most once. Follow p_offset and p_filesz,
    // since tools such as patchelf can move the path far beyond the ELF header.
    val interp = (table.indices step entrySize).singleOrNull { table.littleEndian(it, 4) == 3L } ?: return null
    val offset = table.littleEndian(interp + 8, 8)
    val size = table.littleEndian(interp + 32, 8)
    if (size !in 2L..4096L || offset !in 64..Long.MAX_VALUE - size) return null
    val path = readAt(offset, size.toInt()) ?: return null
    // Linux requires a final NUL but uses only the path up to the first NUL.
    if (path.last().toInt() != 0) return null
    val end = path.indexOf(0)
    val loader = path.decodeToString(0, end).substringAfterLast('/')
    return when {
        loader.startsWith("ld-musl-") -> "MUSL"
        loader.startsWith("ld-linux-") || loader.startsWith("ld-linux.so.") -> "GLIBC"
        else -> null
    }
}

private fun ByteArray.littleEndian(offset: Int, size: Int): Long {
    var value = 0L
    for (i in offset + size - 1 downTo offset) {
        value = (value shl 8) or (this[i].toLong() and 0xff)
    }
    return value
}
