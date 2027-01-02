package br.com.wdc.framework.codegen

import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubePlace
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.streams.toList

/**
 * What a test checks of a presentation's keys classes (`XxxKeys`, each the only one that knows the names of its place
 * in the intent: a class of a `XxxKeys.kt` that extends [CubeKeys]), found by their sources, since a scan of the
 * classpath would not see the ones never loaded:
 *
 * - each declares a `PREFIX` of two lowercase letters, its own, and every name it declares starts with it; no name is
 *   in its tables (`P`, `A`) twice;
 * - only a keys class reads or writes the intent by name, and only with the names of its tables;
 * - each place is declared (`PLACE`) by one keys class, a child of the place of the keys class it extends (the root's
 *   keys class extends [CubeKeys] itself), and the application's places are exactly those.
 *
 * ```
 * PlaceKeysCheck.assertSound(
 *     Path.of("../library.presentation/src/commonMain/kotlin/.../presenter"), LibraryApplication.PLACES,
 * )
 * ```
 */
object PlaceKeysCheck {

    private val PACKAGE = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE)
    private val PREFIX = Regex("""const val PREFIX = "([^"]*)"""")
    private val NAME = Regex("""const val [A-Z_]+ = "([^"]*)"""")
    private val ACCESS = Regex("""\.((?:get|set|remove)(Parameter|Attribute|ScopeSlot)\w*)\(\s*([^,)]*)""")

    /** Fails, naming each problem, unless the keys classes under [sources] are sound for [places]. */
    fun assertSound(sources: Path, places: Collection<CubePlace>, loader: ClassLoader = PlaceKeysCheck::class.java.classLoader) {
        val problems = problems(sources, places, loader)
        if (problems.isNotEmpty()) throw AssertionError(problems.joinToString("\n"))
    }

    /** What is wrong with the keys classes under [sources], loaded with [loader], one line each. */
    fun problems(sources: Path, places: Collection<CubePlace>, loader: ClassLoader = PlaceKeysCheck::class.java.classLoader): List<String> {
        val out = ArrayList<String>()
        val files = Files.walk(sources).use { all -> all.filter { it.isRegularFile() && it.name.endsWith(".kt") }.sorted().toList() }
        // a class that only ends in Keys (the names of what a client keeps, say) is no keys class
        val (ofPlaces, others) = files.filter { it.name.endsWith("Keys.kt") }.map { it to classIn(it, loader) }
            .partition { (_, type) -> CubeKeys::class.java.isAssignableFrom(type) }
        val classOf = ofPlaces.toMap()
        for ((_, type) in others) {
            if (placeOf(type) != null) out += "${type.simpleName} declares a PLACE and does not extend CubeKeys"
        }
        val keysFiles = classOf.keys
        if (keysFiles.isEmpty()) return out + "No keys class under $sources"

        // the prefixes, and the names that start with them
        val prefixes = LinkedHashMap<Path, String>()
        for (file in keysFiles) {
            val text = file.readText()
            val prefix = PREFIX.find(text)?.groupValues?.get(1)
            when {
                prefix == null -> out += "${file.name} declares no PREFIX"
                !Regex("[a-z]{2}").matches(prefix) -> out += "${file.name}: the prefix must be two lowercase letters, was '$prefix'"
                else -> prefixes[file] = prefix
            }
            for (name in NAME.findAll(text).map { it.groupValues[1] }.filter { it != prefix }) {
                if (!name.startsWith("\$PREFIX-")) out += "${file.name}: '$name' does not start with \$PREFIX-"
            }
        }
        prefixes.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            .forEach { out += "The prefix $it is used by more than one keys class" }

        // only the keys read or write the intent by name, and only by the names of their tables
        for (file in files) {
            for (match in ACCESS.findAll(file.readText())) {
                val (method, kind, name) = match.destructured
                if (file !in keysFiles) {
                    out += "${file.name}: $method(${name.trim()}): only the keys read or write the intent by name"
                    continue
                }
                // a parameter by a name of P, an attribute (a slot is one) by a name of A: never a literal
                val table = if (kind == "Parameter") "P" else "A"
                if (!Regex("""$table\.[A-Z][A-Z0-9_]*""").matches(name.trim())) {
                    out += "${file.name}: $method(${name.trim()}): the name must be one of $table"
                }
            }
        }

        // the classes: their tables, and the tree of their places
        val classes = classOf.values
        for (keys in classes) {
            for (table in listOf("P", "A")) {
                // Kotlin compiles `private object P` and `private object A` as nested classes, each name a static field
                val declared = keys.declaredClasses.firstOrNull { it.simpleName == table } ?: continue
                val values = declared.declaredFields.filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
                    .associate { field -> field.name to field.apply { isAccessible = true }.get(null) as String }
                // a parameter and an attribute may share a name: the intent keeps them apart
                values.entries.groupBy({ it.value }, { it.key }).filterValues { it.size > 1 }
                    .forEach { (name, fields) -> out += "${keys.simpleName}.$table: '$name' is declared more than once: $fields" }
            }
        }
        val placeOf = LinkedHashMap<Class<*>, CubePlace>()
        for (keys in classes) {
            val place = placeOf(keys)
            if (place == null) out += "${keys.simpleName} declares no PLACE" else placeOf[keys] = place
        }
        placeOf.entries.groupBy({ it.value }, { it.key.simpleName }).filterValues { it.size > 1 }
            .forEach { (place, keys) -> out += "The place ${place.name} is declared by more than one keys class: $keys" }
        if (placeOf.values.toSet() != places.toSet()) {
            out += "The places of the keys ${placeOf.values.map { it.name }.sorted()} are not the application's ${places.map { it.name }.sorted()}"
        }
        for ((keys, place) in placeOf) {
            if (keys.superclass == CubeKeys::class.java) {
                if (!place.isRoot) out += "${keys.simpleName} extends CubeKeys itself, so its place must be the root"
            } else if (placeOf[keys.superclass] !== place.parent) {
                out += "${keys.simpleName}: its place must be a child of the place of the keys it extends"
            }
        }
        return out
    }

    /** The class [file] is named after. */
    private fun classIn(file: Path, loader: ClassLoader): Class<*> {
        val pkg = PACKAGE.find(file.readText())?.groupValues?.get(1)
        return Class.forName(if (pkg == null) file.nameWithoutExtension else "$pkg.${file.nameWithoutExtension}", false, loader)
    }

    /** The `PLACE` a keys class declares in its companion (Kotlin keeps it in a static field of the class). */
    private fun placeOf(keys: Class<*>): CubePlace? =
        runCatching { keys.getDeclaredField("PLACE").apply { isAccessible = true }.get(null) as? CubePlace }.getOrNull()
}
