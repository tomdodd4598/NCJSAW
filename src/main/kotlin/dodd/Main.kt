package dodd

import java.io.*
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.TreeSet
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

const val SKELETON_RESOURCE = "/ncjsaw-skeleton-1.12.2-1.0.jar"

const val SKELETON_CLASS = "nc/sa/wrapper/ScriptAddonWrapper"
const val SKELETON_CLASS_FILE = "$SKELETON_CLASS.class"
const val SKELETON_CLASS_DESCRIPTOR = "L$SKELETON_CLASS;"

const val SKELETON_MOD_ID = "ncjsaw_skeleton"
const val SKELETON_MOD_NAME = "NCJSAW Skeleton"
const val SKELETON_VERSION = "1.0"
const val SKELETON_ADDON_DIRECTORY = "NCJSAW-Skeleton-1.0"
const val SKELETON_SOURCE_FILE = "ScriptAddonWrapper.java"

const val CONTENT_PATH = "content/"
const val OUTPUT_PATH = "build/"

val addonAssets = setOf("advancements", "blockstates", "contenttweaker", "lang", "loot_tables", "models", "modularmachinery", "patchouli_books", "scripts", "textures", "qmd", "trinity")

val clazz: Class<*> = object{}.javaClass.enclosingClass

fun main(args: Array<String>) {
    try {
        if (args.isEmpty() || args[0] == "--help" || args[0] == "-h") {
            val jarName = File(clazz.getProtectionDomain().codeSource.location.toURI().getPath()).name
            println("Usage:")
            println("java -jar $jarName <addon.zip> [options]")
            println()
            println("Options:")
            println("--modid <id>               Override default mod ID")
            println("--name <name>              Override default mod name")
            println("--version <version>        Override default mod version")
            println("--class <name>             Override default class name")
            println("--description <text>       Override mcmod.info description")
            println("--url <url>                Set mcmod.info url")
            println("--updateUrl <url>          Set mcmod.info updateUrl")
            println("--authorList <name,...>    Set mcmod.info authorList")
            println("--credits <text>           Set mcmod.info credits")
            println("--logoFile <path>          Set mcmod.info logoFile")
            println("--mcmeta <text>            Override pack.mcmeta description")
            println("--info <path>              Use mcmod.info from file")
            println()
            println("Example:")
            println("java -jar $jarName MyScriptAddon-2.0.zip")
            return
        }

        val scriptAddonZip = Paths.get(args[0]).toAbsolutePath().normalize()
        if (!Files.isRegularFile(scriptAddonZip)) {
            throw IOException("Can not find script addon zip $scriptAddonZip")
        }

        var modidOverride: String? = null
        var nameOverride: String? = null
        var versionOverride: String? = null
        var classOverride: String? = null
        var descriptionOverride: String? = null
        var url: String? = null
        var updateUrl: String? = null
        var authorListOverride: List<String>? = null
        var credits: String? = null
        var logoFile: String? = null
        var mcmetaOverride: String? = null
        var infoFile: String? = null

        var i = 1
        while (i < args.size) {
            val arg = args[i]
            fun value(): String {
                ++i
                if (i >= args.size) {
                    throw IllegalArgumentException("Missing value for $arg")
                }
                return args[i]
            }

            when (arg) {
                "--modid" -> modidOverride = value()
                "--name" -> nameOverride = value()
                "--version" -> versionOverride = value()
                "--class" -> classOverride = value()
                "--description" -> descriptionOverride = value()
                "--url" -> url = value()
                "--updateUrl" -> updateUrl = value()
                "--authorList" -> {
                    val authors = mutableListOf<String>()
                    for (author in value().split(',')) {
                        val trimmed = author.trim()
                        if (trimmed.isNotEmpty()) {
                            authors += trimmed
                        }
                    }
                    authorListOverride = authors
                }
                "--credits" -> credits = value()
                "--logoFile" -> logoFile = value()
                "--mcmeta" -> mcmetaOverride = value()
                "--info" -> infoFile = value()
                else -> throw IllegalArgumentException("Unknown option $arg")
            }
            ++i
        }

        val fileName = scriptAddonZip.fileName.toString()
        val fileNameLower = fileName.lowercase(Locale.ROOT)
        val fileNameRaw = if (fileNameLower.endsWith(".zip") || fileNameLower.endsWith(".jar")) { fileName.substring(0, fileName.length - 4) } else { fileName }

        val mcmodInfo = infoFile?.let {
            val path = Paths.get(it).toAbsolutePath().normalize()
            if (!Files.isRegularFile(path)) {
                throw IOException("Can not find mcmod.info file $path")
            }
            ModInfo(path)
        }

        var addonName = fileNameRaw
        var fileVersion: String? = null
        val hyphen = fileNameRaw.lastIndexOf('-')
        if (hyphen > 0 && hyphen < fileNameRaw.length - 1 && fileNameRaw.substring(hyphen + 1).firstOrNull()?.isDigit() == true) {
            addonName = fileNameRaw.substring(0, hyphen)
            fileVersion = fileNameRaw.substring(hyphen + 1)
        }

        fun Map<String, Any?>.getString(key: String): String? = this[key] as? String

        val modId = modidOverride ?: run {
            mcmodInfo?.entry?.getString("modid") ?: run {
                val sb = StringBuilder("nc_")
                var underscorePrev = false
                for (c in addonName.lowercase(Locale.ROOT)) {
                    val validChar = c in 'a'..'z' || c in '0'..'9'
                    if (validChar) {
                        sb.append(c)
                        underscorePrev = false
                    }
                    else if (!underscorePrev) {
                        sb.append('_')
                        underscorePrev = true
                    }
                }
                while (sb.isNotEmpty() && sb[sb.length - 1] == '_') {
                    sb.setLength(sb.length - 1)
                }
                if (sb.toString() == "nc") {
                    sb.append("_java_script_addon")
                }
                sb.toString()
            }
        }

        val modName = nameOverride ?: mcmodInfo?.entry?.getString("name") ?: addonName
        val version = versionOverride ?: mcmodInfo?.entry?.getString("version") ?: fileVersion ?: "1.0"
        val addonDirectoryName = "$addonName-$version"
        val classSimpleName = if (classOverride != null) classOverride else {
            val built = StringBuilder("ScriptAddonWrapper")
            var capitalizeNext = true
            for (c in addonName) {
                if (c.isLetterOrDigit()) {
                    if (capitalizeNext) {
                        built.append(c.uppercaseChar())
                        capitalizeNext = false
                    }
                    else {
                        built.append(c)
                    }
                }
                else {
                    capitalizeNext = true
                }
            }
            if (built.length == "ScriptAddonWrapper".length) {
                built.append("Java")
            }
            built.toString()
        }
        val classInternalName = "nc/sa/wrapper/$classSimpleName"
        val packDescription = mcmetaOverride ?: modName
        val description = descriptionOverride ?: "java script addon $modId resources"

        if (!Regex("[a-z][a-z0-9_]*").matches(modId)) {
            throw IllegalArgumentException("Invalid derived Forge mod ID - use only lowercase letters, digits and underscores, starting with a letter")
        }
        if (classSimpleName.isEmpty() || !Character.isJavaIdentifierStart(classSimpleName[0])) {
            throw IllegalArgumentException("Invalid class name $classSimpleName")
        }
        for (index in 1 until classSimpleName.length) {
            if (!Character.isJavaIdentifierPart(classSimpleName[index])) {
                throw IllegalArgumentException("Invalid class name $classSimpleName")
            }
        }
        if (addonDirectoryName.isEmpty() || addonDirectoryName.contains('/') || addonDirectoryName.contains('\\') || addonDirectoryName == "." || addonDirectoryName == "..") {
            throw IllegalArgumentException("Invalid addon directory $addonDirectoryName")
        }

        val classReplacements = linkedMapOf(
            SKELETON_CLASS to classInternalName,
            SKELETON_CLASS_DESCRIPTOR to "L$classInternalName;",
            SKELETON_SOURCE_FILE to "$classSimpleName.java",
            SKELETON_MOD_ID to modId,
            SKELETON_MOD_NAME to modName,
            SKELETON_VERSION to version,
            SKELETON_ADDON_DIRECTORY to addonDirectoryName
        )

        val mcmodInfoBytes = mcmodInfo?.let {
            val entry = it.entry
            entry["modid"] = modId
            entry["name"] = modName
            entry["version"] = version
            descriptionOverride?.let { value -> entry["description"] = value }
            url?.let { value -> entry["url"] = value }
            updateUrl?.let { value -> entry["updateUrl"] = value }
            authorListOverride?.let { value -> entry["authorList"] = value }
            credits?.let { value -> entry["credits"] = value }
            logoFile?.let { value -> entry["logoFile"] = value }
            (jsonString(it.root) + "\n").toByteArray(StandardCharsets.UTF_8)
        }

        val outputJarRaw = "$OUTPUT_PATH/$fileNameRaw.jar"
        val outputJar = Paths.get(outputJarRaw).toAbsolutePath().normalize()
        outputJar.toAbsolutePath().normalize().parent?.let { Files.createDirectories(it) }

        val tempOutput = outputJar.resolveSibling(outputJar.fileName.toString() + ".tmp")

        val skeletonStream = clazz.getResourceAsStream(SKELETON_RESOURCE) ?: throw IOException("Could not find embedded skeleton jar resource $SKELETON_RESOURCE")

        val written = linkedSetOf<String>()
        var seenWrapperClass = false

        try {
            skeletonStream.use { inputSkeletonStream ->
                ZipInputStream(inputSkeletonStream).use { skeletonZip ->
                    ZipOutputStream(Files.newOutputStream(tempOutput)).use { out ->
                        while (true) {
                            val entry = skeletonZip.nextEntry ?: break
                            val name = normalizeZipName(entry.name) ?: continue

                            if (name.startsWith(CONTENT_PATH)) {
                                continue
                            }

                            when {
                                name == "mcmod.info" -> {
                                    val authorList = authorListOverride ?: emptyList()
                                    val outputModInfoBytes = mcmodInfoBytes ?: buildString {
                                        append("[{\n")
                                        append("    \"modid\": \"").append(jsonEscape(modId)).append("\",\n")
                                        append("    \"name\": \"").append(jsonEscape(modName)).append("\",\n")
                                        append("    \"description\": \"").append(jsonEscape(description)).append("\",\n")
                                        append("    \"version\": \"").append(jsonEscape(version)).append("\",\n")
                                        append("    \"mcversion\": \"1.12.2\",\n")
                                        append("    \"url\": \"").append(jsonEscape(url ?: "")).append("\",\n")
                                        append("    \"updateUrl\": \"").append(jsonEscape(updateUrl ?: "")).append("\",\n")
                                        append("    \"authorList\": [")
                                        for (authorIndex in authorList.indices) {
                                            if (authorIndex > 0) {
                                                append(", ")
                                            }
                                            append('"').append(jsonEscape(authorList[authorIndex])).append('"')
                                        }
                                        append("],\n")
                                        append("    \"credits\": \"").append(jsonEscape(credits ?: "")).append("\",\n")
                                        append("    \"logoFile\": \"").append(jsonEscape(logoFile ?: "")).append("\",\n")
                                        append("    \"screenshots\": []\n")
                                        append("}]\n")
                                    }.toByteArray(StandardCharsets.UTF_8)
                                    addBytes(out, written, name, outputModInfoBytes)
                                }

                                name == "pack.mcmeta" -> {
                                    val packMcmetaJson = """
                                        {
                                            "pack": {
                                                "description": "${jsonEscape(packDescription)}",
                                                "pack_format": 3
                                            }
                                        }
                                    """.trimIndent() + "\n"
                                    addBytes(out, written, name, packMcmetaJson.toByteArray(StandardCharsets.UTF_8))
                                }

                                name == SKELETON_CLASS_FILE -> {
                                    val classBytes = skeletonZip.readAllBytesCompat()
                                    val reader = ClassReader(classBytes)
                                    val byteOut = ByteArrayOutputStream(classBytes.size + 256)
                                    val dataOut = DataOutputStream(byteOut)

                                    val magic = (reader.readUnsignedByte() shl 24) or (reader.readUnsignedByte() shl 16) or (reader.readUnsignedByte() shl 8) or reader.readUnsignedByte()
                                    if (magic != 0xCAFEBABE.toInt()) {
                                        throw IOException("Not a Java class file")
                                    }

                                    dataOut.writeInt(magic)
                                    dataOut.writeShort(reader.readUnsignedShort())
                                    dataOut.writeShort(reader.readUnsignedShort())

                                    val poolCount = reader.readUnsignedShort()
                                    dataOut.writeShort(poolCount)

                                    var constantIndex = 1
                                    while (constantIndex < poolCount) {
                                        val tag = reader.readUnsignedByte()
                                        dataOut.writeByte(tag)

                                        when (tag) {
                                            1 -> {
                                                val length = reader.readUnsignedShort()
                                                val utf8Bytes = reader.readBytes(length)
                                                val value = String(utf8Bytes, StandardCharsets.UTF_8)
                                                val replacement = classReplacements[value]

                                                if (replacement != null) {
                                                    val replacementBytes = replacement.toByteArray(StandardCharsets.UTF_8)
                                                    if (replacementBytes.size > 65535) {
                                                        throw IOException("Replacement constant $replacement is too long")
                                                    }
                                                    dataOut.writeShort(replacementBytes.size)
                                                    dataOut.write(replacementBytes)
                                                }
                                                else {
                                                    dataOut.writeShort(length)
                                                    dataOut.write(utf8Bytes)
                                                }
                                            }

                                            3, 4 -> dataOut.write(reader.readBytes(4))
                                            5, 6 -> {
                                                dataOut.write(reader.readBytes(8))
                                                ++constantIndex
                                            }

                                            7, 8, 16, 19, 20 -> dataOut.write(reader.readBytes(2))
                                            9, 10, 11, 12, 17, 18 -> dataOut.write(reader.readBytes(4))
                                            15 -> dataOut.write(reader.readBytes(3))
                                            else -> throw IOException("Unsupported class constant pool tag $tag")
                                        }

                                        ++constantIndex
                                    }

                                    dataOut.write(classBytes.copyOfRange(reader.offset, classBytes.size))
                                    dataOut.flush()
                                    addBytes(out, written, "$classInternalName.class", byteOut.toByteArray())
                                    seenWrapperClass = true
                                }

                                name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA") -> {}

                                entry.isDirectory -> addDirectory(out, written, name)
                                else -> addBytes(out, written, name, skeletonZip.readAllBytesCompat())
                            }
                        }

                        if (!seenWrapperClass) {
                            throw IOException("Skeleton jar did not contain expected class $SKELETON_CLASS_FILE")
                        }

                        addDirectory(out, written, CONTENT_PATH)

                        val stripPrefix = ZipFile(scriptAddonZip.toFile()).use { zip ->
                            val roots = TreeSet<String>()
                            var hasRecognizedRoot = false
                            var hasRootFile = false

                            for (entry in zip.entriesList()) {
                                val name = normalizeZipName(entry.name)
                                if (name.isNullOrEmpty() || shouldIgnoreAddonZipEntry(name)) {
                                    continue
                                }

                                val zipName = relativeZipName(name)
                                if (zipName.isNullOrEmpty()) {
                                    continue
                                }

                                val slash = zipName.indexOf('/')
                                if (slash < 0) {
                                    if (!entry.isDirectory) {
                                        hasRootFile = true
                                    }
                                    continue
                                }

                                val root = zipName.substring(0, slash)
                                roots.add(root)
                                if (root in addonAssets) {
                                    hasRecognizedRoot = true
                                }
                            }

                            if (!hasRootFile && !hasRecognizedRoot && roots.size == 1) { roots.first() + "/" } else { "" }
                        }

                        var injectedFiles = 0
                        ZipFile(scriptAddonZip.toFile()).use { zip ->
                            val entries = zip.entriesList().sortedBy { it.name }
                            for (entry in entries) {
                                var name = normalizeZipName(entry.name)
                                if (name.isNullOrEmpty() || shouldIgnoreAddonZipEntry(name)) {
                                    continue
                                }

                                if (stripPrefix.isNotEmpty()) {
                                    if (!name.startsWith(stripPrefix)) {
                                        continue
                                    }
                                    name = name.substring(stripPrefix.length)
                                    if (name.isEmpty()) {
                                        continue
                                    }
                                }

                                val zipName = relativeZipName(name)
                                if (zipName.isNullOrEmpty()) {
                                    continue
                                }

                                val outputName = CONTENT_PATH + zipName
                                if (entry.isDirectory) {
                                    addDirectory(out, written, outputName)
                                }
                                else {
                                    zip.getInputStream(entry).use { addBytes(out, written, outputName, it.readAllBytesCompat()) }
                                    ++injectedFiles
                                }
                            }
                        }

                        if (injectedFiles == 0) {
                            throw IOException("No addon files were injected from $scriptAddonZip")
                        }
                    }
                }
            }
        }
        catch (t: Throwable) {
            Files.deleteIfExists(tempOutput)
            throw t
        }

        Files.move(tempOutput, outputJar, StandardCopyOption.REPLACE_EXISTING)

        println("Patched mod: $outputJarRaw")
        println("Mod ID: $modId")
        println("Mod name: $modName")
        println("Mod version: $version")
        println("Addon directory: resources/nuclearcraft/addons/$addonDirectoryName")
        println("Wrapper class: ${classInternalName.replace('/', '.')}")
    }
    catch (t: Throwable) {
        System.err.println("Error: ${t.message}")
        throw t
    }
}

fun addDirectory(out: ZipOutputStream, written: MutableSet<String>, name: String) {
    var normalized = normalizeZipName(name) ?: return
    if (normalized.isEmpty()) {
        return
    }
    if (!normalized.endsWith('/')) {
        normalized += "/"
    }

    if (written.add(normalized)) {
        out.putNextEntry(ZipEntry(normalized))
        out.closeEntry()
    }
}

fun addBytes(out: ZipOutputStream, written: MutableSet<String>, name: String, bytes: ByteArray) {
    val normalized = normalizeZipName(name)
    if (normalized.isNullOrEmpty() || normalized.endsWith('/')) {
        throw IOException("Invalid file entry name $name")
    }

    var slashIndex = normalized.indexOf('/')
    while (slashIndex >= 0) {
        addDirectory(out, written, normalized.substring(0, slashIndex + 1))
        slashIndex = normalized.indexOf('/', slashIndex + 1)
    }

    if (!written.add(normalized)) {
        throw IOException("Duplicate jar entry $normalized")
    }

    out.putNextEntry(ZipEntry(normalized))
    out.write(bytes)
    out.closeEntry()
}

fun jsonEscape(value: String?): String {
    if (value == null) {
        return ""
    }

    val out = StringBuilder(value.length + 16)
    for (c in value) {
        when (c) {
            '\\' -> out.append("\\\\")
            '"' -> out.append("\\\"")
            '\b' -> out.append("\\b")
            '\u000C' -> out.append("\\f")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c.code < 0x20) { out.append("\\u%04x".format(c.code)) } else { out.append(c) }
        }
    }
    return out.toString()
}

class ModInfo(path: Path) {

    private val parsed = JsonParser(String(Files.readAllBytes(path), StandardCharsets.UTF_8)).parse() as MutableList<*>

    @Suppress("UNCHECKED_CAST")
    val root get() = parsed as MutableList<Any?>

    @Suppress("UNCHECKED_CAST")
    val entry get() = parsed[0] as MutableMap<String, Any?>
}

data class JsonNumber(val value: String)

fun jsonString(value: Any?, depth: Int = 0): String {
    val indent = "    ".repeat(depth)
    val nextIndent = "    ".repeat(depth + 1)

    return when (value) {
        null -> "null"
        is String -> "\"" + jsonEscape(value) + "\""
        is JsonNumber -> value.value
        is Boolean -> value.toString()
        is Map<*, *> -> {
            if (value.isEmpty()) {
                "{}"
            }
            else {
                value.entries.joinToString(",\n", "{\n", "\n$indent}") {
                    "$nextIndent\"" + jsonEscape(it.key.toString()) + "\": " + jsonString(it.value, depth + 1)
                }
            }
        }
        is List<*> -> {
            if (value.isEmpty()) {
                "[]"
            }
            else if (value.all { it == null || it is String || it is JsonNumber || it is Boolean }) {
                value.joinToString(", ", "[", "]") { jsonString(it, depth) }
            }
            else {
                value.joinToString(",\n", "[\n", "\n$indent]") { nextIndent + jsonString(it, depth + 1) }
            }
        }
        else -> "\"" + jsonEscape(value.toString()) + "\""
    }
}

class JsonParser(private val text: String) {
    private var index = 0

    fun parse(): Any? {
        val value = parseValue()
        skipWhitespace()
        if (index != text.length) {
            throw IOException("Unexpected character in JSON at offset $index")
        }
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (index >= text.length) {
            throw IOException("Unexpected end of JSON")
        }

        return when (val c = text[index]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            else -> if (c == '-' || c in '0'..'9') { parseNumber() } else { throw IOException("Unexpected character in JSON at offset $index") }
        }
    }

    private fun parseObject(): MutableMap<String, Any?> {
        expect('{')
        skipWhitespace()
        val result = linkedMapOf<String, Any?>()
        if (consume('}')) {
            return result
        }

        while (true) {
            skipWhitespace()
            if (index >= text.length || text[index] != '"') {
                throw IOException("Expected JSON object key at offset $index")
            }
            val key = parseString()
            skipWhitespace()
            expect(':')
            result[key] = parseValue()
            skipWhitespace()
            if (consume('}')) {
                return result
            }
            expect(',')
        }
    }

    private fun parseArray(): MutableList<Any?> {
        expect('[')
        skipWhitespace()
        val result = mutableListOf<Any?>()
        if (consume(']')) {
            return result
        }

        while (true) {
            result += parseValue()
            skipWhitespace()
            if (consume(']')) {
                return result
            }
            expect(',')
        }
    }

    private fun parseString(): String {
        expect('"')
        val out = StringBuilder()
        while (index < text.length) {
            when (val c = text[index++]) {
                '"' -> return out.toString()
                '\\' -> {
                    if (index >= text.length) {
                        throw IOException("Unterminated JSON string escape")
                    }
                    when (val escaped = text[index++]) {
                        '"', '\\', '/' -> out.append(escaped)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (index + 4 > text.length) {
                                throw IOException("Incomplete JSON unicode escape")
                            }
                            val code = text.substring(index, index + 4).toIntOrNull(16) ?: throw IOException("Invalid JSON unicode escape")
                            out.append(code.toChar())
                            index += 4
                        }
                        else -> throw IOException("Invalid JSON string escape \\$escaped")
                    }
                }
                else -> {
                    if (c.code < 0x20) {
                        throw IOException("Unescaped control character in JSON string")
                    }
                    out.append(c)
                }
            }
        }
        throw IOException("Unterminated JSON string")
    }

    private fun parseNumber(): JsonNumber {
        val start = index
        consume('-')
        if (!consumeDigits()) {
            throw IOException("Invalid JSON number at offset $start")
        }
        if (consume('.')) {
            if (!consumeDigits()) {
                throw IOException("Invalid JSON number at offset $start")
            }
        }
        if (consume('e') || consume('E')) {
            if (!consume('+')) {
                consume('-')
            }
            if (!consumeDigits()) {
                throw IOException("Invalid JSON number at offset $start")
            }
        }
        return JsonNumber(text.substring(start, index))
    }

    private fun parseLiteral(literal: String, value: Any?): Any? {
        if (!text.startsWith(literal, index)) {
            throw IOException("Invalid JSON literal at offset $index")
        }
        index += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (index < text.length && text[index].isWhitespace()) {
            ++index
        }
    }

    private fun expect(c: Char) {
        if (!consume(c)) {
            throw IOException("Expected '$c' at offset $index")
        }
    }

    private fun consume(c: Char): Boolean {
        if (index < text.length && text[index] == c) {
            ++index
            return true
        }
        return false
    }

    private fun consumeDigits(): Boolean {
        val start = index
        while (index < text.length && text[index] in '0'..'9') {
            ++index
        }
        return index > start
    }
}

fun normalizeZipName(name: String?): String? {
    if (name == null) {
        return null
    }

    var normalized = name.replace('\\', '/')
    while (normalized.startsWith("./")) {
        normalized = normalized.substring(2)
    }
    return normalized
}

fun relativeZipName(name: String): String? {
    val normalized = normalizeZipName(name)
    if (normalized.isNullOrEmpty() || normalized.startsWith('/') || normalized.startsWith("../") || normalized.contains("/../") || normalized == "..") {
        return null
    }

    val sections = mutableListOf<String>()
    for (part in normalized.split('/')) {
        if (part.isEmpty() || part == ".") {
            continue
        }
        if (part == "..") {
            return null
        }
        sections += part
    }
    return sections.joinToString("/")
}

fun shouldIgnoreAddonZipEntry(name: String): Boolean {
    val normalized = normalizeZipName(name)
    return normalized.isNullOrEmpty() || normalized.startsWith("__MACOSX/") || normalized.endsWith("/.DS_Store") || normalized == ".DS_Store"
}

fun InputStream.readAllBytesCompat(): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = read(buffer)
        if (read < 0) {
            break
        }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

fun ZipFile.entriesList(): List<ZipEntry> {
    val result = mutableListOf<ZipEntry>()
    val entries = entries()
    while (entries.hasMoreElements()) {
        result += entries.nextElement()
    }
    return result
}

class ClassReader(private val data: ByteArray) {
    var offset = 0

    fun readUnsignedByte(): Int {
        if (offset >= data.size) {
            throw EOFException()
        }
        return data[offset++].toInt() and 0xFF
    }

    fun readUnsignedShort(): Int {
        val a = readUnsignedByte()
        val b = readUnsignedByte()
        return (a shl 8) or b
    }

    fun readBytes(length: Int): ByteArray {
        if (length < 0 || offset + length > data.size) {
            throw EOFException()
        }
        val out = data.copyOfRange(offset, offset + length)
        offset += length
        return out
    }
}
