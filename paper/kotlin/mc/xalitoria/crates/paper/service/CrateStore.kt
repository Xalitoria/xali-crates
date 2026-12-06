package mc.xalitoria.crates.paper.service

import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.GameNames
import mc.xalitoria.crates.paper.data.model.Validation
import java.nio.file.Path
import kotlin.io.path.readText

/** What came of a change to a crate file. */
sealed interface CrateSave {
    /** Crate [id] was validated, written to disk, and reloaded. */
    data class Saved(val id: String, val crate: CrateConfig) : CrateSave

    /** There is no file for this crate. */
    data object Missing : CrateSave

    /** A crate with the id that was asked for has a file already. */
    data object Exists : CrateSave

    /** Requested crate [id] did not match [Validation.ID_PATTERN]. */
    data class BadId(val id: String) : CrateSave

    /** The file as it is cannot be read, so nothing is written over it. */
    data class Unreadable(val reason: String) : CrateSave

    /** The change would leave a crate that does not load. */
    data class Rejected(val problems: List<ConfigProblem>) : CrateSave

    /** Saving failed due to an I/O or serialization error ([reason]). */
    data class Failed(val reason: String) : CrateSave
}

/**
 * Changes made to crate files from inside the game. Each one reads the file as it is now, so that it changes only what was
 * asked for (comments are the exception: the file is written anew, and the old one kept as `.bak`), and never writes a
 * crate that would not load.
 */
class CrateStore(
    private val directory: () -> Path,
    private val animations: () -> Set<String> = { emptySet() },
    private val names: GameNames = GameNames.Unchecked,
    private val changed: (id: String, crate: CrateConfig?) -> Unit = { _, _ -> },
) {
    private fun read(file: Path): CrateConfig = CrateRegistry.yaml.decodeFromString(CrateConfig.serializer(), file.readText())

    private fun errors(id: String, crate: CrateConfig): List<ConfigProblem> =
        Validation.validateCrate(id, crate, animations(), names = names).filter { it.severity == ConfigProblem.Severity.ERROR }

    @Synchronized
    fun modify(id: String, change: (CrateConfig) -> CrateConfig): CrateSave {
        val clean = id.lowercase()
        val file = CrateRegistry.crateFile(directory(), clean) ?: return CrateSave.Missing
        val current = try {
            read(file)
        } catch (e: Exception) {
            return CrateSave.Unreadable(reason(e))
        }
        val next = change(current)
        val added = errors(clean, next) - errors(clean, current).toSet()
        if (added.isNotEmpty()) return CrateSave.Rejected(added)
        return write(clean, next)
    }

    @Synchronized
    fun create(id: String, crate: CrateConfig): CrateSave {
        val clean = id.lowercase()
        if (!Validation.ID_PATTERN.matches(clean)) return CrateSave.BadId(id)
        if (CrateRegistry.crateFile(directory(), clean) != null) return CrateSave.Exists
        val problems = errors(clean, crate)
        if (problems.isNotEmpty()) return CrateSave.Rejected(problems)
        return write(clean, crate)
    }

    @Synchronized
    fun copy(from: String, to: String): CrateSave {
        val file = CrateRegistry.crateFile(directory(), from) ?: return CrateSave.Missing
        val source = try {
            read(file)
        } catch (e: Exception) {
            return CrateSave.Unreadable(reason(e))
        }
        return create(to, source)
    }

    /** Deletes the crate's file, keeping it as `.bak`. */
    @Synchronized
    fun delete(id: String): Boolean {
        val clean = id.lowercase()
        if (!CrateRegistry.deleteCrateFile(directory(), clean)) return false
        changed(clean, null)
        return true
    }

    private fun write(id: String, crate: CrateConfig): CrateSave {
        try {
            CrateRegistry.saveCrate(directory(), id, crate)
        } catch (e: Exception) {
            return CrateSave.Failed(reason(e))
        }
        changed(id, crate)
        return CrateSave.Saved(id, crate)
    }

    private fun reason(e: Exception): String = e.message ?: e::class.simpleName.orEmpty()
}
