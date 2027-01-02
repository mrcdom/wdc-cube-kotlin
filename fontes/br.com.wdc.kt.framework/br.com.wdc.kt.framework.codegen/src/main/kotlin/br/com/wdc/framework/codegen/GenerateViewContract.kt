package br.com.wdc.framework.codegen

import br.com.wdc.framework.commons.lang.IsoText
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.DeclaredEvents
import br.com.wdc.framework.cube.DeclaredFields
import br.com.wdc.framework.cube.DeclaredProps
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.PresenterBase
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.cube.remote.BrowserScope
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.reflect.KClass
import kotlin.reflect.KClassifier
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.full.starProjectedType
import kotlin.streams.toList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * Generates the remote views' contract for the React clients, TypeScript and Kotlin/JS, from the presentation's
 * scopes: what each scope sends to the client, typed, and how a view sends each of its events.
 *
 * For each scope with a `CLASS_ID` it writes:
 * - the scope's state as the wire carries it ([Scope.write]): each field with its type and its KDoc, a scope it holds
 *   as `"<field>ViewId"`, a list of rows as `"<field>ViewIds"`;
 * - one sender per event, named after its property and typed by it (`EventOf<Int?>`), that sets the form data the
 *   event reads (ciphered where the scope says so, `FormParam.ciphered`) and submits its code, silently where the scope
 *   says so (`ScopeEvent.silent`). The code and the names are written in it, so a view never names them;
 * - one writer per field of a form (`Scope.field`, `Scope.liveField`), named after its property, after the events: it
 *   keeps the value in the form data and in the view's state of the field (`setField`), so the view shows what was
 *   typed and a value the host writes back is a change it sees; a live one also submits its code, silently. A field
 *   holds a text, a number, a boolean, an enum, a day, a moment or a time, whose value the state carries as the
 *   writer sends it;
 * - its `CLASS_ID`, under which a view registers; in TypeScript the emitter also declares its scope's state
 *   (`declare readonly state: CartState`, a type with no value), so that registering and binding a view by its emitter
 *   gives it both.
 *
 * The scopes are those compiled with the [application][Config.withApplication]'s class, in its package and below, and
 * the framework's dialogs. The structures their fields carry ([ScopeValue] classes) get a type of their own, with
 * their KDoc. Their shape is the properties of the class: those of the primary constructor for a data class, the
 * public ones otherwise; each structure's `writeJson` must write exactly those, which a test checks
 * ([ScopeChecks.assertStructsWriteTheContract]). A type parameter of the framework (the `M` of `ScopeError<M>`) is
 * the [message type][Config.withMessageType]: a [ScopeValue] of the application, or `String`.
 *
 * The enums the fields or the events carry get a type of their own too, with their constants in order and each one's
 * KDoc: in TypeScript a `const` object and a type of one name (`AlertSeverity.ERROR`, or the literal `'ERROR'`), in
 * Kotlin/JS an enum class with `of(name)`. The wire carries a constant's name ([Scope.write]). Kotlin/JS reads a name
 * it does not know as none; in TypeScript the type does not cover one, so a view guards it. A constant that is no
 * identifier in both clients, or a word reserved there, is refused; so are two files on one path, and two types of
 * one name that would meet in one file or one Kotlin package.
 *
 * A day, a moment of a day and a time of day (`LocalDate`, `LocalDateTime`, `LocalTime`) go as one ISO text each, the
 * seconds always written ([IsoText]), and every client types them: in TypeScript `IsoDate`, `IsoDateTime` and
 * `IsoTime`, branded strings written in `iso.ts` at the contract's root, each with `of(text)` (the same reading as
 * [IsoText], `null` for none), so a view can put no other text where a day goes; in Kotlin/JS the kotlinx-datetime
 * types themselves, read by the bridge (`RemoteScope.date`) and sent as [IsoText] writes them. An event's value of
 * them may be none.
 *
 * A term of a list's order ([SortTerm]) goes out over the enum of its fields, which becomes a type of the contract as
 * any other: in TypeScript `{ field: ProductSort; descending: boolean }`, in Kotlin/JS the framework's own
 * `SortTerm<ProductSort>` over the generated enum. An event's value of terms is sent as their names, comma-separated
 * (`UNIT_PRICE:desc,NAME`), as `FormParam.asSort` reads it.
 *
 * **One file per unit.** Each source file of scopes is a file, with every scope it declares (`CartScope.kt` holds
 * `CartItemScope`), one nested in another among them; each structure is a file. A file sits at the path of its
 * package, taken from the application's package (`<app>.presenter.restricted.cart` → `presenter/restricted/cart`; a
 * class outside it, at its whole package):
 * - TypeScript: `<root>/presenter/restricted/cart/CartScope.ts`, exporting `CartState` and `CartEmitter` and the same
 *   for each other scope of the unit. Beside it, `CartScope.id.ts` exports each scope's `CLASS_ID` alone (`CartId`)
 *   and imports nothing, for a page that registers a view under it before the view's script, which brings the emitter,
 *   comes;
 * - Kotlin/JS: package `<package>.presenter.restricted.cart`, file `CartScope.kt`, with `CartState(scope)` (over the
 *   bridge's `RemoteScope`), `CartEmitter(bridge, vsid)` and `useCartScope(props)`.
 *
 * The generated files are committed: [render] answers them, and the folders of the two clients as owned, so
 * [GeneratedFiles.write] deletes a file no scope makes any more and a guard test fails, with
 * [GeneratedFiles.assertFresh], while a file is stale, missing or left over.
 * ```
 * val config = GenerateViewContract.Config(base)
 *     .withApplication(LibraryApplication::class)
 *     .withMessageType(Message::class)
 *     .withSources(Path.of("library.presentation/src/commonMain/kotlin"))
 *     .withTypeScript(Path.of("library.react/src/generated/contract"))
 *     .withKotlin(Path.of("library.react.kotlin/src/jsMain/kotlin"), "br.com.wdc.library.react.contract")
 * GenerateViewContract.render(config).write()
 * ```
 */
object GenerateViewContract {

    private const val GENERATED = "Generated by GenerateViewContract from the presentation's scopes: do not edit."

    /** What the generator reads and where it writes, each path from [base]. */
    class Config(base: Path) {
        val base: Path = base.toAbsolutePath().normalize()
        var application: KClass<*>? = null; private set
        var messageType: KClass<*>? = null; private set
        val sources = ArrayList<Path>()
        var typeScript: Path? = null; private set

        /** What the TypeScript emitters import the bridge from ([withBridgeImport]). */
        var bridgeImport: String = "wdc-cube-kotlin-remote-bridge-react"; private set
        var kotlin: Path? = null; private set
        var kotlinPackage: String? = null; private set
        var command: String = "GenerateViewContract"; private set

        /** The application's class: the scopes are those of its package and below, compiled with it. */
        fun withApplication(type: KClass<*>) = apply { application = type }

        /** What a type parameter of the framework's scopes carries: the application's message. */
        fun withMessageType(type: KClass<*>) = apply { messageType = type }

        /** The source folders where the KDoc of the scopes and of what they carry is read. */
        fun withSources(vararg folders: Path) = apply { sources.addAll(folders) }

        /** The folder of the TypeScript client's contract. */
        fun withTypeScript(folder: Path) = apply { typeScript = folder }

        /**
         * What the TypeScript emitters import the bridge from (`import bridge from '<path>'`), by default the React
         * bridge's package: the Solid bridge's, or a module of the client's own that hands out its bridge.
         */
        fun withBridgeImport(path: String) = apply { bridgeImport = path }

        /** The source folder of the Kotlin/JS client and the package of its contract. */
        fun withKotlin(sourceFolder: Path, kotlinPackage: String) = apply {
            kotlin = sourceFolder.resolve(kotlinPackage.replace('.', '/'))
            this.kotlinPackage = kotlinPackage
        }

        /** How to run the generator again, as the problems name it. */
        fun withCommand(command: String) = apply { this.command = command }

        internal val appPackage: String get() = checkNotNull(application) { "The view contract needs the application's class" }.java.packageName
    }

    /** The scopes and the structures they carry, as the contract describes them. */
    fun model(config: Config): Model = Model.of(config, Docs.read(config.sources.map(config.base::resolve)))

    /** Every generated file, by its path from the configuration's base. */
    fun render(config: Config): GeneratedFiles {
        val docs = Docs.read(config.sources.map(config.base::resolve))
        val model = Model.of(config, docs)
        if (config.kotlin != null) requireDistinctKotlinNames(model)
        val sources = mutableMapOf<Path, String>()
        val contents = mutableMapOf<Path, () -> String>()
        // two sources on one path would leave only the last: refused, naming both, before any file is made
        fun put(path: Path, source: String, content: () -> String) {
            val first = sources.putIfAbsent(path, source)
            check(first == null) { "$first and $source would both be written to $path" }
            contents[path] = content
        }
        val ts = config.typeScript
        val kt = config.kotlin
        if (ts != null) put(ts.resolve("$ISO_FILE.ts"), "the ISO types of the contract") { Ts.iso() }
        for ((unit, scopes) in model.units) {
            val source = "the scopes of $unit"
            if (ts != null) put(ts.resolve(model.pathOf(unit) + ".ts"), source) { Ts(model, docs, config.bridgeImport).unit(unit, scopes) }
            if (ts != null) put(ts.resolve(model.pathOf(unit) + ".id.ts"), source) { Ts.ids(scopes) }
            if (kt != null) put(kt.resolve(model.pathOf(unit) + ".kt"), source) { Kt(model, docs).unit(unit, scopes) }
        }
        for (struct in model.structs.values) {
            val source = "the structure ${struct.type.qualifiedName}"
            val path = model.pathOf(struct.type)
            if (ts != null) put(ts.resolve("$path.ts"), source) { Ts(model, docs, config.bridgeImport).struct(struct) }
            if (kt != null) put(kt.resolve("$path.kt"), source) { Kt(model, docs).struct(struct) }
        }
        for (enum in model.enums.values) {
            val source = "the enum ${enum.type.qualifiedName}"
            if (ts != null) put(ts.resolve(model.pathOf(enum.type) + ".ts"), source) { Ts(model, docs, config.bridgeImport).enum(enum) }
            if (kt != null) put(kt.resolve(model.pathOf(enum.type) + ".kt"), source) { Kt(model, docs).enum(enum) }
        }
        val out = contents.mapValuesTo(sortedMapOf()) { (_, content) -> content() }
        return GeneratedFiles(config.command, config.base, out, listOfNotNull(ts, kt))
    }

    /** Two declarations of one name in one package of the Kotlin/JS client would not compile: refused, naming both. */
    private fun requireDistinctKotlinNames(model: Model) {
        val declared = mutableMapOf<String, String>()
        fun declare(pkg: String, name: String, source: String) {
            val first = declared.putIfAbsent("$pkg.$name", source)
            check(first == null) { "$first and $source both declare $name in the Kotlin package $pkg" }
        }
        for ((unit, scopes) in model.units) {
            val pkg = model.ktPackageOfUnit(unit)
            for (scope in scopes) {
                val base = baseName(scope.type)
                val source = "the scope ${scope.type.qualifiedName}"
                for (name in listOf("${base}State", "${base}Emitter", "use${base}Scope")) declare(pkg, name, source)
            }
        }
        for (type in model.structs.keys + model.enums.keys) {
            declare(model.ktPackageOf(type.java.packageName), type.simpleName!!, "the type ${type.qualifiedName}")
        }
    }

    // :: The model

    /** A value as the wire carries it. */
    sealed interface WireType

    data class Scalar(val kind: Kind) : WireType {
        /**
         * The kinds of scalar. [Kind.DATE], [Kind.DATE_TIME] and [Kind.TIME] go as an ISO text with its seconds
         * ([IsoText]): a branded string in TypeScript, the kotlinx-datetime type in Kotlin/JS.
         */
        enum class Kind {
            STRING, INT, LONG, DOUBLE, BOOLEAN, DATE, DATE_TIME, TIME;

            /** Whether it goes as a text: a string, a day, a moment or a time. */
            val isText: Boolean get() = this == STRING || isIso

            /** Whether it is a day, a moment or a time. */
            val isIso: Boolean get() = this == DATE || this == DATE_TIME || this == TIME
        }
    }

    data class ListOf(val item: WireType) : WireType

    /** A map with string keys and values of any type (an argument of a message: a string or a message). */
    data object AnyMap : WireType

    data class StructRef(val type: KClass<*>) : WireType

    /** An enum: the wire carries its constant's name. */
    data class EnumRef(val type: KClass<*>) : WireType

    /**
     * A term of a list's order ([SortTerm]) over an enum of the fields: `{"field": "NAME", "descending": true}` in a
     * scope, `NAME:desc` in an event.
     */
    data class SortOf(val field: EnumRef) : WireType

    /**
     * A file the user chose ([ChosenFile]), of the client's own kind (a browser's `File`): an event value only. The
     * client's bridge keeps the file, and the event sends what the bridge tells of it.
     */
    data object FileRef : WireType

    /** One field as the wire carries it: its name there, its type, whether it is always there, and its KDoc owner. */
    data class WireField(
        val name: String,
        val property: String,
        val type: WireType,
        val required: Boolean,
        val nullable: Boolean = false,
        /** Its text, when no KDoc tells it (a field the wire has and the class does not). */
        val doc: String? = null,
        /** The form field this one is the mark of ([br.com.wdc.framework.cube.Scope.markOf]); `null` for any other. */
        val marks: String? = null,
    )

    /** One value an event reads: its form name, its type, whether the client ciphers it, and whether it may be none. */
    data class WireParam(
        val formName: String,
        val type: WireType,
        val ciphered: Boolean,
        val nullable: Boolean = false,
    ) {
        /** The argument's name in a sender: the form name without its `p.`. */
        val argument: String get() = formName.substringAfterLast('.')
    }

    /**
     * One event, or the writer of a field of a form ([field]): a live one submits its code silently, one that goes with
     * the next event ([keeps]) submits nothing.
     */
    data class EventDef(
        val property: String,
        val code: Int,
        val params: List<WireParam>,
        val silent: Boolean,
        val field: Boolean = false,
        val keeps: Boolean = false,
    ) {
        /** The bridge's call that fires it: a silent event is not the user's ([br.com.wdc.framework.cube.ScopeEvent.silent]). */
        val submit: String get() = if (silent) "submitSilent" else "submit"
    }

    data class ScopeDef(val type: KClass<out Scope>, val classId: String, val fields: List<WireField>, val events: List<EventDef>)

    data class Struct(val type: KClass<*>, val fields: List<WireField>, val doc: String? = null)

    /** An enum the contract meets: its constants' names, in their order. */
    data class EnumDef(val type: KClass<*>, val constants: List<String>)

    class Model(
        val units: Map<String, List<ScopeDef>>,
        val structs: Map<KClass<*>, Struct>,
        val enums: Map<KClass<*>, EnumDef>,
        private val unitPackages: Map<String, String>,
        private val appPackage: String,
        private val kotlinPackage: String,
    ) {

        /** The path of a class's file, without the extension: its package after the application's, and its name. */
        fun pathOf(type: KClass<*>): String = folderOf(type.java.packageName) + type.simpleName

        /** The path of a unit (a source file of scopes, `<package>.<file stem>`). */
        fun pathOf(unit: String): String = folderOf(unitPackages.getValue(unit)) + unit.substringAfterLast('.')

        private fun folderOf(pkg: String): String {
            val relative = if (pkg == appPackage) "" else if (pkg.startsWith("$appPackage.")) pkg.removePrefix("$appPackage.") else pkg
            return if (relative.isEmpty()) "" else relative.replace('.', '/') + "/"
        }

        /** The package of a class's file in the Kotlin/JS client. */
        fun ktPackageOf(pkg: String): String {
            val folder = folderOf(pkg).trimEnd('/').replace('/', '.')
            return if (folder.isEmpty()) kotlinPackage else "$kotlinPackage.$folder"
        }

        fun ktPackageOfUnit(unit: String): String = ktPackageOf(unitPackages.getValue(unit))

        companion object {
            fun of(config: Config, docs: Docs): Model {
                val application = checkNotNull(config.application) { "The view contract needs the application's class" }
                val message = checkNotNull(config.messageType) { "The view contract needs the message type" }
                val scopes = scopeClasses(application, config.appPackage).mapNotNull { scopeOf(it, message) }
                requireOwnClassIds(scopes)
                val structs = linkedMapOf<KClass<*>, Struct>()
                val enums = linkedMapOf<KClass<*>, EnumDef>()
                fun collect(type: WireType) {
                    when (type) {
                        is ListOf -> collect(type.item)
                        is StructRef -> if (type.type !in structs) {
                            val struct = structOf(type.type, message)
                            structs[type.type] = struct
                            struct.fields.forEach { collect(it.type) }
                        }
                        is SortOf -> collect(type.field)
                        is EnumRef -> enums.getOrPut(type.type) {
                            val constants = type.type.java.enumConstants.map { (it as Enum<*>).name }
                            constants.forEach { requireConstantName(type.type, it) }
                            EnumDef(type.type, constants)
                        }
                        else -> {}
                    }
                }
                for (scope in scopes) {
                    scope.fields.forEach { collect(it.type) }
                    scope.events.forEach { event -> event.params.forEach { collect(it.type) } }
                }
                val units = linkedMapOf<String, MutableList<ScopeDef>>()
                val packages = mutableMapOf<String, String>()
                for (scope in scopes.sortedBy { it.type.qualifiedName }) {
                    val pkg = scope.type.java.packageName
                    val unit = "$pkg." + (docs.fileOf(scope.type) ?: outermost(scope.type.java).simpleName)
                    units.getOrPut(unit) { mutableListOf() } += scope
                    packages[unit] = pkg
                }
                for (unitScopes in units.values) unitScopes.sortBy { docs.offsetOf(it.type) }
                val byName = compareBy<KClass<*>> { it.qualifiedName }
                return Model(
                    units, structs.toSortedMap(byName), enums.toSortedMap(byName), packages, config.appPackage,
                    config.kotlinPackage ?: "",
                )
            }

            /** Two scopes with one id, or one with the browser's, would draw the wrong component. */
            private fun requireOwnClassIds(scopes: List<ScopeDef>) {
                val byId = mutableMapOf<String, KClass<*>>()
                for (scope in scopes) {
                    check(scope.classId != BROWSER_CLASS_ID) { "${scope.type.simpleName} takes the browser's CLASS_ID" }
                    val first = byId.putIfAbsent(scope.classId, scope.type)
                    check(first == null) { "${first?.simpleName} and ${scope.type.simpleName} share CLASS_ID ${scope.classId}" }
                }
            }

            private const val BROWSER_CLASS_ID = BrowserScope.CLASS_ID

            /** What a field's writer may not be named: the emitters' own members, and the names their bodies use. */
            private val WRITER_RESERVED = setOf("state", "view", "constructor", "vsid", "bridge")

            private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")

            /** Words no constant may be: reserved in TypeScript or Kotlin, or a member the generated code declares. */
            private val RESERVED = setOf(
                // TypeScript and JavaScript
                "await", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
                "else", "enum", "export", "extends", "false", "finally", "for", "function", "if", "implements",
                "import", "in", "instanceof", "interface", "let", "new", "null", "package", "private", "protected",
                "public", "return", "static", "super", "switch", "this", "throw", "true", "try", "typeof", "var",
                "void", "while", "with", "yield", "__proto__", "constructor", "prototype",
                // Kotlin
                "as", "fun", "is", "object", "typealias", "val", "when",
                // the generated enum's own members
                "of", "entries", "values", "valueOf", "name", "ordinal", "Companion",
            )

            /** A constant is a name in both clients: one that is no identifier there, or a reserved one, is refused. */
            private fun requireConstantName(type: KClass<*>, constant: String) {
                check(IDENTIFIER.matches(constant)) {
                    "${type.qualifiedName}.$constant: a constant of the view contract is letters, digits and '_'"
                }
                check(constant !in RESERVED) {
                    "${type.qualifiedName}.$constant: a word reserved in TypeScript or Kotlin, or by the generated enum"
                }
            }

            private fun scopeOf(type: KClass<out Scope>, message: KClass<*>): ScopeDef? {
                val classId = classIdOf(type.java) ?: return null
                val properties = type.memberProperties.associateBy { it.name }
                // each mark ([Scope.markOf]) with the field it is the mark of
                val markedBy = DeclaredFields.of(type.java).mapNotNull { f -> f.mark?.let { it to f.name } }.toMap()
                val fields = DeclaredProps.of(type.java).map { declared ->
                    val kType = properties.getValue(declared.name).returnType
                    when {
                        declared.scopes -> WireField(declared.name + "ViewIds", declared.name, ListOf(Scalar(Scalar.Kind.STRING)), false)
                        isScope(kType.classifier) -> WireField(declared.name + "ViewId", declared.name, Scalar(Scalar.Kind.STRING), false)
                        else -> WireField(
                            declared.name, declared.name, wireOf(kType, "${type.simpleName}.${declared.name}", message),
                            required = false, nullable = kType.isMarkedNullable, marks = markedBy[declared.name],
                        )
                    }
                }
                val events = DeclaredEvents.of(type.java).values.map { declared ->
                    val arguments = properties.getValue(declared.field).returnType.arguments.map { it.type!! }
                    check(arguments.size == declared.params.size) {
                        "${type.simpleName}.${declared.field}: ${declared.params.size} values, ${arguments.size} type arguments"
                    }
                    EventDef(declared.field, declared.code, declared.params.mapIndexed { i, name ->
                        val wire = wireOf(arguments[i], "${type.simpleName}.${declared.field}", message)
                        val sort = wire is SortOf || (wire is ListOf && wire.item is SortOf)
                        check(wire is Scalar || wire is EnumRef || sort || wire == FileRef || wire == ListOf(FileRef)) {
                            "${type.simpleName}.${declared.field}: the value $name is no scalar, enum, order or file"
                        }
                        WireParam(name, wire, name in declared.ciphered, arguments[i].isMarkedNullable)
                    }, declared.silent)
                }
                // the writers of the form's fields, after the events, in the order the scope declares them
                val writers = DeclaredFields.of(type.java).map { declared ->
                    val where = "${type.simpleName}.${declared.name}"
                    check(declared.name !in WRITER_RESERVED) { "$where: a form field may not be named so" }
                    val kType = properties.getValue(declared.name).returnType
                    val wire = wireOf(kType, where, message)
                    // the writer keeps the view's state of the field with the value it sends: the same only for these
                    check(wire is Scalar || wire is EnumRef) {
                        "$where: a form field holds a text, a number, a boolean, an enum, a day, a moment or a time"
                    }
                    val value = WireParam(declared.name, wire, ciphered = false, nullable = kType.isMarkedNullable)
                    EventDef(
                        declared.name, declared.code ?: 0, listOf(value),
                        silent = declared.live, field = true, keeps = !declared.live,
                    )
                }
                return ScopeDef(type, classId, fields, events + writers)
            }

            private fun classIdOf(type: Class<*>): String? {
                // read as the host reads it (a public static field), so a CLASS_ID the host cannot see is not generated
                val field = runCatching { type.getField("CLASS_ID") }.getOrNull() ?: return null
                if (!Modifier.isStatic(field.modifiers) || field.type != String::class.java) return null
                return field.get(null) as String
            }

            private fun isScope(classifier: KClassifier?): Boolean = classifier is KClass<*> && classifier.isSubclassOf(Scope::class)

            private fun structOf(type: KClass<*>, message: KClass<*>): Struct {
                if (type == Download::class) return DOWNLOAD
                return Struct(type, structProperties(type).map { (name, kType) ->
                    val wire = wireOf(kType, "${type.simpleName}.$name", message)
                    val required = !kType.isMarkedNullable && wire is Scalar && !wire.kind.isText
                    WireField(name, name, wire, required, kType.isMarkedNullable)
                })
            }

            /** The properties a structure writes, each with its type, in the order it declares them. */
            private fun structProperties(type: KClass<*>): List<Pair<String, KType>> {
                val properties = type.memberProperties.associateBy { it.name }
                val names = type.primaryConstructor?.parameters?.mapNotNull { it.name }?.takeIf { type.isData }
                    ?: type.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.name.removeSuffix("\$delegate") }
                        .filter { name -> properties[name]?.visibility == kotlin.reflect.KVisibility.PUBLIC }
                return names.map { it to properties.getValue(it).returnType }
            }

            private fun wireOf(type: KType, where: String, message: KClass<*>): WireType {
                val classifier = type.classifier
                // every M of the framework is the application's message: a structure of its own, or a plain text
                if (classifier is KTypeParameter) return wireOf(message.starProjectedType, where, message)
                check(classifier is KClass<*>) { "$where: a ${type} has no class" }
                refuseNoData(type, where)
                return when {
                    classifier == String::class -> Scalar(Scalar.Kind.STRING)
                    classifier == Int::class || classifier == Short::class || classifier == Byte::class -> Scalar(Scalar.Kind.INT)
                    classifier == Long::class -> Scalar(Scalar.Kind.LONG)
                    classifier == Double::class || classifier == Float::class -> Scalar(Scalar.Kind.DOUBLE)
                    classifier == Boolean::class -> Scalar(Scalar.Kind.BOOLEAN)
                    classifier == LocalDate::class -> Scalar(Scalar.Kind.DATE)
                    classifier == LocalDateTime::class -> Scalar(Scalar.Kind.DATE_TIME)
                    classifier == LocalTime::class -> Scalar(Scalar.Kind.TIME)
                    classifier == ChosenFile::class -> FileRef
                    classifier == Download::class -> StructRef(Download::class)
                    classifier == SortTerm::class -> {
                        val field = type.arguments.single().type?.classifier
                        check(field is KClass<*> && field.java.isEnum) {
                            "$where: a SortTerm goes out over an enum of its fields"
                        }
                        SortOf(EnumRef(field))
                    }
                    classifier.java.isEnum -> EnumRef(classifier)
                    classifier.isSubclassOf(Collection::class) -> ListOf(wireOf(type.arguments.single().type!!, where, message))
                    classifier.isSubclassOf(Map::class) -> AnyMap
                    classifier.isSubclassOf(ScopeValue::class) -> StructRef(classifier)
                    else -> throw IllegalStateException("$where: a ${classifier.simpleName} does not go to a remote view")
                }
            }

            /**
             * Refuses a presenter, the application, and a scope inside a value, in [type] or in what it is made of (a
             * list's items, a map's values, a structure's properties): none is data a client may be sent. [seen] has the
             * structures looked into already.
             */
            private fun refuseNoData(type: KType, where: String, seen: MutableSet<KClass<*>> = HashSet()) {
                val classifier = type.classifier
                if (classifier is KClass<*>) {
                    val name = classifier.simpleName
                    check(!classifier.isSubclassOf(Scope::class)) {
                        "$where would send a $name to the client, a scope inside a value: a scope goes in a prop of " +
                            "its own, a list of them in scopes()"
                    }
                    check(!classifier.isSubclassOf(PresenterBase::class) && !classifier.isSubclassOf(CubeApplication::class)) {
                        "$where would send a $name to the client, which is no data: what a presenter keeps for itself " +
                            "is a property of the presenter, by state(initial)"
                    }
                    if (classifier.isSubclassOf(ScopeValue::class) && classifier != Download::class && seen.add(classifier)) {
                        for ((property, held) in structProperties(classifier)) {
                            refuseNoData(held, "${classifier.simpleName}.$property", seen)
                        }
                    }
                }
                for (argument in type.arguments) argument.type?.let { refuseNoData(it, where, seen) }
            }

            /** A download goes out as what the client fetches it by: its name, its type, its address, and whether inline. */
            private val DOWNLOAD = Struct(
                Download::class,
                listOf(
                    WireField("name", "name", Scalar(Scalar.Kind.STRING), false, doc = "The name the file is saved under."),
                    WireField("type", "type", Scalar(Scalar.Kind.STRING), false, doc = "Its media type."),
                    WireField(
                        "url", "url", Scalar(Scalar.Kind.STRING), false,
                        doc = "Its address, relative to the session's dispatcher address; good for a while.",
                    ),
                    WireField("inline", "inline", Scalar(Scalar.Kind.BOOLEAN), false, doc = "To open rather than save; absent when false."),
                ),
                doc = "A file the host offers, fetched at its address; once fetched, the host takes it out of its field.",
            )

            /** Every scope class compiled with the presentation, and the framework's dialogs. */
            @Suppress("UNCHECKED_CAST")
            private fun scopeClasses(application: KClass<*>, appPackage: String): List<KClass<out Scope>> {
                val loader = application.java.classLoader
                val names = classNames(application, appPackage)
                val presentation = names.mapNotNull { name ->
                    val type = Class.forName(name, false, loader)
                    if (Scope::class.java.isAssignableFrom(type) && type != Scope::class.java && !Modifier.isAbstract(type.modifiers)) {
                        (type as Class<out Scope>).kotlin
                    } else null
                }
                return listOf(ConfirmScope::class, AlertScope::class) + presentation
            }

            private fun classNames(application: KClass<*>, pkg: String): List<String> {
                val location = Path.of(application.java.protectionDomain.codeSource.location.toURI())
                val prefix = pkg.replace('.', '/') + "/"
                val entries = if (Files.isDirectory(location)) {
                    Files.walk(location).use { files ->
                        files.filter { it.isRegularFile() }.map { it.relativeTo(location).toString().replace('\\', '/') }.toList()
                    }
                } else {
                    JarFile(location.toFile()).use { jar -> jar.entries().toList().map { it.name } }
                }
                return entries.filter { it.startsWith(prefix) && it.endsWith(".class") && !it.contains("$$") }
                    .map { it.removeSuffix(".class").replace('/', '.') }
                    .sorted()
            }
        }
    }

    // :: The KDoc, read from the sources

    /** The class at the top level of a source that [type] is declared in: [type] itself, when it is nested in none. */
    private tailrec fun outermost(type: Class<*>): Class<*> {
        val around = type.enclosingClass ?: return type
        return outermost(around)
    }

    /**
     * The KDoc of the classes and properties of the sources, by class and by property: a class is known by its package
     * and name, and a nested one by the class at the top level it is in too (`<package>.<Top>.<Name>`), at any depth.
     */
    class Docs private constructor(
        private val classDocs: Map<String, String>,
        private val propertyDocs: Map<String, String>,
        private val constantDocs: Map<String, String>,
        private val files: Map<String, String>,
        private val offsets: Map<String, Int>,
    ) {
        fun of(type: KClass<*>): String? = classDocs[keyOf(type)]

        fun of(type: KClass<*>, property: String): String? = propertyDocs["${keyOf(type)}#$property"]

        /** The KDoc of an enum's constant. */
        fun ofConstant(type: KClass<*>, constant: String): String? = constantDocs["${keyOf(type)}#$constant"]

        private fun keyOf(type: KClass<*>): String {
            val top = outermost(type.java)
            val key = type.java.packageName + "." + top.simpleName
            return if (top == type.java) key else key + "." + type.simpleName
        }

        /** The stem of the source file that declares [type]. */
        fun fileOf(type: KClass<*>): String? = files[keyOf(type)]

        /** Where [type] is declared in its file, to keep the scopes of a unit in source order. */
        fun offsetOf(type: KClass<*>): Int = offsets[keyOf(type)] ?: 0

        companion object {
            // matched against the code alone (codeOf), where a KDoc is blank between its marks
            private val PACKAGE = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
            private val CLASS = Regex(
                """(?:/\*\*(\s*+)\*/\s*)?(?:@[\w.]+(?:\([^)]*\))?\s*)*(?:(?:public|internal|private|protected|final|open|abstract|data|sealed|enum|fun|value|inner|annotation|expect|actual|external)\s+)*(?:class|interface|object)\s+(\w+)""",
            )
            private val PROPERTY = Regex(
                """/\*\*(\s*+)\*/\s*(?:@[\w.]+(?:\([^)]*\))?\s*)*(?:(?:public|internal|private|protected|open|override|const|lateinit)\s+)*(?:var|val)\s+(\w+)""",
            )

            /** A KDoc before a name that ends its line or meets `,`, `;`, `(` or a brace: an enum's constant. */
            private val CONSTANT = Regex(
                """/\*\*(\s*+)\*/\s*(?:@[\w.]+(?:\([^)]*\))?\s*)*(\w+)[ \t]*(?=[,;({}]|\r?\n|$)""",
            )

            fun read(roots: List<Path>): Docs {
                val classDocs = mutableMapOf<String, String>()
                val propertyDocs = mutableMapOf<String, String>()
                val constantDocs = mutableMapOf<String, String>()
                val files = mutableMapOf<String, String>()
                val offsets = mutableMapOf<String, Int>()
                for (root in roots) {
                    val sources = Files.walk(root).use { all -> all.filter { it.isRegularFile() && it.extension == "kt" }.toList() }
                    for (source in sources) {
                        val text = source.readText()
                        // declarations are looked for in the code alone, and a KDoc is read where the code says it is
                        val code = codeOf(text)
                        fun docAt(match: MatchResult) = match.groups[1]?.let { clean(text.substring(it.range)) }
                        val pkg = PACKAGE.find(code)?.groupValues?.get(1) ?: continue
                        val stem = source.fileName.toString().removeSuffix(".kt")
                        // a declaration that starts its line is at the top level; an indented one is nested in the last of them
                        var top: String? = null
                        val classes = CLASS.findAll(code).map { match ->
                            val simple = match.groupValues[2]
                            val start = match.range.first
                            if (top == null || start == 0 || code[start - 1] == '\n') top = simple
                            val name = if (top == simple) "$pkg.$simple" else "$pkg.$top.$simple"
                            files[name] = stem
                            offsets[name] = match.range.first
                            docAt(match)?.let { classDocs[name] = it }
                            Declared(name, match.range, indentAt(code, start))
                        }.toList()
                        for (match in PROPERTY.findAll(code)) {
                            val owner = ownerOf(classes, code, match.range.first) ?: continue
                            docAt(match)?.let { propertyDocs.putIfAbsent("$owner#${match.groupValues[2]}", it) }
                        }
                        for (match in CONSTANT.findAll(code)) {
                            val owner = ownerOf(classes, code, match.range.first) ?: continue
                            val doc = docAt(match) ?: continue
                            constantDocs.putIfAbsent("$owner#${match.groupValues[2]}", doc)
                        }
                    }
                }
                return Docs(classDocs, propertyDocs, constantDocs, files, offsets)
            }

            /** What is no code in a source: a KDoc, a comment, a text or a character. */
            private val NO_CODE = Regex(
                """/\*[\s\S]*?\*/|//[^\n]*|${"\"\"\""}[\s\S]*?${"\"\"\""}"*|"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"|'[^'\\\n]*+(?:\\.[^'\\\n]*+)*+'""",
            )

            /**
             * [text] with what is no code blank, each character in its place: a word or a brace there declares
             * nothing. Of a KDoc its marks stay, so that it is found before what it documents.
             */
            private fun codeOf(text: String): String = NO_CODE.replace(text) { match ->
                val blank = match.value.map { if (it == '\n' || it == '\r') it else ' ' }.joinToString("")
                if (match.value.startsWith("/**") && match.value.length > 4) "/**" + blank.substring(3, blank.length - 2) + "*/"
                else blank
            }

            /** A class as a source declares it: its key, where its declaration is, and how far it is indented. */
            private class Declared(val key: String, val range: IntRange, val indent: Int)

            private fun indentAt(text: String, at: Int): Int {
                val line = text.lastIndexOf('\n', at - 1) + 1
                return (line..at).first { it == at || !text[it].isWhitespace() } - line
            }

            /**
             * The class whose member is at [at]: the last one before it that is indented less, or is on its line. One
             * that ended before it, a nested class, is indented as the member is.
             */
            private fun ownerOf(classes: List<Declared>, text: String, at: Int): String? {
                val indent = indentAt(text, at)
                return classes.lastOrNull {
                    it.range.last < at && (it.indent < indent || text.indexOf('\n', it.range.last) !in 0..<at)
                }?.key
            }

            /** A KDoc as one line: its text before the first block tag, without code samples, links (`[x]`) as their names. */
            private fun clean(raw: String): String? {
                if (raw.isBlank()) return null
                val lines = raw.lines().map { it.trim().removePrefix("*").trim() }.takeWhile { !it.startsWith("@") }
                // a code sample does not read on one line: it stays in the source
                var inCode = false
                val prose = lines.filter { line ->
                    if (line.startsWith("```")) {
                        inCode = !inCode
                        false
                    } else !inCode
                }
                val body = prose.joinToString(" ")
                val text = body.replace(Regex("""\[([^\]]+)]""")) { it.groupValues[1] }
                    .replace(Regex("""\s+"""), " ").trim()
                return text.ifEmpty { null }
            }
        }
    }

    // :: TypeScript

    private class Ts(private val model: Model, private val docs: Docs, private val bridgeImport: String) {

        companion object {
            /** The ISO types of the contract, at its root: a branded string each, and how to make one from a text. */
            fun iso(): String = "// $GENERATED\n" + ISO_TS

            /** The ids of a unit's scopes, a constant each, in a file with no import: a bundle keeps those it names. */
            fun ids(scopes: List<ScopeDef>): String {
                val out = StringBuilder("// $GENERATED\n")
                for (scope in scopes) {
                    out.append("\n/** The CLASS_ID of ${scope.type.simpleName}: ")
                    out.append("what its view is registered under, without its emitter. */\n")
                    out.append("export const ${baseName(scope.type)}Id = '${scope.classId}'\n")
                }
                return out.toString()
            }
        }

        fun unit(unit: String, scopes: List<ScopeDef>): String {
            val here = model.pathOf(unit)
            val body = StringBuilder()
            val imports = sortedMapOf<String, String>()
            scopes.forEach { declared += listOf("${baseName(it.type)}State", "${baseName(it.type)}Emitter") }
            for (scope in scopes) {
                if (body.isNotEmpty()) body.append('\n')
                val name = baseName(scope.type)
                doc(body, "", docs.of(scope.type))
                body.append("export type ${name}State = {\n")
                for (field in scope.fields) {
                    doc(body, "  ", fieldDoc(docs, scope, field))
                    body.append("  ${field.name}?: ${type(field.type, here, imports)}\n")
                }
                body.append("}\n\n")
                body.append("/** Sends the events of ${scope.type.simpleName} for the view it is bound to. */\n")
                body.append("export class ${name}Emitter {\n")
                body.append("  static readonly CLASS_ID = '${scope.classId}'\n")
                body.append("  /** The state of the scope it sends for: a type the bridge reads, with no value. */\n")
                body.append("  declare readonly state: ${name}State\n\n")
                // a scope with no event keeps no view: an unused private field is a lint error
                val view = if (scope.events.isEmpty()) "_view" else "view"
                val keeps = if (scope.events.isEmpty()) "" else "private readonly "
                body.append("  /** @param $view the view whose scope the events go to; ")
                body.append(if (scope.events.isEmpty()) "this one has none" else "its vsid is read at each send")
                body.append(" */\n  constructor($keeps$view: { readonly vsid: string }) {}\n")
                for (event in scope.events) {
                    body.append('\n')
                    doc(body, "  ", docs.of(scope.type, event.property))
                    val arguments = event.params.joinToString(", ") {
                        // a field's writer clears it with null (a day, a moment or a time says so itself)
                        val plain = it.type is Scalar && !isIso(it.type)
                        val none = if (event.field && it.nullable && plain) " | null" else ""
                        "${it.argument}: ${paramType(it, here, imports)}$none"
                    }
                    body.append("  readonly ${event.property} = ($arguments): void => {\n")
                    body.append("    const { vsid } = this.view\n")
                    for (param in event.params) {
                        // a field's writer keeps the view's state of it too
                        val set = when {
                            event.field -> "setField"
                            param.ciphered -> "setSecretFormField"
                            else -> "setFormField"
                        }
                        body.append("    bridge.$set(vsid, '${param.formName}', ${formValue(param)})\n")
                    }
                    if (!event.keeps) body.append("    bridge.${event.submit}(vsid, ${event.code})\n")
                    body.append("  }\n")
                }
                body.append("}\n")
            }
            val head = StringBuilder("// $GENERATED\n")
            if (scopes.any { it.events.isNotEmpty() }) head.append("import bridge from '$bridgeImport'\n")
            for ((name, from) in imports) head.append("import type { $name } from '$from'\n")
            return head.append('\n').append(body).toString()
        }

        fun struct(struct: Struct): String {
            val here = model.pathOf(struct.type)
            val imports = sortedMapOf<String, String>()
            declared += struct.type.simpleName!!
            val body = StringBuilder()
            doc(body, "", struct.doc ?: docs.of(struct.type))
            body.append("export type ${struct.type.simpleName} = {\n")
            for (field in struct.fields) {
                doc(body, "  ", field.doc ?: docs.of(struct.type, field.property))
                body.append("  ${field.name}${if (field.required) "" else "?"}: ${type(field.type, here, imports)}\n")
            }
            body.append("}\n")
            val head = StringBuilder("// $GENERATED\n")
            for ((name, from) in imports) head.append("import type { $name } from '$from'\n")
            return head.append('\n').append(body).toString()
        }

        /** A `const` object of the constants, each its own name, and a type of the same name: their union. */
        fun enum(enum: EnumDef): String {
            val name = enum.type.simpleName!!
            val body = StringBuilder("// $GENERATED\n\n")
            doc(body, "", docs.of(enum.type))
            body.append("export const $name = {\n")
            for (constant in enum.constants) {
                doc(body, "  ", docs.ofConstant(enum.type, constant))
                body.append("  $constant: '$constant',\n")
            }
            body.append("} as const\n")
            body.append("export type $name = (typeof $name)[keyof typeof $name]\n")
            return body.toString()
        }

        private fun type(type: WireType, here: String, imports: MutableMap<String, String>): String = when (type) {
            is Scalar -> scalar(type, here, imports)
            is ListOf -> type(type.item, here, imports) + "[]"
            AnyMap -> "Record<string, unknown>"
            is StructRef -> imported(type.type, here, imports)
            is EnumRef -> imported(type.type, here, imports)
            is SortOf -> "{ field: ${imported(type.field.type, here, imports)}; descending: boolean }"
            FileRef -> "File"
        }

        /** The types this file imports, by name: two of one name, or one named like a type it declares, are refused. */
        private val importedTypes = mutableMapOf<String, KClass<*>>()
        private val declared = mutableSetOf<String>()

        private fun imported(type: KClass<*>, here: String, imports: MutableMap<String, String>): String {
            val name = type.simpleName!!
            check(name !in declared) { "${type.qualifiedName} is named like a type $here.ts declares" }
            val first = importedTypes.putIfAbsent(name, type)
            check(first == null || first == type) {
                "${first?.qualifiedName} and ${type.qualifiedName} meet in $here.ts"
            }
            imports[name] = relative(here, model.pathOf(type))
            return name
        }

        /** An event value's type: a file the user chose is the browser's own; an enum may be none, sent as `null`. */
        private fun paramType(param: WireParam, here: String, imports: MutableMap<String, String>): String =
            when (val type = param.type) {
                // a day, a moment or a time may be none: a cleared input
                is Scalar -> scalar(type, here, imports) + if (type.kind.isIso && param.nullable) " | null" else ""
                is EnumRef -> imported(type.type, here, imports) + if (param.nullable) " | null" else ""
                is SortOf -> type(type, here, imports) + if (param.nullable) " | null" else ""
                is ListOf if type.item is SortOf -> type(type, here, imports)
                FileRef -> "File"
                else -> "ArrayLike<File> | Iterable<File>"
            }

        /** What an event puts in the form data: the files the user chose go as what the bridge, which keeps them, tells. */
        private fun formValue(param: WireParam): String = when (val type = param.type) {
            FileRef -> "bridge.chooseFiles([${param.argument}])"
            // an order goes as its terms' names, comma-separated, as FormParam.asSort reads it
            is SortOf -> if (param.nullable) "${param.argument} == null ? null : ${termText(param.argument)}"
            else termText(param.argument)
            is ListOf if type.item is SortOf -> "${param.argument}.map((t) => ${termText("t")}).join(',')"
            is ListOf -> "bridge.chooseFiles(${param.argument})"
            else -> param.argument
        }

        /** A term as an event sends it: `NAME` or `NAME:desc`. */
        private fun termText(term: String): String = "($term.descending ? $term.field + ':desc' : $term.field)"

        private fun scalar(type: Scalar, here: String, imports: MutableMap<String, String>): String = when (type.kind) {
            Scalar.Kind.STRING -> "string"
            Scalar.Kind.BOOLEAN -> "boolean"
            Scalar.Kind.DATE -> isoType("IsoDate", here, imports)
            Scalar.Kind.DATE_TIME -> isoType("IsoDateTime", here, imports)
            Scalar.Kind.TIME -> isoType("IsoTime", here, imports)
            else -> "number"
        }

        /** A type of `iso.ts`, at the contract's root, imported. */
        private fun isoType(name: String, here: String, imports: MutableMap<String, String>): String {
            check(name !in declared) { "$here.ts declares $name, a type of the contract's $ISO_FILE.ts" }
            imports[name] = relative(here, ISO_FILE)
            return name
        }

        private fun relative(from: String, to: String): String {
            val fromDir = from.split('/').dropLast(1)
            val toParts = to.split('/')
            var common = 0
            while (common < fromDir.size && common < toParts.size - 1 && fromDir[common] == toParts[common]) common++
            val up = fromDir.size - common
            val rest = toParts.drop(common).joinToString("/")
            return if (up == 0) "./$rest" else "../".repeat(up) + rest
        }
    }

    // :: Kotlin/JS

    private class Kt(private val model: Model, private val docs: Docs) {

        fun unit(unit: String, scopes: List<ScopeDef>): String {
            val pkg = model.ktPackageOfUnit(unit)
            val imports = sortedSetOf(
                "br.com.wdc.framework.cube.remote.bridge.RemoteBridge",
                "br.com.wdc.framework.cube.remote.bridge.RemoteScope",
                "br.com.wdc.framework.cube.remote.bridge.react.RemoteViewProps",
                "br.com.wdc.framework.cube.remote.bridge.react.RemoteViewsContext",
                "br.com.wdc.framework.cube.remote.bridge.react.useView",
                "react.useRequired",
            )
            declared += imports.map { it.substringAfterLast('.') } +
                listOf("Blob", "SortTerm", "IsoText", "LocalDate", "LocalDateTime", "LocalTime")
            scopes.forEach { declared += listOf("${baseName(it.type)}State", "${baseName(it.type)}Emitter") }
            val body = StringBuilder()
            for (scope in scopes) {
                val name = baseName(scope.type)
                body.append('\n')
                doc(body, "", docs.of(scope.type))
                body.append("class ${name}State(val scope: RemoteScope) {\n")
                for (field in scope.fields) {
                    doc(body, "    ", fieldDoc(docs, scope, field))
                    body.append("    val ${field.name}: ${reader(field, pkg, imports)}\n")
                }
                body.append("}\n\n")
                body.append("/** Sends the events of ${scope.type.simpleName} for the view it is bound to. */\n")
                body.append("class ${name}Emitter(private val bridge: RemoteBridge, private val vsid: String) {\n")
                body.append("    companion object {\n")
                body.append("        const val CLASS_ID = \"${scope.classId}\"\n")
                body.append("    }\n")
                for (event in scope.events) {
                    body.append('\n')
                    doc(body, "    ", docs.of(scope.type, event.property))
                    val files = event.params.any { it.type == FileRef || it.type == ListOf(FileRef) }
                    if (files) imports += "org.w3c.files.Blob"
                    val arguments = event.params.joinToString(", ") {
                        // a field's writer clears it with null; a day, a moment or a time may be none in any event
                        val iso = (it.type as? Scalar)?.kind?.isIso == true
                        val none = if (it.nullable && it.type is Scalar && (event.field || iso)) "?" else ""
                        "${it.argument}: ${paramType(it, pkg, imports)}$none"
                    }
                    body.append("    fun ${event.property}($arguments) {\n")
                    for (param in event.params) {
                        // a field's writer keeps the view's state of it too
                        val set = when {
                            event.field -> "setField"
                            param.ciphered -> "setSecretFormField"
                            else -> "setFormField"
                        }
                        val maybe = if (event.field && param.nullable) "?" else ""
                        val value = when (val type = param.type) {
                            // a Kotlin/JS Long is an object, not a JS number: it goes as one; a day, a moment or a
                            // time as its ISO text, the seconds written
                            is Scalar -> when {
                                type.kind == Scalar.Kind.LONG -> "${param.argument}$maybe.toDouble()"
                                type.kind.isIso -> {
                                    imports += ISO_TEXT
                                    "IsoText.of(${param.argument})"
                                }
                                else -> param.argument
                            }
                            // an enum goes as its constant's name
                            is EnumRef -> if (param.nullable) "${param.argument}?.name" else "${param.argument}.name"
                            // an order goes as its terms' names, comma-separated, as FormParam.asSort reads it
                            is SortOf -> if (param.nullable) "${param.argument}?.wire" else "${param.argument}.wire"
                            is ListOf if type.item is SortOf -> "${param.argument}.joinToString(\",\") { it.wire }"
                            // the files the user chose go as what the bridge, which keeps them, tells
                            FileRef -> "bridge.chooseFiles(listOf(${param.argument}))"
                            else -> "bridge.chooseFiles(${param.argument})"
                        }
                        body.append("        bridge.$set(vsid, \"${param.formName}\", $value)\n")
                    }
                    if (!event.keeps) body.append("        bridge.${event.submit}(vsid, ${event.code})\n")
                    body.append("    }\n")
                }
                body.append("}\n\n")
                // one call per view: the bridge of the context, the scope it repaints with, and its senders
                body.append("/**\n")
                body.append(" * Ties the calling view to its ${scope.type.simpleName}: repaints it each time the host sends the scope, and\n")
                body.append(" * returns the state as it is now and the senders of its events (`val (state, send) = use${name}Scope(props)`).\n")
                body.append(" * Call it once per view: a second call for the same view takes its repaint over.\n")
                body.append(" */\n")
                body.append("fun use${name}Scope(props: RemoteViewProps): Pair<${name}State, ${name}Emitter> {\n")
                body.append("    val bridge = useRequired(RemoteViewsContext).bridge\n")
                body.append("    return ${name}State(bridge.useView(props.vsid)) to ${name}Emitter(bridge, props.vsid)\n")
                body.append("}\n")
            }
            return head(pkg, imports) + body
        }

        fun struct(struct: Struct): String {
            val pkg = model.ktPackageOf(struct.type.java.packageName)
            val imports = sortedSetOf("br.com.wdc.framework.cube.remote.bridge.RemoteScope")
            declared += listOf("RemoteScope", "SortTerm", "LocalDate", "LocalDateTime", "LocalTime")
            declared += struct.type.simpleName!!
            val body = StringBuilder("\n")
            doc(body, "", struct.doc ?: docs.of(struct.type))
            body.append("class ${struct.type.simpleName}(val scope: RemoteScope) {\n")
            for (field in struct.fields) {
                doc(body, "    ", field.doc ?: docs.of(struct.type, field.property))
                body.append("    val ${field.name}: ${reader(field, pkg, imports)}\n")
            }
            body.append("}\n")
            return head(pkg, imports) + body
        }

        /** An enum class of the constants, in order, with `of(name)`: a name this client does not know is none. */
        fun enum(enum: EnumDef): String {
            val pkg = model.ktPackageOf(enum.type.java.packageName)
            val name = enum.type.simpleName!!
            val body = StringBuilder()
            doc(body, "", docs.of(enum.type))
            body.append("enum class $name {\n")
            for (constant in enum.constants) {
                doc(body, "    ", docs.ofConstant(enum.type, constant))
                body.append("    $constant,\n")
            }
            body.append("    ;\n\n")
            body.append("    companion object {\n")
            body.append("        /** The constant of a name; `null` for none, or for a name it does not know. */\n")
            body.append("        fun of(name: String?): $name? = entries.firstOrNull { it.name == name }\n")
            body.append("    }\n")
            body.append("}\n")
            return head(pkg, emptySet()) + body
        }

        private fun head(pkg: String, imports: Set<String>): String {
            val out = StringBuilder("// $GENERATED\npackage $pkg\n\n")
            for (import in imports) if (import.isNotEmpty()) out.append("import $import\n")
            return out.toString()
        }

        /** The property's type and getter, over the bridge's `RemoteScope`. */
        private fun reader(field: WireField, pkg: String, imports: MutableSet<String>): String {
            val name = field.name
            fun required(type: String, read: String) =
                if (field.required) "$type get() = requireNotNull($read) { \"$name is missing\" }" else "$type? get() = $read"
            return when (val type = field.type) {
                is Scalar -> when (type.kind) {
                    Scalar.Kind.STRING -> "String? get() = scope.string(\"$name\")"
                    Scalar.Kind.INT -> required("Int", "scope.int(\"$name\")")
                    Scalar.Kind.LONG -> required("Long", "scope.long(\"$name\")")
                    Scalar.Kind.DOUBLE -> required("Double", "scope.double(\"$name\")")
                    Scalar.Kind.BOOLEAN -> "Boolean get() = scope.boolean(\"$name\")"
                    Scalar.Kind.DATE, Scalar.Kind.DATE_TIME, Scalar.Kind.TIME -> {
                        imports += ktIsoClass(type.kind)
                        "${scalar(type)}? get() = scope.${ktIsoReader(type.kind)}(\"$name\")"
                    }
                }
                is ListOf -> when (val item = type.item) {
                    is Scalar -> {
                        check(item.kind == Scalar.Kind.STRING) { "$name: a list of ${item.kind} is not read yet" }
                        if (field.nullable) "List<String>? get() = if (scope.has(\"$name\")) scope.strings(\"$name\") else null"
                        else "List<String> get() = scope.strings(\"$name\")"
                    }
                    is StructRef -> {
                        imports += importOf(item.type, pkg)
                        val read = "scope.objects(\"$name\").map(::${item.type.simpleName})"
                        if (field.nullable) "List<${item.type.simpleName}>? get() = if (scope.has(\"$name\")) $read else null"
                        else "List<${item.type.simpleName}> get() = $read"
                    }
                    is SortOf -> {
                        // a term of a field this client does not know is left out
                        imports += SORT_TERM
                        val enum = enumOf(item.field, pkg, imports)
                        val type = "List<SortTerm<$enum>>"
                        val read = "scope.objects(\"$name\").mapNotNull { ${termOf("it", enum)} }"
                        if (!field.nullable) "$type get() = $read"
                        else "$type? get() = if (scope.has(\"$name\")) $read else null"
                    }
                    is EnumRef -> {
                        // a name this client does not know reads as null, in its place
                        imports += importOf(item.type, pkg)
                        val type = "List<${item.type.simpleName}?>"
                        val read = "scope.nullableStrings(\"$name\").map { ${item.type.simpleName}.of(it) }"
                        if (!field.nullable) "$type get() = $read"
                        else "$type? get() = if (scope.has(\"$name\")) $read else null"
                    }
                    else -> throw IllegalStateException("$name: a list of $item is not read yet")
                }
                AnyMap -> "dynamic get() = scope[\"$name\"]"
                is StructRef -> {
                    imports += importOf(type.type, pkg)
                    "${type.type.simpleName}? get() = scope.obj(\"$name\")?.let(::${type.type.simpleName})"
                }
                is EnumRef -> {
                    imports += importOf(type.type, pkg)
                    "${type.type.simpleName}? get() = ${type.type.simpleName}.of(scope.string(\"$name\"))"
                }
                is SortOf -> {
                    imports += SORT_TERM
                    val enum = enumOf(type.field, pkg, imports)
                    "SortTerm<$enum>? get() = scope.obj(\"$name\")?.let { ${termOf("it", enum)} }"
                }
                FileRef -> throw IllegalStateException("$name: a chosen file is an event value, not a field")
            }
        }

        /** An event value's type: a file the user chose is the browser's own; an enum may be none, sent as `null`. */
        private fun paramType(param: WireParam, pkg: String, imports: MutableSet<String>): String =
            when (val type = param.type) {
                is Scalar -> {
                    if (type.kind.isIso) imports += ktIsoClass(type.kind)
                    scalar(type)
                }
                is EnumRef -> {
                    imports += importOf(type.type, pkg)
                    type.type.simpleName!! + if (param.nullable) "?" else ""
                }
                is SortOf -> {
                    imports += SORT_TERM
                    "SortTerm<${enumOf(type.field, pkg, imports)}>" + if (param.nullable) "?" else ""
                }
                is ListOf if type.item is SortOf -> {
                    imports += SORT_TERM
                    "List<SortTerm<${enumOf(type.item.field, pkg, imports)}>>"
                }
                FileRef -> "Blob"
                else -> "List<Blob>"
            }

        /** The generated enum of an order's fields, imported. */
        private fun enumOf(field: EnumRef, pkg: String, imports: MutableSet<String>): String {
            imports += importOf(field.type, pkg)
            return field.type.simpleName!!
        }

        /** A term of the wire, read: `null` when its field is one this client does not know. */
        private fun termOf(obj: String, enum: String): String =
            "$enum.of($obj.string(\"field\"))?.let { f -> SortTerm(f, $obj.boolean(\"descending\")) }"

        /** The types this file names, by name: two of one name, or one named like what it declares, are refused. */
        private val namedTypes = mutableMapOf<String, KClass<*>>()
        private val declared = mutableSetOf<String>()

        private fun importOf(type: KClass<*>, pkg: String): String {
            val name = type.simpleName!!
            check(name !in declared) { "${type.qualifiedName} is named like a declaration of its file in $pkg" }
            val first = namedTypes.putIfAbsent(name, type)
            check(first == null || first == type) {
                "${first?.qualifiedName} and ${type.qualifiedName} meet in one file of $pkg"
            }
            val target = model.ktPackageOf(type.java.packageName)
            return if (target == pkg) "" else "$target.${type.simpleName}"
        }

        private fun scalar(type: Scalar): String = when (type.kind) {
            Scalar.Kind.STRING -> "String"
            Scalar.Kind.INT -> "Int"
            Scalar.Kind.LONG -> "Long"
            Scalar.Kind.DOUBLE -> "Double"
            Scalar.Kind.BOOLEAN -> "Boolean"
            Scalar.Kind.DATE -> "LocalDate"
            Scalar.Kind.DATE_TIME -> "LocalDateTime"
            Scalar.Kind.TIME -> "LocalTime"
        }

        /** The kotlinx-datetime class of a day, a moment or a time, to import. */
        private fun ktIsoClass(kind: Scalar.Kind): String = "kotlinx.datetime." + scalar(Scalar(kind))

        /** The bridge's reader of a day, a moment or a time. */
        private fun ktIsoReader(kind: Scalar.Kind): String = when (kind) {
            Scalar.Kind.DATE -> "date"
            Scalar.Kind.DATE_TIME -> "dateTime"
            else -> "time"
        }
    }

    // :: Shared

    /** The framework's term of a list's order, which the Kotlin/JS client has through the bridge. */
    private const val SORT_TERM = "br.com.wdc.framework.commons.lang.SortTerm"

    /** How the Kotlin/JS client writes a day, a moment or a time, as the host does. */
    private const val ISO_TEXT = "br.com.wdc.framework.commons.lang.IsoText"

    /** The file of the ISO types, at the root of the TypeScript contract. */
    private const val ISO_FILE = "iso"

    private fun isIso(type: WireType): Boolean = type is Scalar && type.kind.isIso

    /** The ISO types of the TypeScript contract: the reading of [IsoText], in the client. */
    private val ISO_TS = """
        |// A day, a moment of a day and a time of day as the scopes carry them: ISO 8601, the seconds always written.
        |
        |/** A day, ISO 8601: `2026-12-29`. */
        |export type IsoDate = string & { readonly __iso: 'date' }
        |
        |/** A moment of a day, with its seconds: `2026-12-29T09:30:00`. */
        |export type IsoDateTime = string & { readonly __iso: 'dateTime' }
        |
        |/** A time of day, with its seconds: `09:30:00`. */
        |export type IsoTime = string & { readonly __iso: 'time' }
        |
        |export const IsoDate = {
        |  /** The day a text names (an `<input type="date">`'s), or null for one that is no real day. */
        |  of(text: string | null | undefined): IsoDate | null {
        |    return text == null ? null : (isoDay(text) as IsoDate | null)
        |  },
        |}
        |
        |export const IsoDateTime = {
        |  /** The moment a text names, its seconds optional (an `<input type="datetime-local">`'s), or null. */
        |  of(text: string | null | undefined): IsoDateTime | null {
        |    if (text == null) return null
        |    const at = text.indexOf('T')
        |    if (at < 0) return null
        |    const day = isoDay(text.substring(0, at))
        |    const time = isoTime(text.substring(at + 1))
        |    return day == null || time == null ? null : (`${'$'}{day}T${'$'}{time}` as IsoDateTime)
        |  },
        |}
        |
        |export const IsoTime = {
        |  /** The time a text names, its seconds optional (an `<input type="time">`'s), or null. */
        |  of(text: string | null | undefined): IsoTime | null {
        |    return text == null ? null : (isoTime(text) as IsoTime | null)
        |  },
        |}
        |
        |/** The day's own text when it names a real day (`2026-02-30` does not). */
        |function isoDay(text: string): string | null {
        |  const m = /^(\d{4})-(\d{2})-(\d{2})${'$'}/.exec(text)
        |  if (!m) return null
        |  const y = Number(m[1])
        |  const mo = Number(m[2])
        |  const d = Number(m[3])
        |  const day = new Date(Date.UTC(2000, mo - 1, d))
        |  day.setUTCFullYear(y)
        |  return day.getUTCFullYear() === y && day.getUTCMonth() === mo - 1 && day.getUTCDate() === d ? text : null
        |}
        |
        |/** The time written with its seconds, and its fraction without trailing zeros; null for no time of day. */
        |function isoTime(text: string): string | null {
        |  const m = /^(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?${'$'}/.exec(text)
        |  if (!m) return null
        |  if (Number(m[1]) > 23 || Number(m[2]) > 59 || Number(m[3] ?? '0') > 59) return null
        |  const fraction = (m[4] ?? '').replace(/0+${'$'}/, '')
        |  return `${'$'}{m[1]}:${'$'}{m[2]}:${'$'}{m[3] ?? '00'}${'$'}{fraction ? '.' + fraction : ''}`
        |}
        |""".trimMargin()

    /** `CartScope` → `Cart`: the base of the state's and the sender's names. */
    private fun baseName(type: KClass<*>): String = type.simpleName!!.removeSuffix("Scope")

    /** A scope field's text: its KDoc, after what it is for a form field's mark ([WireField.marks]). */
    private fun fieldDoc(docs: Docs, scope: ScopeDef, field: WireField): String? {
        val own = docs.of(scope.type, field.property)
        val marks = field.marks ?: return own
        val mark = "The mark of `$marks`: what is wrong with its value, none when nothing is."
        return if (own == null) mark else "$mark $own"
    }

    private fun doc(out: StringBuilder, indent: String, text: String?) {
        if (text != null) out.append("$indent/** ${text.replace("*/", "*\\/")} */\n")
    }
}
