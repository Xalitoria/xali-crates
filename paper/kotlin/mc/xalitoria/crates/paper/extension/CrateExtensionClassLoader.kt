package mc.xalitoria.crates.paper.extension

import java.net.URLClassLoader
import java.nio.file.Path

/**
 * Loads the classes of one extension jar. Resolves from [parent] first (XaliCrates, its libraries, Paper/Bukkit) so
 * API and Kotlin runtime classes are shared, then from the extension jar itself, and finally from enabled plugins so
 * an extension can access third-party plugin classes without a `plugin.yml` of its own.
 */
internal class CrateExtensionClassLoader(
    jar: Path,
    parent: ClassLoader,
    private val plugins: () -> Collection<ClassLoader>,
) : URLClassLoader(arrayOf(jar.toUri().toURL()), parent) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(getClassLoadingLock(name)) {
            findLoadedClass(name)?.let { return it }
            try {
                return super.loadClass(name, resolve)
            } catch (_: ClassNotFoundException) {
                // Not in XaliCrates or in the jar; another enabled plugin may provide it.
            }
            for (loader in plugins()) {
                try {
                    return Class.forName(name, false, loader)
                } catch (_: ClassNotFoundException) {
                    // Try the next plugin.
                }
            }
            throw ClassNotFoundException(name)
        }
    }
}
