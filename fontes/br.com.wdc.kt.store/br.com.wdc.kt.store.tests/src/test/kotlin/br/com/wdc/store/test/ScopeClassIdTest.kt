package br.com.wdc.store.test

import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.BrowserScope
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import br.com.wdc.store.presentation.presenter.RootScope
import java.io.File
import java.lang.reflect.Modifier
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every scope the Store can show declares the id of the client component that draws it (`CLASS_ID`), and no two share
 * one, nor the browser's. The remote host would refuse the second class only when it is drawn; this test finds it at
 * build time, as the Java framework's `ViewContractTest` does. It walks the presentation's classes, so a new scope is
 * checked without being listed here.
 */
class ScopeClassIdTest {

    @Test
    fun everyScope_declaresItsOwnClassId() {
        val scopes = presentationScopes() + ConfirmScope::class.java + AlertScope::class.java
        assertTrue(scopes.size >= 11, "found only ${scopes.map { it.simpleName }}")

        val owners = HashMap<String, String>()
        owners[BrowserScope.CLASS_ID] = BrowserScope::class.java.name
        val repeated = ArrayList<String>()
        for (scope in scopes) {
            val classId = RemoteApplicationSupport.classIdOf(scope)
            assertTrue(classId.matches(Regex("[0-9a-f]{12}")), "${scope.name}: $classId is not 12 hex digits")
            owners.putIfAbsent(classId, scope.name)?.let { repeated += "$classId: $it and ${scope.name}" }
        }
        assertEquals(emptyList<String>(), repeated)
    }

    /** The concrete scope classes of the presentation module, read from where its classes are. */
    private fun presentationScopes(): List<Class<*>> {
        val prefix = RootScope::class.java.packageName.substringBeforeLast(".presenter").replace('.', '/') + "/"
        val source = File(RootScope::class.java.protectionDomain.codeSource.location.toURI())
        val names = if (source.isDirectory) {
            source.walk().filter { it.isFile }.map { it.relativeTo(source).invariantSeparatorsPath }.toList()
        } else {
            JarFile(source).use { jar -> jar.entries().asSequence().map { it.name }.toList() }
        }
        return names
            .filter { it.startsWith(prefix) && it.endsWith(".class") }
            .map { Class.forName(it.removeSuffix(".class").replace('/', '.'), false, javaClass.classLoader) }
            .filter { Scope::class.java.isAssignableFrom(it) && !Modifier.isAbstract(it.modifiers) && !it.isInterface }
    }
}
