package mc.xalitoria.crates.paper.data.db

import com.xalitoria.util.database.Databases
import com.xalitoria.util.database.inTransaction
import com.xalitoria.util.config.DatabaseConfig
import com.zaxxer.hikari.HikariDataSource
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.XaliCrates.Companion.debug
import mc.xalitoria.crates.paper.data.db.tables.CooldownTable
import mc.xalitoria.crates.paper.data.db.tables.HistoryTable
import mc.xalitoria.crates.paper.data.db.tables.PendingRewardTable
import mc.xalitoria.crates.paper.data.db.tables.PhysicalKeyTable
import mc.xalitoria.crates.paper.data.db.tables.PlacedCrateTable
import mc.xalitoria.crates.paper.data.db.tables.RewardWinsTable
import mc.xalitoria.crates.paper.data.db.tables.VirtualBalanceTable
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction

/** HikariCP pool and Exposed [Database] for XaliCrates tables. */
object DatabaseManager {
    lateinit var dataSource: HikariDataSource
        private set
    lateinit var database: Database
        private set

    var tablePrefix = "xalicrates_"
        private set

    fun tableName(name: String): String = tablePrefix + name

    fun connect(plugin: XaliCrates, config: DatabaseConfig) {
        attach(Databases.openPool("XaliCrates-DB", plugin.dataFolder, config), config)
    }

    internal fun attach(source: HikariDataSource, config: DatabaseConfig) {
        dataSource = source
        tablePrefix = DatabaseConfig.checkPrefix(config.tablePrefix)
        database = Databases.connect(source)
        debug("Attaching database: prefix='{0}'", tablePrefix)

        Databases.migrate(
            database,
            PlacedCrateTable,
            VirtualBalanceTable,
            CooldownTable,
            HistoryTable,
            PhysicalKeyTable,
            PendingRewardTable,
            RewardWinsTable,
        ) { debug("Schema statement: {0}", it) }
    }

    fun close() {
        if (::dataSource.isInitialized) dataSource.close()
    }

    suspend fun <T> dbTransaction(statement: suspend JdbcTransaction.() -> T): T =
        database.inTransaction(statement)
}
